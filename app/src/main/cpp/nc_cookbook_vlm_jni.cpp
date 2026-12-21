#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <deque>
#include <exception>
#include <mutex>
#include <string>
#include <vector>

#include "ggml.h"
#include "ggml-backend.h"
#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

namespace {

constexpr const char * kLogTag = "NcCookbookVlm";
constexpr jint kStageLoadingModel = 1;
constexpr jint kStageEncodingImage = 2;
constexpr jint kStageGenerating = 3;
constexpr jint kStageThinking = 4;

enum class ExecutionMode : int {
    kUnknown = 0,
    kVulkan = 1,
    kVulkanLlmCpuVision = 2,
    kCpu = 3,
};

std::once_flag g_backend_once;
std::mutex g_backend_dir_mutex;
std::string g_backend_search_dir;
std::atomic<bool> g_cancel_requested{false};
std::atomic<int> g_last_execution_mode{static_cast<int>(ExecutionMode::kUnknown)};
std::atomic<bool> g_vulkan_unsupported{false};

constexpr size_t kMaxRecentErrorLines = 6;
constexpr size_t kMaxErrorLineLength = 400;
std::mutex g_log_mutex;
std::deque<std::string> g_recent_error_lines;
enum ggml_log_level g_last_log_level = GGML_LOG_LEVEL_INFO;

int to_android_log_priority(enum ggml_log_level level) {
    switch (level) {
        case GGML_LOG_LEVEL_ERROR:
            return ANDROID_LOG_ERROR;
        case GGML_LOG_LEVEL_WARN:
            return ANDROID_LOG_WARN;
        case GGML_LOG_LEVEL_DEBUG:
            return ANDROID_LOG_DEBUG;
        case GGML_LOG_LEVEL_INFO:
        case GGML_LOG_LEVEL_NONE:
        case GGML_LOG_LEVEL_CONT:
        default:
            return ANDROID_LOG_INFO;
    }
}

std::string sanitize_log_chunk(const char * text) {
    if (text == nullptr) {
        return {};
    }
    std::string out(text);
    while (!out.empty() && (out.back() == '\n' || out.back() == '\r')) {
        out.pop_back();
    }
    for (char & c : out) {
        if (c == '\r' || c == '\n') {
            c = ' ';
        }
    }
    return out;
}

void llama_android_log_callback(enum ggml_log_level level, const char * text, void * /*user_data*/) {
    if (text == nullptr || text[0] == '\0') {
        return;
    }

    std::lock_guard<std::mutex> lock(g_log_mutex);
    const enum ggml_log_level effective_level =
        (level == GGML_LOG_LEVEL_CONT) ? g_last_log_level : level;
    if (level != GGML_LOG_LEVEL_CONT) {
        g_last_log_level = effective_level;
    }

    const std::string line = sanitize_log_chunk(text);
    if (line.empty()) {
        return;
    }

    __android_log_print(to_android_log_priority(effective_level), kLogTag, "%s", line.c_str());

    if (effective_level == GGML_LOG_LEVEL_ERROR || effective_level == GGML_LOG_LEVEL_WARN) {
        if (level == GGML_LOG_LEVEL_CONT && !g_recent_error_lines.empty()) {
            std::string & last = g_recent_error_lines.back();
            if (last.size() < kMaxErrorLineLength) {
                last.append(line.substr(0, kMaxErrorLineLength - last.size()));
            }
        } else {
            g_recent_error_lines.push_back(line.substr(0, kMaxErrorLineLength));
            while (g_recent_error_lines.size() > kMaxRecentErrorLines) {
                g_recent_error_lines.pop_front();
            }
        }
    }
}

void clear_recent_error_logs() {
    std::lock_guard<std::mutex> lock(g_log_mutex);
    g_recent_error_lines.clear();
    g_last_log_level = GGML_LOG_LEVEL_INFO;
}

std::string format_recent_error_logs() {
    std::lock_guard<std::mutex> lock(g_log_mutex);
    if (g_recent_error_lines.empty()) {
        return {};
    }
    std::string combined;
    for (size_t i = 0; i < g_recent_error_lines.size(); ++i) {
        if (i > 0) {
            combined += "\n";
        }
        combined += g_recent_error_lines[i];
    }
    return combined;
}

std::string append_native_log_detail(const std::string & base_message) {
    const std::string logs = format_recent_error_logs();
    if (logs.empty()) {
        return base_message;
    }
    return base_message + "\n" + logs;
}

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

std::string format_prompt_for_model(
    const llama_model * model,
    const std::string & system_prompt,
    const std::string & user_prompt,
    const std::string & assistant_prefix,
    const char * media_marker
) {
    const char * model_template = (model != nullptr) ? llama_model_chat_template(model, nullptr) : nullptr;
    if (model_template != nullptr && model_template[0] != '\0') {
        const std::string user_with_media = std::string(media_marker) + "\n" + user_prompt;
        std::vector<llama_chat_message> messages;
        if (!system_prompt.empty()) {
            messages.push_back({"system", system_prompt.c_str()});
        }
        messages.push_back({"user", user_with_media.c_str()});

        int32_t needed = llama_chat_apply_template(
            model_template,
            messages.data(),
            messages.size(),
            true,
            nullptr,
            0
        );
        if (needed > 0) {
            std::string formatted(static_cast<size_t>(needed), '\0');
            int32_t written = llama_chat_apply_template(
                model_template,
                messages.data(),
                messages.size(),
                true,
                formatted.data(),
                static_cast<int32_t>(formatted.size()) + 1
            );
            if (written > 0) {
                formatted.resize(static_cast<size_t>(written));
                if (!assistant_prefix.empty()) {
                    const auto ends_with = [](const std::string & s, const std::string & suffix) {
                        return s.size() >= suffix.size() &&
                               s.compare(s.size() - suffix.size(), suffix.size(), suffix) == 0;
                    };
                    if (!ends_with(formatted, assistant_prefix)) {
                        const std::string think_tag = "<think>";
                        if (assistant_prefix.compare(0, think_tag.size(), think_tag) == 0) {
                            if (ends_with(formatted, "<think>\n")) {
                                formatted.erase(formatted.size() - 8);
                            } else if (ends_with(formatted, "<think>")) {
                                formatted.erase(formatted.size() - 7);
                            }
                        }
                        formatted += assistant_prefix;
                    }
                }
                return formatted;
            }
        }
    }
    return build_chatml_prompt(system_prompt, user_prompt, assistant_prefix, media_marker);
}

bool is_gpu_device(ggml_backend_dev_t dev) {
    if (dev == nullptr) {
        return false;
    }
    const enum ggml_backend_dev_type dev_type = ggml_backend_dev_type(dev);
    return dev_type == GGML_BACKEND_DEVICE_TYPE_GPU ||
           dev_type == GGML_BACKEND_DEVICE_TYPE_IGPU;
}

std::vector<ggml_backend_dev_t> list_gpu_devices() {
    std::vector<ggml_backend_dev_t> devices;
    const size_t dev_count = ggml_backend_dev_count();
    for (size_t i = 0; i < dev_count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (is_gpu_device(dev)) {
            devices.push_back(dev);
        }
    }
    return devices;
}

std::string detect_self_library_dir() {
    Dl_info dl_info{};
    if (dladdr(reinterpret_cast<const void *>(&detect_self_library_dir), &dl_info) == 0 ||
        dl_info.dli_fname == nullptr) {
        return {};
    }
    const std::string lib_path(dl_info.dli_fname);
    const size_t slash = lib_path.find_last_of('/');
    if (slash == std::string::npos || slash == 0) {
        return {};
    }
    return lib_path.substr(0, slash);
}

void ensure_backend_initialized() {
    std::call_once(g_backend_once, []() {
        ggml_log_set(llama_android_log_callback, nullptr);
        llama_log_set(llama_android_log_callback, nullptr);
        mtmd_helper_log_set(llama_android_log_callback, nullptr);

        std::string backend_dir;
        {
            std::lock_guard<std::mutex> lock(g_backend_dir_mutex);
            backend_dir = g_backend_search_dir;
        }
        if (backend_dir.empty()) {
            backend_dir = detect_self_library_dir();
        }

        if (!backend_dir.empty()) {
            __android_log_print(
                ANDROID_LOG_INFO,
                kLogTag,
                "Loading dynamic ggml backends from: %s",
                backend_dir.c_str()
            );
            ggml_backend_load_all_from_path(backend_dir.c_str());
        } else {
            __android_log_print(
                ANDROID_LOG_WARN,
                kLogTag,
                "Native library directory unknown; falling back to ggml_backend_load_all()."
            );
            ggml_backend_load_all();
        }

        llama_backend_init();

        const size_t total_devs = ggml_backend_dev_count();
        __android_log_print(
            ANDROID_LOG_INFO,
            kLogTag,
            "Registered %zu ggml backend device(s).",
            total_devs
        );
        for (size_t i = 0; i < total_devs; ++i) {
            ggml_backend_dev_t dev = ggml_backend_dev_get(i);
            if (dev == nullptr) {
                continue;
            }
            const char * name = ggml_backend_dev_name(dev);
            const char * desc = ggml_backend_dev_description(dev);
            __android_log_print(
                ANDROID_LOG_INFO,
                kLogTag,
                "  Backend device[%zu]: %s (%s)",
                i,
                name != nullptr ? name : "unknown",
                desc != nullptr ? desc : ""
            );
        }

        const auto gpus = list_gpu_devices();
        if (gpus.empty()) {
            __android_log_print(
                ANDROID_LOG_INFO,
                kLogTag,
                "Initialized llama.cpp backend: no Vulkan GPU device detected, using CPU."
            );
        } else {
            for (ggml_backend_dev_t dev : gpus) {
                const char * name = ggml_backend_dev_name(dev);
                const char * desc = ggml_backend_dev_description(dev);
                const char * kind =
                    ggml_backend_dev_type(dev) == GGML_BACKEND_DEVICE_TYPE_IGPU ? "iGPU" : "GPU";
                __android_log_print(
                    ANDROID_LOG_INFO,
                    kLogTag,
                    "Initialized llama.cpp backend: detected %s %s (%s)",
                    kind,
                    name != nullptr ? name : "unknown",
                    desc != nullptr ? desc : ""
                );
            }
        }
    });
}

struct ExtractionConfig {
    std::string model_path;
    std::string mmproj_path;
    std::string system_prompt;
    std::string user_prompt;
    std::string assistant_prefix;
    std::string gbnf_grammar;
    std::string thinking_stop_marker;
    int32_t max_thinking_tokens = 0;
    int32_t image_width = 0;
    int32_t image_height = 0;
    int32_t n_threads = 4;
    int32_t n_ctx = 4096;
    float temperature = 0.0f;
    int32_t top_k = 0;
    float top_p = 1.0f;
    float min_p = 0.0f;
    float repeat_penalty = 1.0f;
    int32_t max_tokens = 1024;
};

struct ExtractionAttemptResult {
    bool success = false;
    bool can_fallback_to_cpu = false;
    ExecutionMode execution_mode = ExecutionMode::kCpu;
    std::string generated_utf8;
    std::string error_message;
};

llama_sampler * build_sampler_chain(
    const llama_vocab * vocab,
    const ExtractionConfig & cfg,
    bool include_grammar,
    std::string & error_out
) {
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * chain = llama_sampler_chain_init(sparams);
    if (chain == nullptr) {
        error_out = "Failed to initialize llama.cpp sampler chain.";
        return nullptr;
    }

    if (include_grammar && !cfg.gbnf_grammar.empty()) {
        llama_sampler * grammar_sampler = llama_sampler_init_grammar(vocab, cfg.gbnf_grammar.c_str(), "root");
        if (grammar_sampler != nullptr) {
            llama_sampler_chain_add(chain, grammar_sampler);
        } else {
            __android_log_print(
                ANDROID_LOG_ERROR,
                kLogTag,
                "Failed to initialize GBNF grammar for structured JSON output."
            );
            llama_sampler_free(chain);
            error_out = append_native_log_detail("Failed to initialize GBNF grammar for structured JSON output.");
            return nullptr;
        }
    }

    if (cfg.repeat_penalty > 1.0f) {
        llama_sampler_chain_add(
            chain,
            llama_sampler_init_penalties(
                llama_vocab_n_tokens(vocab),
                64,
                cfg.repeat_penalty,
                0.0f,
                0.0f
            )
        );
    }

    if (cfg.temperature <= 0.0f) {
        llama_sampler_chain_add(chain, llama_sampler_init_greedy());
    } else {
        if (cfg.top_k > 0) {
            llama_sampler_chain_add(chain, llama_sampler_init_top_k(cfg.top_k));
        }
        if (cfg.top_p > 0.0f && cfg.top_p < 1.0f) {
            llama_sampler_chain_add(chain, llama_sampler_init_top_p(cfg.top_p, 1));
        }
        if (cfg.min_p > 0.0f) {
            llama_sampler_chain_add(chain, llama_sampler_init_min_p(cfg.min_p, 1));
        }
        llama_sampler_chain_add(chain, llama_sampler_init_temp(cfg.temperature));
        llama_sampler_chain_add(chain, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }
    return chain;
}

std::vector<llama_token> tokenize_marker(
    const llama_vocab * vocab,
    const std::string & marker
) {
    if (vocab == nullptr || marker.empty()) {
        return {};
    }
    const int32_t max_tokens = static_cast<int32_t>(marker.size()) + 8;
    std::vector<llama_token> tokens(static_cast<size_t>(max_tokens));
    int32_t count = llama_tokenize(
        vocab,
        marker.c_str(),
        static_cast<int32_t>(marker.size()),
        tokens.data(),
        max_tokens,
        /*add_special=*/false,
        /*parse_special=*/true
    );
    if (count < 0) {
        tokens.resize(static_cast<size_t>(-count));
        count = llama_tokenize(
            vocab,
            marker.c_str(),
            static_cast<int32_t>(marker.size()),
            tokens.data(),
            static_cast<int32_t>(tokens.size()),
            /*add_special=*/false,
            /*parse_special=*/true
        );
    }
    if (count <= 0) {
        return {};
    }
    tokens.resize(static_cast<size_t>(count));
    return tokens;
}

std::string token_to_piece_str(
    const llama_vocab * vocab,
    llama_token token,
    bool special,
    std::vector<char> & piece_buf
) {
    int32_t piece_len = llama_token_to_piece(
        vocab,
        token,
        piece_buf.data(),
        static_cast<int32_t>(piece_buf.size()),
        0,
        special
    );
    if (piece_len < 0) {
        piece_buf.resize(static_cast<size_t>(-piece_len) + 1);
        piece_len = llama_token_to_piece(
            vocab,
            token,
            piece_buf.data(),
            static_cast<int32_t>(piece_buf.size()),
            0,
            special
        );
    }
    if (piece_len <= 0) {
        return {};
    }
    return std::string(piece_buf.data(), static_cast<size_t>(piece_len));
}

ExtractionAttemptResult run_extraction_attempt(
    const ExtractionConfig & cfg,
    const std::vector<uint8_t> & rgb_copy,
    bool use_gpu,
    CallbackContext & cb_ctx
) {
    clear_recent_error_logs();

    ExtractionAttemptResult result;
    result.execution_mode = use_gpu ? ExecutionMode::kVulkan : ExecutionMode::kCpu;
    g_last_execution_mode.store(static_cast<int>(result.execution_mode), std::memory_order_relaxed);

    llama_model * model = nullptr;
    llama_context * lctx = nullptr;
    mtmd_context * mctx = nullptr;
    mtmd_bitmap * bitmap = nullptr;
    mtmd_input_chunks * chunks = nullptr;
    llama_sampler * sampler = nullptr;
    llama_batch_ext * gen_batch = nullptr;
    bool emitted_any_token = false;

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

    try {
        const int32_t safe_threads = std::max<int32_t>(1, cfg.n_threads);
        const uint32_t safe_ctx = static_cast<uint32_t>(std::max<int32_t>(1024, cfg.n_ctx));
        const uint32_t batch_size = 1024;

        auto check_cancelled = [&](const char * stage_message) -> bool {
            if (!g_cancel_requested.load(std::memory_order_relaxed)) {
                return false;
            }
            cleanup();
            result.error_message = stage_message;
            return true;
        };

        // 1. Load language model GGUF (0% -> 75% of model-load progress bar)
        if (ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU) == nullptr) {
            cleanup();
            result.error_message = append_native_log_detail(
                "No ggml CPU backend was loaded from the app's native library directory."
            );
            return result;
        }
        cb_ctx.progress_offset = 0.0f;
        cb_ctx.progress_scale = 0.75f;
        notify_stage(cb_ctx, kStageLoadingModel, 0.0f, 0, "");
        if (check_cancelled("Inference cancelled before loading model.")) {
            return result;
        }

        ggml_backend_dev_t cpu_only_devices[1] = {nullptr};
        llama_model_params mparams = llama_model_default_params();
        mparams.n_gpu_layers = use_gpu ? -1 : 0;
        if (!use_gpu) {
            // Passing a non-null empty device list prevents llama_prepare_model_devices()
            // from enumerating and initializing unsupported GPU backends (e.g. Vulkan
            // devices lacking 16-bit storage) during CPU-only loading.
            mparams.devices = cpu_only_devices;
        }
        mparams.progress_callback = model_progress_callback;
        mparams.progress_callback_user_data = &cb_ctx;

        model = llama_model_load_from_file(cfg.model_path.c_str(), mparams);
        if (model == nullptr) {
            cleanup();
            if (g_cancel_requested.load(std::memory_order_relaxed)) {
                result.error_message = "Inference cancelled while loading model.";
            } else {
                result.can_fallback_to_cpu = use_gpu;
                result.error_message = append_native_log_detail("Failed to load GGUF model: " + cfg.model_path);
            }
            return result;
        }
        if (check_cancelled("Inference cancelled after loading model.")) {
            return result;
        }

        // 2. Initialize llama context
        llama_context_params cparams = llama_context_default_params();
        cparams.n_ctx = safe_ctx;
        cparams.n_batch = batch_size;
        cparams.n_ubatch = batch_size;
        cparams.n_threads = safe_threads;
        cparams.n_threads_batch = safe_threads;
        cparams.offload_kqv = use_gpu;
        cparams.op_offload = use_gpu;
        cparams.abort_callback = decode_abort_callback;
        cparams.abort_callback_data = nullptr;

        lctx = llama_init_from_model(model, cparams);
        if (lctx == nullptr) {
            cleanup();
            if (g_cancel_requested.load(std::memory_order_relaxed)) {
                result.error_message = "Inference cancelled while allocating llama context.";
            } else {
                result.can_fallback_to_cpu = use_gpu;
                result.error_message = append_native_log_detail("Failed to allocate llama context (device may be low on RAM).");
            }
            return result;
        }
        if (check_cancelled("Inference cancelled before loading vision projector.")) {
            return result;
        }

        // 3. Load multimodal vision projector (mmproj GGUF, 75% -> 100%)
        cb_ctx.progress_offset = 0.75f;
        cb_ctx.progress_scale = 0.25f;

        auto build_mtmd_params = [&](bool mmproj_use_gpu) {
            mtmd_context_params params = mtmd_context_params_default();
            params.use_gpu = mmproj_use_gpu;
            params.n_threads = safe_threads;
            params.warmup = false;
            params.print_timings = false;
            params.progress_callback = model_progress_callback;
            params.progress_callback_user_data = &cb_ctx;

            const int32_t n_ubatch = static_cast<int32_t>(llama_n_ubatch(lctx));
            const auto mem = mtmd_get_memory_usage(cfg.mmproj_path.c_str(), params);
            if (mem.use_non_causal && mem.image_max_tokens > n_ubatch) {
                params.image_max_tokens = n_ubatch;
                if (params.image_min_tokens > n_ubatch) {
                    params.image_min_tokens = n_ubatch;
                }
            }
            return params;
        };

        bool vision_on_gpu = use_gpu;
        mtmd_context_params mtmd_params = build_mtmd_params(use_gpu);
        mctx = mtmd_init_from_file(cfg.mmproj_path.c_str(), model, mtmd_params);

        if (mctx == nullptr && use_gpu && !g_cancel_requested.load(std::memory_order_relaxed)) {
            __android_log_print(
                ANDROID_LOG_WARN,
                kLogTag,
                "Failed to load multimodal projector on Vulkan GPU; falling back to CPU for vision encoder."
            );
            vision_on_gpu = false;
            mtmd_params = build_mtmd_params(false);
            mctx = mtmd_init_from_file(cfg.mmproj_path.c_str(), model, mtmd_params);
        }

        if (mctx == nullptr) {
            cleanup();
            if (g_cancel_requested.load(std::memory_order_relaxed)) {
                result.error_message = "Inference cancelled while loading vision projector.";
            } else {
                result.can_fallback_to_cpu = use_gpu;
                result.error_message = append_native_log_detail("Failed to load multimodal projector: " + cfg.mmproj_path);
            }
            return result;
        }
        if (check_cancelled("Inference cancelled after loading vision projector.")) {
            return result;
        }

        if (!mtmd_support_vision(mctx)) {
            cleanup();
            result.error_message = "Loaded multimodal projector does not support vision inputs.";
            return result;
        }

        result.execution_mode =
            use_gpu
                ? (vision_on_gpu ? ExecutionMode::kVulkan : ExecutionMode::kVulkanLlmCpuVision)
                : ExecutionMode::kCpu;
        g_last_execution_mode.store(static_cast<int>(result.execution_mode), std::memory_order_relaxed);

        notify_stage(cb_ctx, kStageLoadingModel, 1.0f, 0, "");

        // 4. Tokenize prompt + image and run vision encoding / prompt evaluation
        notify_stage(cb_ctx, kStageEncodingImage, 0.0f, 0, "");

        bitmap = mtmd_bitmap_init(
            static_cast<uint32_t>(cfg.image_width),
            static_cast<uint32_t>(cfg.image_height),
            rgb_copy.data()
        );
        if (bitmap == nullptr) {
            cleanup();
            result.error_message = "Failed to initialize mtmd bitmap.";
            return result;
        }

        const std::string formatted_prompt = format_prompt_for_model(
            model,
            cfg.system_prompt,
            cfg.user_prompt,
            cfg.assistant_prefix,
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
            result.error_message = append_native_log_detail("mtmd_tokenize failed with code " + std::to_string(tok_res));
            return result;
        }
        if (check_cancelled("Inference cancelled before image encoding.")) {
            return result;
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
                result.error_message = "Inference cancelled during image encoding.";
            } else {
                result.can_fallback_to_cpu = use_gpu;
                result.error_message = append_native_log_detail("mtmd_helper_eval_chunks failed with code " + std::to_string(eval_res));
            }
            return result;
        }
        if (check_cancelled("Inference cancelled after image encoding.")) {
            return result;
        }

        // Vision bitmap and chunks are no longer needed once embeddings are in the KV cache.
        mtmd_input_chunks_free(chunks);
        chunks = nullptr;
        mtmd_bitmap_free(bitmap);
        bitmap = nullptr;

        // 5. Initialize generation batch and optional unconstrained thinking phase
        const llama_vocab * vocab = llama_model_get_vocab(model);
        gen_batch = llama_batch_ext_init(lctx);
        if (gen_batch == nullptr) {
            cleanup();
            result.can_fallback_to_cpu = use_gpu;
            result.error_message = "Failed to allocate llama_batch_ext.";
            return result;
        }

        auto decode_single_token = [&](llama_token token, bool request_logits) -> int32_t {
            llama_batch_ext_clear(gen_batch);
            const int32_t batch_idx = llama_batch_ext_add_token(gen_batch, 0, token);
            if (batch_idx < 0 ||
                !llama_batch_ext_set_pos(gen_batch, batch_idx, &n_past) ||
                !llama_batch_ext_set_output_logits(gen_batch, batch_idx, request_logits)) {
                return -1000;
            }
            const int32_t dec_res = llama_process(lctx, LLAMA_PROCESS_TYPE_DECODE, gen_batch);
            if (dec_res == 0) {
                n_past += 1;
            }
            return dec_res;
        };

        std::vector<char> piece_buf(256);

        if (!cfg.thinking_stop_marker.empty() && cfg.max_thinking_tokens > 0) {
            const std::vector<llama_token> stop_tokens = tokenize_marker(vocab, cfg.thinking_stop_marker);
            std::string thinking_sampler_error;
            sampler = build_sampler_chain(vocab, cfg, /*include_grammar=*/false, thinking_sampler_error);
            if (sampler == nullptr) {
                cleanup();
                result.error_message = thinking_sampler_error;
                return result;
            }

            const int32_t json_reserve = std::max<int32_t>(cfg.max_tokens, 256);
            const int32_t available_for_thinking =
                static_cast<int32_t>(safe_ctx) -
                static_cast<int32_t>(n_past) -
                json_reserve -
                static_cast<int32_t>(stop_tokens.size()) - 2;
            const int32_t thinking_limit =
                std::max<int32_t>(0, std::min<int32_t>(cfg.max_thinking_tokens, available_for_thinking));

            std::string thinking_pending_utf8;
            std::string marker_tail;
            const size_t max_tail_len = cfg.thinking_stop_marker.size() + 32;
            bool found_stop_marker = false;

            notify_stage(cb_ctx, kStageThinking, 0.0f, 0, "");

            for (int32_t step = 0; step < thinking_limit; ++step) {
                if (g_cancel_requested.load(std::memory_order_relaxed)) {
                    cleanup();
                    result.error_message = "Inference cancelled by user.";
                    return result;
                }
                if (static_cast<uint32_t>(n_past) >= safe_ctx - 1) {
                    break;
                }

                const llama_token token = llama_sampler_sample(sampler, lctx, -1);
                if (llama_vocab_is_eog(vocab, token)) {
                    break;
                }

                const int32_t dec_res = decode_single_token(token, /*request_logits=*/true);
                if (dec_res != 0) {
                    cleanup();
                    if (g_cancel_requested.load(std::memory_order_relaxed)) {
                        result.error_message = "Inference cancelled during thinking.";
                    } else if (dec_res == -1000) {
                        result.error_message = "Failed to populate llama_batch_ext.";
                    } else {
                        result.can_fallback_to_cpu = use_gpu && !emitted_any_token;
                        result.error_message = append_native_log_detail(
                            "llama_process decode failed with code " + std::to_string(dec_res)
                        );
                    }
                    return result;
                }

                emitted_any_token = true;

                if (stop_tokens.size() == 1 && token == stop_tokens[0]) {
                    found_stop_marker = true;
                    break;
                }

                const std::string special_piece = token_to_piece_str(vocab, token, /*special=*/true, piece_buf);
                if (!special_piece.empty()) {
                    marker_tail += special_piece;
                    if (marker_tail.size() > max_tail_len) {
                        marker_tail.erase(0, marker_tail.size() - max_tail_len);
                    }
                    if (marker_tail.find(cfg.thinking_stop_marker) != std::string::npos) {
                        found_stop_marker = true;
                        break;
                    }
                }

                const std::string visible_piece = token_to_piece_str(vocab, token, /*special=*/false, piece_buf);
                if (!visible_piece.empty()) {
                    thinking_pending_utf8 += visible_piece;
                    const std::string complete = drain_valid_utf8(thinking_pending_utf8);
                    if (!complete.empty()) {
                        notify_stage(cb_ctx, kStageThinking, 0.0f, step + 1, complete);
                    }
                }
            }

            llama_sampler_free(sampler);
            sampler = nullptr;

            // If thinking ended before emitting the closing marker (e.g. token budget hit),
            // inject the closing marker so the model transitions cleanly into constrained JSON.
            if (!found_stop_marker && !stop_tokens.empty()) {
                for (size_t i = 0; i < stop_tokens.size(); ++i) {
                    if (g_cancel_requested.load(std::memory_order_relaxed)) {
                        cleanup();
                        result.error_message = "Inference cancelled by user.";
                        return result;
                    }
                    if (static_cast<uint32_t>(n_past) >= safe_ctx - 1) {
                        break;
                    }
                    const bool want_logits = (i + 1 == stop_tokens.size());
                    const int32_t dec_res = decode_single_token(stop_tokens[i], want_logits);
                    if (dec_res != 0) {
                        cleanup();
                        result.error_message = append_native_log_detail(
                            "Failed to evaluate thinking stop marker (code " + std::to_string(dec_res) + ")"
                        );
                        return result;
                    }
                }
            }
        }

        if (static_cast<uint32_t>(n_past) >= safe_ctx - 1) {
            cleanup();
            result.error_message =
                "Context window (" + std::to_string(safe_ctx) +
                " tokens) was exhausted before recipe JSON could be generated.";
            return result;
        }

        // 6. Build GBNF-constrained sampler chain and generate recipe JSON
        std::string json_sampler_error;
        sampler = build_sampler_chain(vocab, cfg, /*include_grammar=*/true, json_sampler_error);
        if (sampler == nullptr) {
            cleanup();
            result.error_message = json_sampler_error;
            return result;
        }

        std::string generated_utf8;
        std::string pending_utf8;
        const int32_t token_limit = std::max<int32_t>(1, cfg.max_tokens);

        notify_stage(cb_ctx, kStageGenerating, 0.0f, 0, "");

        for (int32_t step = 0; step < token_limit; ++step) {
            if (g_cancel_requested.load(std::memory_order_relaxed)) {
                cleanup();
                result.error_message = "Inference cancelled by user.";
                return result;
            }

            if (static_cast<uint32_t>(n_past) >= safe_ctx - 1) {
                break;
            }

            const llama_token token = llama_sampler_sample(sampler, lctx, -1);
            if (llama_vocab_is_eog(vocab, token)) {
                break;
            }

            const std::string visible_piece = token_to_piece_str(vocab, token, /*special=*/false, piece_buf);
            if (!visible_piece.empty()) {
                pending_utf8 += visible_piece;
                const std::string complete = drain_valid_utf8(pending_utf8);
                if (!complete.empty()) {
                    generated_utf8 += complete;
                    emitted_any_token = true;
                    notify_stage(cb_ctx, kStageGenerating, 0.0f, step + 1, complete);
                }
            }

            const int32_t dec_res = decode_single_token(token, /*request_logits=*/true);
            if (dec_res != 0) {
                cleanup();
                if (g_cancel_requested.load(std::memory_order_relaxed)) {
                    result.error_message = "Inference cancelled during generation.";
                } else if (dec_res == -1000) {
                    result.error_message = "Failed to populate llama_batch_ext.";
                } else {
                    result.can_fallback_to_cpu = use_gpu && !emitted_any_token;
                    result.error_message = append_native_log_detail("llama_process decode failed with code " + std::to_string(dec_res));
                }
                return result;
            }
        }

        cleanup();
        result.success = true;
        result.generated_utf8 = std::move(generated_utf8);
        return result;
    } catch (const std::exception & e) {
        cleanup();
        result.can_fallback_to_cpu =
            use_gpu && !emitted_any_token && !g_cancel_requested.load(std::memory_order_relaxed);
        result.error_message = std::string("Native llama.cpp exception: ") + e.what();
        return result;
    } catch (...) {
        cleanup();
        result.can_fallback_to_cpu =
            use_gpu && !emitted_any_token && !g_cancel_requested.load(std::memory_order_relaxed);
        result.error_message = "Unknown native exception during llama.cpp inference.";
        return result;
    }
}

} // namespace

extern "C" JNIEXPORT void JNICALL
Java_de_lukasneugebauer_nextcloudcookbook_recipescan_data_jni_LlamaMtmdBridge_nativeSetBackendSearchDir(
    JNIEnv * env,
    jclass /*clazz*/,
    jstring j_dir
) {
    const std::string dir = jstring_to_utf8(env, j_dir);
    if (!dir.empty()) {
        std::lock_guard<std::mutex> lock(g_backend_dir_mutex);
        g_backend_search_dir = dir;
    }
}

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
    ensure_backend_initialized();

    const auto gpus = list_gpu_devices();
    const auto mode = static_cast<ExecutionMode>(g_last_execution_mode.load(std::memory_order_relaxed));

    std::string info;
    switch (mode) {
        case ExecutionMode::kVulkan:
            info = "Vulkan";
            break;
        case ExecutionMode::kVulkanLlmCpuVision:
            info = "Vulkan (CPU vision)";
            break;
        case ExecutionMode::kCpu:
            info = "CPU";
            break;
        case ExecutionMode::kUnknown:
        default:
            info = gpus.empty() ? "CPU" : "Vulkan";
            break;
    }

    for (ggml_backend_dev_t dev : gpus) {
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
    jstring j_thinking_stop_marker,
    jint max_thinking_tokens,
    jobject j_callback
) {
    g_cancel_requested.store(false, std::memory_order_relaxed);
    ensure_backend_initialized();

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

    ExtractionConfig cfg;
    cfg.model_path = jstring_to_utf8(env, j_model_path);
    cfg.mmproj_path = jstring_to_utf8(env, j_mmproj_path);
    cfg.system_prompt = jstring_to_utf8(env, j_system_prompt);
    cfg.user_prompt = jstring_to_utf8(env, j_user_prompt);
    cfg.assistant_prefix = jstring_to_utf8(env, j_assistant_prefix);
    cfg.gbnf_grammar = jstring_to_utf8(env, j_gbnf_grammar);
    cfg.image_width = static_cast<int32_t>(image_width);
    cfg.image_height = static_cast<int32_t>(image_height);
    cfg.n_threads = static_cast<int32_t>(n_threads);
    cfg.n_ctx = static_cast<int32_t>(n_ctx);
    cfg.temperature = static_cast<float>(temperature);
    cfg.top_k = static_cast<int32_t>(top_k);
    cfg.top_p = static_cast<float>(top_p);
    cfg.min_p = static_cast<float>(min_p);
    cfg.repeat_penalty = static_cast<float>(repeat_penalty);
    cfg.max_tokens = static_cast<int32_t>(max_tokens);
    cfg.thinking_stop_marker = jstring_to_utf8(env, j_thinking_stop_marker);
    cfg.max_thinking_tokens = static_cast<int32_t>(max_thinking_tokens);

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

    const bool try_gpu =
        !g_vulkan_unsupported.load(std::memory_order_relaxed) && !list_gpu_devices().empty();
    ExtractionAttemptResult attempt =
        run_extraction_attempt(cfg, rgb_copy, /*use_gpu=*/try_gpu, cb_ctx);

    if (!attempt.success && attempt.can_fallback_to_cpu &&
        !g_cancel_requested.load(std::memory_order_relaxed)) {
        const std::string vulkan_error = attempt.error_message;
        if (vulkan_error.find("Unsupported device") != std::string::npos) {
            g_vulkan_unsupported.store(true, std::memory_order_relaxed);
        }
        __android_log_print(
            ANDROID_LOG_WARN,
            kLogTag,
            "Vulkan GPU inference failed (%s); falling back to CPU.",
            vulkan_error.c_str()
        );
        attempt = run_extraction_attempt(cfg, rgb_copy, /*use_gpu=*/false, cb_ctx);
        if (!attempt.success && !vulkan_error.empty()) {
            attempt.error_message = "CPU: " + attempt.error_message + "\nVulkan: " + vulkan_error;
        }
    }

    if (!attempt.success) {
        throw_runtime_exception(env, attempt.error_message);
        return nullptr;
    }

    g_last_execution_mode.store(static_cast<int>(attempt.execution_mode), std::memory_order_relaxed);
    return env->NewStringUTF(attempt.generated_utf8.c_str());
}
