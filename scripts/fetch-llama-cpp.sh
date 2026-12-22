#!/usr/bin/env bash
set -euo pipefail

# Fetches upstream ggml-org/llama.cpp at a pinned release supporting LFM3-VL-2B & LFM2.5-VL-1.6B
# via libmtmd, plus the Khronos Vulkan-Headers needed by ggml-vulkan on Android (the NDK
# sysroot ships vulkan.h but not vulkan.hpp).

LLAMA_CPP_TAG="${LLAMA_CPP_TAG:-v1.2.0}"
VULKAN_HEADERS_TAG="${VULKAN_HEADERS_TAG:-vulkan-sdk-1.4.370.0}"
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TARGET_DIR="${ROOT_DIR}/third_party/llama.cpp"
VULKAN_HEADERS_DIR="${ROOT_DIR}/third_party/vulkan-headers"

if [ -d "${TARGET_DIR}/.git" ]; then
    echo "Updating existing llama.cpp checkout in ${TARGET_DIR} to ${LLAMA_CPP_TAG}..."
    git -C "${TARGET_DIR}" fetch --depth 1 origin tag "${LLAMA_CPP_TAG}"
    git -C "${TARGET_DIR}" checkout --force "${LLAMA_CPP_TAG}"
else
    mkdir -p "$(dirname "${TARGET_DIR}")"
    echo "Cloning ggml-org/llama.cpp (${LLAMA_CPP_TAG}) into ${TARGET_DIR}..."
    git clone --depth 1 --branch "${LLAMA_CPP_TAG}" https://github.com/ggml-org/llama.cpp.git "${TARGET_DIR}"
fi

if [ -d "${VULKAN_HEADERS_DIR}/.git" ]; then
    echo "Updating existing Vulkan-Headers checkout in ${VULKAN_HEADERS_DIR} to ${VULKAN_HEADERS_TAG}..."
    git -C "${VULKAN_HEADERS_DIR}" fetch --depth 1 origin tag "${VULKAN_HEADERS_TAG}"
    git -C "${VULKAN_HEADERS_DIR}" checkout --force "${VULKAN_HEADERS_TAG}"
else
    mkdir -p "$(dirname "${VULKAN_HEADERS_DIR}")"
    echo "Cloning Khronos Vulkan-Headers (${VULKAN_HEADERS_TAG}) into ${VULKAN_HEADERS_DIR}..."
    git clone --depth 1 --branch "${VULKAN_HEADERS_TAG}" https://github.com/KhronosGroup/Vulkan-Headers.git "${VULKAN_HEADERS_DIR}"
fi

echo "Done. Build the app with Android NDK to bundle libnc_cookbook_vlm.so (Vulkan + CPU fallback):"
echo "  ./gradlew assembleFullDebug"
