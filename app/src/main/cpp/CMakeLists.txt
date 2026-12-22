cmake_minimum_required(VERSION 3.22.1)
project(nc_cookbook_vlm LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT DEFINED LLAMA_CPP_DIR)
    set(LLAMA_CPP_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/llama.cpp")
endif()

if(NOT DEFINED VULKAN_HEADERS_DIR)
    get_filename_component(_default_third_party_dir "${LLAMA_CPP_DIR}" DIRECTORY)
    set(VULKAN_HEADERS_DIR "${_default_third_party_dir}/vulkan-headers")
endif()

if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(FATAL_ERROR
        "llama.cpp source tree not found at '${LLAMA_CPP_DIR}'. "
        "Run scripts/fetch-llama-cpp.sh or pass -PllamaCppDir=/path/to/llama.cpp.")
endif()

if(NOT EXISTS "${VULKAN_HEADERS_DIR}/include/vulkan/vulkan.hpp")
    message(FATAL_ERROR
        "Vulkan headers not found at '${VULKAN_HEADERS_DIR}'. "
        "Run scripts/fetch-llama-cpp.sh or pass -PvulkanHeadersDir=/path/to/Vulkan-Headers.")
endif()

# Configure a minimal, FOSS-only llama.cpp + libmtmd + Vulkan build suitable for Android NDK
# Use shared libraries + dynamic backend loading (GGML_BACKEND_DL) with GGML_CPU_ALL_VARIANTS
# so Android builds ship ARMv8.0 fallback alongside ARMv8.2+ (dotprod/fp16/i8mm/SVE/SME)
# CPU backends selected automatically at runtime via feature detection.
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(MTMD_VIDEO OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_VULKAN ON CACHE BOOL "" FORCE)

# The Android NDK sysroot ships vulkan.h but not the C++ vulkan.hpp wrapper required by ggml-vulkan.
# Point CMake at the pinned Khronos Vulkan-Headers checkout instead.
set(Vulkan_INCLUDE_DIR "${VULKAN_HEADERS_DIR}/include" CACHE PATH "" FORCE)

if(ANDROID)
    # ggml-vulkan uses Vulkan 1.1 core entry points such as
    # vkGetPhysicalDeviceFeatures2. The NDK's libvulkan.so stub only exports
    # those symbols from API 29 onwards, regardless of the app's minSdk.
    if(CMAKE_ANDROID_API AND CMAKE_ANDROID_API GREATER_EQUAL 29)
        set(_vulkan_api_level "${CMAKE_ANDROID_API}")
    else()
        set(_vulkan_api_level "29")
    endif()

    if(ANDROID_ABI STREQUAL "arm64-v8a")
        set(_vulkan_abi_dir "aarch64-linux-android")
    elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
        set(_vulkan_abi_dir "arm-linux-androideabi")
    elseif(ANDROID_ABI STREQUAL "x86_64")
        set(_vulkan_abi_dir "x86_64-linux-android")
    elseif(ANDROID_ABI STREQUAL "x86")
        set(_vulkan_abi_dir "i686-linux-android")
    else()
        message(FATAL_ERROR "Unsupported Android ABI for Vulkan build: '${ANDROID_ABI}'")
    endif()

    set(_vulkan_library "${CMAKE_SYSROOT}/usr/lib/${_vulkan_abi_dir}/${_vulkan_api_level}/libvulkan.so")
    if(NOT EXISTS "${_vulkan_library}")
        file(GLOB _vulkan_library_candidates "${CMAKE_SYSROOT}/usr/lib/${_vulkan_abi_dir}/*/libvulkan.so")
        list(SORT _vulkan_library_candidates)
        list(LENGTH _vulkan_library_candidates _vulkan_library_count)
        if(_vulkan_library_count EQUAL 0)
            message(FATAL_ERROR
                "Android NDK libvulkan.so not found under '${CMAKE_SYSROOT}/usr/lib/${_vulkan_abi_dir}'.")
        endif()
        math(EXPR _vulkan_last_index "${_vulkan_library_count} - 1")
        list(GET _vulkan_library_candidates ${_vulkan_last_index} _vulkan_library)
    endif()
    set(Vulkan_LIBRARY "${_vulkan_library}" CACHE FILEPATH "" FORCE)
endif()

if(DEFINED ANDROID_ABI)
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        set(GGML_SYSTEM_ARCH "ARM" CACHE STRING "" FORCE)
        set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
        set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
    elseif(ANDROID_ABI STREQUAL "x86_64")
        set(GGML_SYSTEM_ARCH "x86" CACHE STRING "" FORCE)
        set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
        set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
    else()
        set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
        set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)
    endif()
endif()

# Preserve Android Gradle Plugin's library output directory before llama.cpp overrides
# CMAKE_LIBRARY_OUTPUT_DIRECTORY / CMAKE_RUNTIME_OUTPUT_DIRECTORY to ${CMAKE_BINARY_DIR}/bin.
set(_nc_android_lib_output_dir "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}")

add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama.cpp")

if(_nc_android_lib_output_dir)
    foreach(_nc_shared_target IN ITEMS ggml-base ggml llama mtmd)
        if(TARGET "${_nc_shared_target}")
            set_target_properties("${_nc_shared_target}" PROPERTIES
                LIBRARY_OUTPUT_DIRECTORY "${_nc_android_lib_output_dir}"
            )
        endif()
    endforeach()
    foreach(_nc_backend_target IN LISTS GGML_AVAILABLE_BACKENDS)
        if(TARGET "${_nc_backend_target}")
            set_target_properties("${_nc_backend_target}" PROPERTIES
                LIBRARY_OUTPUT_DIRECTORY "${_nc_android_lib_output_dir}"
            )
        endif()
    endforeach()
endif()

add_library(
    nc_cookbook_vlm
    SHARED
    nc_cookbook_vlm_jni.cpp
)

if(GGML_AVAILABLE_BACKENDS)
    add_dependencies(nc_cookbook_vlm ${GGML_AVAILABLE_BACKENDS})
endif()

target_include_directories(
    nc_cookbook_vlm
    PRIVATE
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/ggml/include"
    "${LLAMA_CPP_DIR}/tools/mtmd"
)

target_link_libraries(
    nc_cookbook_vlm
    PRIVATE
    mtmd
    llama
    ggml
    log
    android
)
