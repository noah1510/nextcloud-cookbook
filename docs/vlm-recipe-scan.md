# On-Device Recipe Scanning with Local Vision-Language Models (LFM-VL + llama.cpp)

This document describes the prototype implementation for creating Nextcloud Cookbook recipes directly from photos of cookbooks, magazines, or handwritten notes (cf. upstream issue [lneugebauer/nextcloud-cookbook#141](https://github.com/lneugebauer/nextcloud-cookbook/issues/141)) using a local Vision-Language Model (Liquid AI LFM-VL) running 100% on-device.

## Goals & FOSS / F-Droid Compliance

- **No manual text region selection**: A single photo of a recipe page is parsed end-to-end into structured fields (title, description, servings, preparation/cook/total times, category, keywords, tools, ingredients, instructions) that pre-fill the existing `RecipeCreateScreen` form for human review and editing.
- **100% on-device privacy**: Photos are processed locally and never uploaded to any third-party cloud API. Only the user-reviewed recipe is sent to the user's Nextcloud server.
- **FOSS / F-Droid friendly**:
  - Uses upstream open-source [`ggml-org/llama.cpp`](https://github.com/ggml-org/llama.cpp) (MIT) with `libmtmd` multimodal support and GBNF grammar-constrained JSON output.
  - Zero Google ML Kit, zero Play Services, and zero proprietary/closed SDK dependencies (no closed LEAP SDK).
  - Model weights (~1.2 GB) are **not bundled** in the APK; users opt in and download/verify/delete them in app-private storage (`filesDir/vlm_models/`).

## Supported Local Models (Preselected Catalog + Custom Models)

All preselected models in `VlmModelCatalog` are verified against the pinned `llama.cpp` release (`v1.2.0`) and its `libmtmd` vision projectors. Where available in good quality, **`Q4_0`** weights are preferred to take advantage of `GGML_CPU_KLEIDIAI=ON` ARMv8.2+ acceleration, paired with **`Q8_0`** vision projectors (`mmproj`) to minimize RAM usage and CPU image-encoding latency.

| Model | GGUF Weights | Vision Projector (`mmproj`) | Total Download | Rec. RAM | License | Notes (`llama.cpp v1.2.0`) |
| --- | --- | --- | --- | --- | --- | --- |
| **LFM3-VL-2B (QAD Q4_0)** *(Recommended)* | `LFM3-VL-2B-QAD-Q4_0.gguf` (1001.0 MiB) | `mmproj-LFM3-VL-2B-Q8_0.gguf` (193.6 MiB) | **~1.17 GiB** | **6 GB+** | LFM Open License v1.0 | `LiquidAI/LFM3-VL-2B-GGUF` · `lfm3` + `lfm3vl`; `<think></think>` disables chain-of-thought. |
| **Qwen3.5-0.8B (Q4_0)** | `Qwen3.5-0.8B-Q4_0.gguf` (537.0 MiB) | `mmproj-Qwen3.5-0.8B-Q8_0.gguf` (110.6 MiB) | **~0.63 GiB** | **4 GB+** | Apache 2.0 | `ggml-org/Qwen3.5-0.8B-GGUF` · `qwen35` + `qwen3vl_merger`; KleidiAI `Q4_0`, fast on CPU; `<think>\n\n</think>\n\n`. |
| **Qwen3.5-2B (Q4_K_M)** | `Qwen3.5-2B.Q4_K_M.gguf` (1211.9 MiB) | `Qwen3.5-2B.mmproj-Q8_0.gguf` (347.8 MiB) | **~1.52 GiB** | **6 GB+** | Apache 2.0 | `mradermacher/Qwen3.5-2B-GGUF` · `qwen35` + `qwen3vl_merger`; strong multilingual OCR; `<think>\n\n</think>\n\n`. |
| **Qwen3-VL-2B-Instruct (Q4_K_M)** | `Qwen3VL-2B-Instruct-Q4_K_M.gguf` (1056.1 MiB) | `mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf` (424.4 MiB) | **~1.45 GiB** | **6 GB+** | Apache 2.0 | `Qwen/Qwen3-VL-2B-Instruct-GGUF` · `qwen3vl` + `qwen3vl_merger`; non-thinking instruct model. |
| **MiniCPM-V 4.7-1B (Q4_0)** | `MiniCPM-V-4_7-1B-Q4_0.gguf` (614.3 MiB) | `mmproj-model-f16.gguf` (1058.7 MiB) | **~1.63 GiB** | **6 GB+** | Apache 2.0 | `openbmb/MiniCPM-V-4.7-1B-gguf` · `qwen35` (`rope.section_order=zyxt`) + `minicpmv4_7` (`v.tok_embd_sep`, 16x compression). Upstream currently ships F16 `mmproj` only (no `Q8_0`). |
| **MiniCPM-V 4.6 (Q4_K_M)** | `MiniCPM-V-4.6-Q4_K_M.gguf` (504.6 MiB) | `mmproj-MiniCPM-V-4.6-Q8_0.gguf` (694.2 MiB) | **~1.17 GiB** | **4 GB+** | Apache 2.0 | `ggml-org/MiniCPM-V-4.6-GGUF` · `qwen35` + `minicpmv4_6`; lighter MiniCPM-V alternative with `Q8_0` `mmproj`. |
| **InternVL3.5-1B (Q4_K_M)** | `InternVL3_5-1B.Q4_K_M.gguf` (461.8 MiB) | `InternVL3_5-1B.mmproj-Q8_0.gguf` (319.1 MiB) | **~0.76 GiB** | **4 GB+** | Apache 2.0 | `mradermacher/InternVL3_5-1B-GGUF` · `qwen3` + `internvl`; non-thinking, 896 px max image side. |
| **InternVL3.5-2B (Q4_K_M)** | `InternVL3_5-2B.Q4_K_M.gguf` (1223.0 MiB) | `InternVL3_5-2B.mmproj-Q8_0.gguf` (326.5 MiB) | **~1.51 GiB** | **6 GB+** | Apache 2.0 | `mradermacher/InternVL3_5-2B-GGUF` · `qwen3` + `internvl`; non-thinking, 896 px max image side. |
| **SmolVLM2-500M (Q8_0)** | `SmolVLM2-500M-Video-Instruct-Q8_0.gguf` (416.6 MiB) | `mmproj-SmolVLM2-500M-Video-Instruct-Q8_0.gguf` (103.7 MiB) | **~0.51 GiB** | **4 GB+** | Apache 2.0 | `ggml-org/SmolVLM2-500M-Video-Instruct-GGUF` · `llama` + `idefics3`; smallest total footprint; uses native `llama_chat_apply_template` SmolVLM formatting. |

Every preselected model is downloaded directly from Hugging Face with HTTP `Range` resume support, GGUF header validation, and SHA-256 checksum verification before activation.

### Adding Custom Local Models

In **AI recipe scanner** settings (`VlmModelSettingsScreen`), users select the active local model via a Material 3 combobox (`ExposedDropdownMenuBox`) and can add arbitrary `llama.cpp`/`libmtmd`-compatible GGUF + `mmproj` models via **Add model**:

- **Download URL mode**: Provide a display name plus HTTP(S) URLs for the LLM `.gguf` and `mmproj` `.gguf` files, with optional SHA-256 checksums, max image dimension (default `1024` px), and optional disable-thinking prefix.
- **Local files mode (Storage Access Framework)**: Pick existing LLM and `mmproj` `.gguf` files from device storage; the app copies them into app-private storage (`filesDir/vlm_models/<custom-id>/`) and checks for valid `GGUF` magic headers.
- Custom model definitions are persisted in DataStore (`custom_vlm_models_json`), appear directly in the model combobox, work with `LlamaVlmRecipeExtractor` and `LocalConfigurationDiagnostics`, and can be removed (deleting both definition and files) at any time.

> **Model License Note**: Weights are downloaded or imported optionally by the user at runtime and never bundled in the APK, so the app binary itself remains MIT-licensed.

## OpenAI-Compatible API (Optional)

In addition to local models, users can configure any OpenAI-compatible Responses API endpoint with vision support:

- **Endpoint base URL** (for example `https://api.openai.com/v1`, `https://openrouter.ai/api/v1`, or a local server such as `http://192.168.1.10:1234/v1`). Bare host URLs default to `/v1`, and pasted `/models`, `/responses`, or `/chat/completions` suffixes are normalized.
- **API key** (optional for local servers; sent as `Authorization: Bearer <key>`).
- **Model**: entered manually or loaded from `GET {baseUrl}/models` and selected from a list.

When the OpenAI-compatible API is active in the scanner settings, camera/gallery photos are cropped/rotated/resized and JPEG-encoded locally, then uploaded as a base64 `input_image` data URL to `POST {baseUrl}/responses` with the same extraction prompt (`instructions` + user `input`). The request has no output token limit and asks for a strict JSON Schema via `text.format` (`RecipeResponseSchema.kt`) so the model is constrained to the exact recipe fields. Endpoints that reject strict structured output are retried with JSON mode and then without `text.format`; responses are still validated by the existing resilient `ScannedRecipeParser`. Selecting an on-device model switches back to local inference. Photos are only sent to the configured endpoint when this option is explicitly selected.

## Architecture Overview

- **Domain (`recipescan/domain/`)**
  - `VlmModelSpec.kt` / `VlmModelCatalog`: Pinned Hugging Face URLs, byte sizes, SHA-256 digests, and Liquid AI recommended sampling parameters.
  - `OpenAiCompatibleConfig.kt` / `VlmModelSelection.kt`: URL normalization/validation and local vs. OpenAI-compatible model selection.
  - `RecipeJsonGrammar.kt`: Multilingual extraction prompt + `llama.cpp` GBNF grammar enforcing deterministic JSON schema output.
  - `ScannedRecipeParser.kt`: Resilient JSON extractor/normalizer (handles `<think>...</think>`, code fences, ISO-8601 & localized durations like `1 Std. 45 Min.`, serving ranges, and list prefix cleanup).
  - `ScannedRecipeMapper.kt`: Maps `ScannedRecipeDraft` to `RecipeDto` and `DurationComponents` for `RecipeCreateViewModel`.
- **Data (`recipescan/data/`)**
  - `OpenAiCompatibleVlmClient.kt`: OkHttp + Gson client for `GET /models` and vision `POST /responses` with cancelable async calls and OpenAI error extraction.
  - `OpenAiVlmRecipeExtractor.kt` / `RoutingVlmRecipeExtractor.kt`: Routes extraction to local llama.cpp or the configured remote endpoint.
  - `VlmModelRepository.kt`: Resumable OkHttp streaming downloads, SHA-256 verification, `StatFs` storage checks, `ActivityManager` RAM checks, model selection, deletion, and OpenAI-compatible preference storage.
  - `VlmImagePreprocessor.kt`: EXIF orientation fix, optional 90° rotation and normalized crop, aspect-preserving downscaling (max 1024 px longest side), and RGB24 packing for `mtmd_bitmap_init`.
  - `jni/LlamaMtmdBridge.kt` & `app/src/main/cpp/nc_cookbook_vlm_jni.cpp`: JNI wrapper over `llama.cpp` + `libmtmd` (`mtmd_init_from_file`, `mtmd_tokenize`, `mtmd_helper_eval_chunks`, `llama_sampler_init_grammar`, UTF-8 safe token streaming, and atomic cancellation).
  - `ScannedRecipeDraftStore.kt`: In-memory handoff store avoiding Android Binder size limits when navigating to `RecipeCreateScreen`.
- **Presentation (`recipescan/presentation/`)**
  - `ScanRecipeScreen.kt`: Entry point in `RecipeListScreen` TopAppBar; guides users through model download (if needed) → camera/gallery capture → optional Compose crop & rotate (`RecipeCropOverlay`) → cancellable background extraction → pre-filled `RecipeCreateScreen`.
  - `VlmModelSettingsScreen.kt`: Reachable from `SettingsScreen` ("AI recipe scanner") for managing downloaded models, device readiness, and the OpenAI-compatible endpoint URL, API key, and model picker.

## Configuration Tests in the Settings Screen

The AI recipe scanner settings screen (`VlmModelSettingsScreen`) provides built-in diagnostics for the currently active configuration:

- **OpenAI-compatible endpoint test** (`Test endpoint`):
  1. validates the base URL,
  2. calls `GET {baseUrl}/models` to confirm the server is reachable and returns an OpenAI-compatible model list,
  3. verifies the selected model ID exists in that list,
  4. sends a minimal text Responses API request to confirm the API key can use the model,
  5. sends a generated synthetic recipe image with the production prompts and checks that the model accepts `input_image` input and answers with the exact recipe JSON schema.
  Each check reports the concrete server/network error plus a specific remediation hint.
- **On-device model test** (`Test model`):
  1. checks that the native `llama.cpp`/`libmtmd` runtime is bundled,
  2. checks that the selected model and `mmproj` files are installed,
  3. loads the model and vision projector,
  4. reports whether inference executes on Vulkan GPU or CPU (offloads model layers and vision encoding to Vulkan when a compatible GPU/iGPU is present, with automatic CPU fallback),
  5. runs a short benchmark (512 px test image, 64 generated tokens) and extrapolates the full recipe scan time from load time, area-scaled image encoding time, and measured tokens/s.

## Building with Native `llama.cpp` (`libmtmd`) Support

By default, Gradle builds cleanly **without** requiring `llama.cpp` sources or the Android NDK (so existing CI and contributors are unaffected). When built without native sources, `BuildConfig.VLM_NATIVE_ENABLED` is `false` and the UI displays an informational banner.

To build an APK with the full native `libnc_cookbook_vlm.so` runtime bundled:

1. **Install Android NDK (r26+ / r27+) and CMake 3.22.1+** via Android Studio SDK Manager.
2. **Fetch pinned `llama.cpp` sources** (`v1.2.0` or newer, required for `lfm3vl` in `libmtmd`):
   ```bash
   ./scripts/fetch-llama-cpp.sh
   ```
   *(Alternatively, pass `-PllamaCppDir=/path/to/llama.cpp` to Gradle.)*
3. **Build the APK**:
   ```bash
   ./gradlew assembleFullDebug
   ```
   CMake compiles `ggml` (with `GGML_VULKAN=ON`), `llama`, and `mtmd` statically into `libnc_cookbook_vlm.so` for `arm64-v8a` and `x86_64` with `LLAMA_BUILD_MTMD=ON`, `LLAMA_BUILD_TOOLS=OFF`, `MTMD_VIDEO=OFF`, and `LLAMA_CURL=OFF`.

For **F-Droid builds**, `llama.cpp` can be declared as a `srclibs` entry pointing at the pinned upstream tag and passed via `-PllamaCppDir=$$llama.cpp$$`.

## Known Limitations & Open Points

1. **Device RAM & Performance**:
   - Running a 2B quantized VLM + `mmproj` on CPU requires roughly **2.6 GB of peak RAM** (devices with **6 GB+ total RAM** are recommended for `LFM3-VL-2B`; 4 GB devices may trigger Android's Low Memory Killer during heavy background load).
   - Vision encoding (`mtmd_helper_eval_chunks`) on CPU takes ~5–20 seconds depending on SoC and cropped image resolution; JSON generation typically runs at ~5–15 tokens/s on modern `arm64-v8a` phones (roughly 20–60 seconds total per recipe).
   - GPU offloading via `ggml-vulkan` (`n_gpu_layers = -1`, `offload_kqv = true`, `op_offload = true`, `mtmd_params.use_gpu = true`) is enabled automatically whenever a Vulkan 1.2 GPU/iGPU is available on Android, with automatic fallback to CPU for the vision projector or full inference if a device lacks Vulkan support or encounters a driver/memory failure.
2. **Cold Model Reload per Scan**:
   - Currently `nc_cookbook_vlm_jni.cpp` loads and frees the GGUF + `mmproj` contexts per scan to immediately release ~2.5 GB of RAM once extraction finishes. Keeping models cached in memory during multi-page batch scans would reduce latency if needed later.
3. **Real-Device & NDK Build Verification**:
   - Pure Kotlin parsing, GBNF grammar, crop math, and mapping unit tests have been compiled and executed locally.
   - Full Android Gradle + NDK (`arm64-v8a`) compilation, ktlint/Android Lint checks, and end-to-end on-device inference benchmarks with real cookbook photos still need to be run in an environment with Android SDK 36 + NDK installed and on physical Android hardware.
4. **Future UX Improvements**:
   - Multi-page recipe capture (e.g., ingredients on page 1, instructions on page 2).
   - Foreground `WorkManager` / Notification service for model downloads so large 1.2 GB downloads survive app backgrounding even more reliably.
   - Optional reuse of a second user photo (dish photo) as the recipe's cover image upload.
