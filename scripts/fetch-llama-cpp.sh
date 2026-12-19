#!/usr/bin/env bash
set -euo pipefail

# Fetches upstream ggml-org/llama.cpp at a pinned release supporting LFM3-VL-2B & LFM2.5-VL-1.6B
# via libmtmd for building the optional on-device VLM native library (libnc_cookbook_vlm.so).

LLAMA_CPP_TAG="${LLAMA_CPP_TAG:-v1.2.0}"
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TARGET_DIR="${ROOT_DIR}/third_party/llama.cpp"

if [ -d "${TARGET_DIR}/.git" ]; then
    echo "Updating existing llama.cpp checkout in ${TARGET_DIR} to ${LLAMA_CPP_TAG}..."
    git -C "${TARGET_DIR}" fetch --depth 1 origin tag "${LLAMA_CPP_TAG}"
    git -C "${TARGET_DIR}" checkout --force "${LLAMA_CPP_TAG}"
else
    mkdir -p "$(dirname "${TARGET_DIR}")"
    echo "Cloning ggml-org/llama.cpp (${LLAMA_CPP_TAG}) into ${TARGET_DIR}..."
    git clone --depth 1 --branch "${LLAMA_CPP_TAG}" https://github.com/ggml-org/llama.cpp.git "${TARGET_DIR}"
fi

echo "Done. Build the app with Android NDK to bundle libnc_cookbook_vlm.so:"
echo "  ./gradlew assembleFullDebug"
