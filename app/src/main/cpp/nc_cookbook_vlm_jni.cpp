#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "ggml-backend.h"
#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

namespace {

constexpr const char * kLogTag = "NcCookbookVlm";
constexpr jint kStageLoadingModel = 1;
constexpr jint kStageEncodingImage = 2;
constexpr jint kStageGenerating = 3;

std::once_flag g_backend_once;
std::atomic<bool> g_cancel_requested{false};

struct CallbackContext {
    JNIEnv * env = nullptr;
    jobject callback_obj = nullptr;
    jmethodID on_stage_method = nullptr;
    float progress_offset = 0.0f;
    float progress_scale = 1.0f;
};

void throw_runtime_exception(JNIEnv * env, const std::string & message) {
    __android_log_print(ANDROID_LOG_ERROR, kLogTag, "%s", message.c_str());
    if (env->ExceptionCheck()) {
        return;
    }
    jclass ex_cls = env->FindClass("java/lang/RuntimeException");
    if (ex_cls != nullptr) {
        env->ThrowNew(ex_cls, message.c_str());
        env->DeleteLocalRef(ex_cls);
    }
}

std::string jstring_to_utf8(JNIEnv * env, jstring jstr) {
    if (jstr == nullptr) {
        return {};
    }
    const char * chars = env->GetStringUTFChars(jstr, nullptr);
    if (chars == nullptr) {
        return {};
    }
    std::string result(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return result;
}

void notify_stage(
    CallbackContext & ctx,
    jint stage,
    float progress,
    jint tokens_generated,
    const std::string & piece
) {
    if (ctx.env == nullptr || ctx.callback_obj == nullptr || ctx.on_stage_method == nullptr) {
        return;
    }
    if (ctx.env->ExceptionCheck()) {
        return;
    }
    jstring jpiece = ctx.env->NewStringUTF(piece.c_str());
    if (jpiece == nullptr) {
        ctx.env->ExceptionClear();
        return;
    }
    ctx.env->CallVoidMethod(ctx.callback_obj, ctx.on_stage_method, stage, progress, tokens_generated, jpiece);
    ctx.env->DeleteLocalRef(jpiece);
    if (ctx.env->ExceptionCheck()) {
        ctx.env->ExceptionClear();
    }
}

bool model_progress_callback(float progress, void * user_data) {
    if (g_cancel_requested.load(std::memory_order_relaxed)) {
        return false;
    }
    auto * ctx = static_cast<CallbackContext *>(user_data);
    if (ctx != nullptr) {
        const float scaled = std::clamp(ctx->progress_offset + progress * ctx->progress_scale, 0.0f, 1.0f);
        notify_stage(*ctx, kStageLoadingModel, scaled, 0, "");
    }
    return true;
}

bool decode_abort_callback(void * /*user_data*/) {
    return g_cancel_requested.load(std::memory_order_relaxed);
}

/**
 * Extracts complete, valid UTF-8 byte prefixes from `buffer`, keeping any incomplete trailing
 * multi-byte UTF-8 sequence in `buffer` for the next token. Prevents ART JNI crashes on split
 * multibyte characters (e.g., German umlauts ä/ö/ü/ß).
 */
std::string drain_valid_utf8(std::string & buffer) {
    std::string out;
    size_t i = 0;
    const size_t n = buffer.size();

    while (i < n) {
        const uint8_t c = static_cast<uint8_t>(buffer[i]);
        size_t seq_len = 0;
        if ((c & 0x80u) == 0x00u) {
            seq_len = 1;
        } else if ((c & 0xE0u) == 0xC0u) {
            seq_len = 2;
        } else if ((c & 0xF0u) == 0xE0u) {
            seq_len = 3;
        } else if ((c & 0xF8u) == 0xF0u) {
            seq_len = 4;
        } else {
            // Invalid leading byte: skip to keep UTF-8 valid for JNI.
            i += 1;
            continue;
        }

        if (i + seq_len > n) {
            // Incomplete sequence at buffer tail: keep it for the next token.
            break;
        }

        bool valid_continuation = true;
        for (size_t k = 1; k < seq_len; ++k) {
            if ((static_cast<uint8_t>(buffer[i + k]) & 0xC0u) != 0x80u) {
                valid_continuation = false;
                break;
            }
        }

        if (valid_continuation) {
            // Guard against embedded NUL bytes (Modified UTF-8 in JNI treats 0x00 specially).
            if (!(seq_len == 1 && c == 0x00u)) {
                out.append(buffer, i, seq_len);
            }
            i += seq_len;
        } else {
            i += 1;
        }
    }

    buffer.erase(0, i);
    return out;
}

std::string build_chatml_prompt(
    const std::string & system_prompt,
    const std::string & user_prompt,
    const std::string & assistant_prefix,
    const char * media_marker
) {
    std::string prompt;
    prompt.reserve(system_prompt.size() + user_prompt.size() + assistant_prefix.size() + 128);
    if (!system_prompt.empty()) {
        prompt += "<|im_start|>system\n";
        prompt += system_prompt;
        prompt += "<|im_end|>\n";
    }
    prompt += "<|im_start|>user\n";
    prompt += media_marker;
    prompt += "\n";
    prompt += user_prompt;
    prompt += "<|im_end|>\n";
    prompt += "<|im_start|>assistant\n";
    prompt += assistant_prefix;
    return prompt;
}

} // namespace

extern "C" JNIEXPORT void JNICALL
Java_de_lukasneugebauer_nextcloudcookbook_recipescan_data_jni_LlamaMtmdBridge_nativeCancelInference(
    JNIEnv * /*env*/,
    jclass /*clazz*/
) {
    g_cancel_requested.store(true, std::memory_order_relaxed);
}

extern "C" JNIEXPORT jstring JNICALL
Java_de_lukasneugebauer_nextcloudcookbook_recipescan_data_jni_LlamaMtmdBridge_nativeGetExecutionBackend(
    JNIEnv * env,
    jclass /*clazz*/
) {
    // Local inference currently always runs on CPU (n_gpu_layers = 0, mtmd use_gpu = false).
    std::call_once(g_backend_once, []() {
        llama_backend_init();
    });

    std::string info = "CPU";
    const size_t dev_count = ggml_backend_dev_count();
    for (size_t i = 0; i < dev_count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (dev == nullptr) {
            continue;
        }
        if (ggml_backend_dev_type(dev) != GGML_BACKEND_DEVICE_TYPE_GPU) {
            continue;
        }
        const char * name = ggml_backend_dev_name(dev);
        const char * description = ggml_backend_dev_description(dev);
        info += "\nGPU\t";
        info += (name != nullptr ? name : "unknown");
        info += "\t";
        info += (description != nullptr ? description : "");
    }
    return env->NewStringUTF(info.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_de_lukasneugebauer_nextcloudcookbook_recipescan_data_jni_LlamaMtmdBridge_nativeExtractRecipeJson(
    JNIEnv * env,
    jclass /*clazz*/,
    jstring j_model_path,
    jstring j_mmproj_path,
    jbyteArray j_rgb_bytes,
    jint image_width,
    jint image_height,
    jstring j_system_prompt,
    jstring j_user_prompt,
    jstring j_assistant_prefix,
    jstring j_gbnf_grammar,
    jint n_threads,
    jint n_ctx,
    jfloat temperature,
    jint top_k,
    jfloat top_p,
    jfloat min_p,
    jfloat repeat_penalty,
    jint max_tokens,
    jobject j_callback
) {
    g_cancel_requested.store(false, std::memory_order_relaxed);

    std::call_once(g_backend_once, []() {
        llama_backend_init();
    });

    const std::string model_path = jstring_to_utf8(env, j_model_path);
    const std::string mmproj_path = jstring_to_utf8(env, j_mmproj_path);
    const std::string system_prompt = jstring_to_utf8(env, j_system_prompt);
    const std::string user_prompt = jstring_to_utf8(env, j_user_prompt);
    const std::string assistant_prefix = jstring_to_utf8(env, j_assistant_prefix);
    const std::string gbnf_grammar = jstring_to_utf8(env, j_gbnf_grammar);

    if (image_width <= 0 || image_height <= 0 || j_rgb_bytes == nullptr) {
        throw_runtime_exception(env, "Invalid image dimensions or empty RGB buffer.");
        return nullptr;
    }

    const jsize expected_bytes = image_width * image_height * 3;
    const jsize actual_bytes = env->GetArrayLength(j_rgb_bytes);
    if (actual_bytes < expected_bytes) {
        throw_runtime_exception(env, "RGB buffer is smaller than width * height * 3.");
        return nullptr;
    }

    CallbackContext cb_ctx;
    cb_ctx.env = env;
    cb_ctx.callback_obj = j_callback;
    if (j_callback != nullptr) {
        jclass cb_cls = env->GetObjectClass(j_callback);
        if (cb_cls != nullptr) {
            cb_ctx.on_stage_method = env->GetMethodID(cb_cls, "onStage", "(IFILjava/lang/String;)V");
            env->DeleteLocalRef(cb_cls);
        }
    }

    // Copy RGB24 image data before releasing JNI array pin
    std::vector<uint8_t> rgb_copy(static_cast<size_t>(expected_bytes));
    env->GetByteArrayRegion(
        j_rgb_bytes,
        0,
        expected_bytes,
        reinterpret_cast<jbyte *>(rgb_copy.data())
    );

    llama_model * model = nullptr;
    llama_context * lctx = nullptr;
    mtmd_context * mctx = nullptr;
    mtmd_bitmap * bitmap = nullptr;
    mtmd_input_chunks * chunks = nullptr;
    llama_sampler * sampler = nullptr;
    llama_batch_ext * gen_batch = nullptr;

    auto cleanup = [&]() {
        if (gen_batch != nullptr) {
            llama_batch_ext_free(gen_batch);
            gen_batch = nullptr;
        }
        if (sampler != nullptr) {
            llama_sampler_free(sampler);
            sampler = nullptr;
        }
        if (chunks != nullptr) {
            mtmd_input_chunks_free(chunks);
            chunks = nullptr;
        }
        if (bitmap != nullptr) {
            mtmd_bitmap_free(bitmap);
            bitmap = nullptr;
        }
        if (mctx != nullptr) {
            mtmd_free(mctx);
            mctx = nullptr;
        }
        if (lctx != nullptr) {
            llama_free(lctx);
            lctx = nullptr;
        }
        if (model != nullptr) {
            llama_model_free(model);
            model = nullptr;
        }
    };

    const int32_t safe_threads = std::max<int32_t>(1, n_threads);
    const uint32_t safe_ctx = static_cast<uint32_t>(std::max<int32_t>(1024, n_ctx));
    const uint32_t batch_size = 1024;

    // 1. Load language model GGUF (0% -> 75% of model-load progress bar)
    cb_ctx.progress_offset = 0.0f;
    cb_ctx.progress_scale = 0.75f;
    notify_stage(cb_ctx, kStageLoadingModel, 0.0f, 0, "");

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0; // CPU-only for broad Android & F-Droid compatibility
    mparams.progress_callback = model_progress_callback;
    mparams.progress_callback_user_data = &cb_ctx;

    model = llama_model_load_from_file(model_path.c_str(), mparams);
    if (model == nullptr) {
        cleanup();
        if (g_cancel_requested.load(std::memory_order_relaxed)) {
            throw_runtime_exception(env, "Inference cancelled while loading model.");
        } else {
            throw_runtime_exception(env, "Failed to load GGUF model: " + model_path);
        }
        return nullptr;
    }

    // 2. Initialize llama context
    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = safe_ctx;
    cparams.n_batch = batch_size;
    cparams.n_ubatch = batch_size;
    cparams.n_threads = safe_threads;
    cparams.n_threads_batch = safe_threads;
    cparams.abort_callback = decode_abort_callback;
    cparams.abort_callback_data = nullptr;

    lctx = llama_init_from_model(model, cparams);
    if (lctx == nullptr) {
        cleanup();
        throw_runtime_exception(env, "Failed to allocate llama context (device may be low on RAM).");
        return nullptr;
    }

    // 3. Load multimodal vision projector (mmproj GGUF, 75% -> 100%)
    cb_ctx.progress_offset = 0.75f;
    cb_ctx.progress_scale = 0.25f;

    mtmd_context_params mtmd_params = mtmd_context_params_default();
    mtmd_params.use_gpu = false;
    mtmd_params.n_threads = safe_threads;
    mtmd_params.warmup = false;
    mtmd_params.print_timings = false;
    mtmd_params.progress_callback = model_progress_callback;
    mtmd_params.progress_callback_user_data = &cb_ctx;

    {
        const int32_t n_ubatch = static_cast<int32_t>(llama_n_ubatch(lctx));
        const auto mem = mtmd_get_memory_usage(mmproj_path.c_str(), mtmd_params);
        if (mem.use_non_causal && mem.image_max_tokens > n_ubatch) {
            mtmd_params.image_max_tokens = n_ubatch;
            if (mtmd_params.image_min_tokens > n_ubatch) {
                mtmd_params.image_min_tokens = n_ubatch;
            }
        }
    }

    mctx = mtmd_init_from_file(mmproj_path.c_str(), model, mtmd_params);
    if (mctx == nullptr) {
        cleanup();
        if (g_cancel_requested.load(std::memory_order_relaxed)) {
            throw_runtime_exception(env, "Inference cancelled while loading vision projector.");
        } else {
            throw_runtime_exception(env, "Failed to load multimodal projector: " + mmproj_path);
        }
        return nullptr;
    }

    if (!mtmd_support_vision(mctx)) {
        cleanup();
        throw_runtime_exception(env, "Loaded multimodal projector does not support vision inputs.");
        return nullptr;
    }

    notify_stage(cb_ctx, kStageLoadingModel, 1.0f, 0, "");

    // 4. Tokenize prompt + image and run vision encoding / prompt evaluation
    notify_stage(cb_ctx, kStageEncodingImage, 0.0f, 0, "");

    bitmap = mtmd_bitmap_init(
        static_cast<uint32_t>(image_width),
        static_cast<uint32_t>(image_height),
        rgb_copy.data()
    );
    if (bitmap == nullptr) {
        cleanup();
        throw_runtime_exception(env, "Failed to initialize mtmd bitmap.");
        return nullptr;
    }

    const std::string formatted_prompt = build_chatml_prompt(
        system_prompt,
        user_prompt,
        assistant_prefix,
        mtmd_default_marker()
    );

    mtmd_input_text input_text{};
    input_text.text = formatted_prompt.c_str();
    input_text.text_len = formatted_prompt.size();
    input_text.add_special = true;
    input_text.parse_special = true;

    const mtmd_bitmap * bitmaps[1] = {bitmap};
    chunks = mtmd_input_chunks_init();
    const int32_t tok_res = mtmd_tokenize(mctx, chunks, &input_text, bitmaps, 1);
    if (tok_res != 0) {
        cleanup();
        throw_runtime_exception(env, "mtmd_tokenize failed with code " + std::to_string(tok_res));
        return nullptr;
    }

    llama_pos n_past = 0;
    const int32_t eval_res = mtmd_helper_eval_chunks(
        mctx,
        lctx,
        chunks,
        0,
        0,
        static_cast<int32_t>(batch_size),
        true,
        &n_past
    );
    if (eval_res != 0) {
        cleanup();
        if (g_cancel_requested.load(std::memory_order_relaxed)) {
            throw_runtime_exception(env, "Inference cancelled during image encoding.");
        } else {
            throw_runtime_exception(env, "mtmd_helper_eval_chunks failed with code " + std::to_string(eval_res));
        }
        return nullptr;
    }

    // Vision bitmap and chunks are no longer needed once embeddings are in the KV cache.
    mtmd_input_chunks_free(chunks);
    chunks = nullptr;
    mtmd_bitmap_free(bitmap);
    bitmap = nullptr;
    rgb_copy.clear();
    rgb_copy.shrink_to_fit();

    // 5. Build constrained sampler chain (GBNF JSON grammar + Liquid AI recommended params)
    const llama_vocab * vocab = llama_model_get_vocab(model);
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    sampler = llama_sampler_chain_init(sparams);

    if (!gbnf_grammar.empty()) {
        llama_sampler * grammar_sampler = llama_sampler_init_grammar(vocab, gbnf_grammar.c_str(), "root");
        if (grammar_sampler != nullptr) {
            llama_sampler_chain_add(sampler, grammar_sampler);
        } else {
            __android_log_print(ANDROID_LOG_WARN, kLogTag, "Failed to initialize GBNF grammar; continuing unconstrained.");
        }
    }

    if (repeat_penalty > 1.0f) {
        llama_sampler_chain_add(
            sampler,
            llama_sampler_init_penalties(
                llama_vocab_n_tokens(vocab),
                64,
                repeat_penalty,
                0.0f,
                0.0f
            )
        );
    }

    if (temperature <= 0.0f) {
        llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
    } else {
        if (top_k > 0) {
            llama_sampler_chain_add(sampler, llama_sampler_init_top_k(top_k));
        }
        if (top_p > 0.0f && top_p < 1.0f) {
            llama_sampler_chain_add(sampler, llama_sampler_init_top_p(top_p, 1));
        }
        if (min_p > 0.0f) {
            llama_sampler_chain_add(sampler, llama_sampler_init_min_p(min_p, 1));
        }
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    // 6. Autoregressive token generation loop
    gen_batch = llama_batch_ext_init(lctx);
    if (gen_batch == nullptr) {
        cleanup();
        throw_runtime_exception(env, "Failed to allocate llama_batch_ext.");
        return nullptr;
    }

    std::string generated_utf8;
    std::string pending_utf8;
    const int32_t token_limit = std::max<int32_t>(64, max_tokens);
    std::vector<char> piece_buf(256);

    notify_stage(cb_ctx, kStageGenerating, 0.0f, 0, "");

    for (int32_t step = 0; step < token_limit; ++step) {
        if (g_cancel_requested.load(std::memory_order_relaxed)) {
            cleanup();
            throw_runtime_exception(env, "Inference cancelled by user.");
            return nullptr;
        }

        if (static_cast<uint32_t>(n_past) >= safe_ctx - 1) {
            break;
        }

        const llama_token token = llama_sampler_sample(sampler, lctx, -1);
        if (llama_vocab_is_eog(vocab, token)) {
            break;
        }

        int32_t piece_len = llama_token_to_piece(vocab, token, piece_buf.data(), static_cast<int32_t>(piece_buf.size()), 0, false);
        if (piece_len < 0) {
            piece_buf.resize(static_cast<size_t>(-piece_len) + 1);
            piece_len = llama_token_to_piece(vocab, token, piece_buf.data(), static_cast<int32_t>(piece_buf.size()), 0, false);
        }

        if (piece_len > 0) {
            pending_utf8.append(piece_buf.data(), static_cast<size_t>(piece_len));
            const std::string complete = drain_valid_utf8(pending_utf8);
            if (!complete.empty()) {
                generated_utf8 += complete;
                notify_stage(cb_ctx, kStageGenerating, 0.0f, step + 1, complete);
            }
        }

        llama_batch_ext_clear(gen_batch);
        const int32_t batch_idx = llama_batch_ext_add_token(gen_batch, 0, token);
        if (batch_idx < 0 ||
            !llama_batch_ext_set_pos(gen_batch, batch_idx, &n_past) ||
            !llama_batch_ext_set_output_logits(gen_batch, batch_idx, true)) {
            cleanup();
            throw_runtime_exception(env, "Failed to populate llama_batch_ext.");
            return nullptr;
        }

        const int32_t dec_res = llama_process(lctx, LLAMA_PROCESS_TYPE_DECODE, gen_batch);
        if (dec_res != 0) {
            cleanup();
            if (g_cancel_requested.load(std::memory_order_relaxed)) {
                throw_runtime_exception(env, "Inference cancelled during generation.");
            } else {
                throw_runtime_exception(env, "llama_process decode failed with code " + std::to_string(dec_res));
            }
            return nullptr;
        }
        n_past += 1;
    }

    cleanup();
    return env->NewStringUTF(generated_utf8.c_str());
}
