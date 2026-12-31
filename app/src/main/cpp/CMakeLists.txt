cmake_minimum_required(VERSION 3.22.1)
project(retrobridge LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(retrobridge SHARED
    libretro_bridge.cpp
    vulkan_backend.cpp
)

set(COMMON_FLAGS
    -O3
    -DNDEBUG
    -fno-exceptions
    -fno-rtti
    -ffunction-sections
    -fdata-sections
    -fvisibility=hidden
)

if(ANDROID_ABI STREQUAL "arm64-v8a")
    list(APPEND COMMON_FLAGS -march=armv8-a+simd)
endif()

target_compile_options(retrobridge PRIVATE ${COMMON_FLAGS})

target_link_options(retrobridge PRIVATE
    -Wl,--gc-sections
    -Wl,--as-needed
    -Wl,-z,max-page-size=16384
)

# Compile Vulkan color-correction GLSL shaders to binary SPIR-V with NDK glslc when available
find_program(GLSLC_EXECUTABLE
    NAMES glslc
    HINTS
        "${ANDROID_NDK}/shader-tools/linux-x86_64"
        "${ANDROID_NDK}/shader-tools/darwin-x86_64"
        "${ANDROID_NDK}/shader-tools/windows-x86_64"
        "${CMAKE_ANDROID_NDK}/shader-tools/linux-x86_64"
        "${CMAKE_ANDROID_NDK}/shader-tools/darwin-x86_64"
        "${CMAKE_ANDROID_NDK}/shader-tools/windows-x86_64"
        "$ENV{ANDROID_NDK}/shader-tools/linux-x86_64"
        "$ENV{ANDROID_HOME}/ndk/$ENV{ANDROID_NDK_VERSION}/shader-tools/linux-x86_64"
)

if(GLSLC_EXECUTABLE)
    message(STATUS "Found NDK glslc: ${GLSLC_EXECUTABLE}")
    set(SHADER_OUT_DIR "${CMAKE_CURRENT_BINARY_DIR}/generated_shaders")
    file(MAKE_DIRECTORY "${SHADER_OUT_DIR}")

    add_custom_command(
        OUTPUT "${SHADER_OUT_DIR}/present_color_vert_spv.h"
        COMMAND "${CMAKE_COMMAND}" -E make_directory "${SHADER_OUT_DIR}"
        COMMAND "${GLSLC_EXECUTABLE}" -O
                "${CMAKE_CURRENT_SOURCE_DIR}/shaders/present_color.vert"
                -o "${SHADER_OUT_DIR}/present_color.vert.spv"
        COMMAND "${CMAKE_COMMAND}"
                "-DINPUT=${SHADER_OUT_DIR}/present_color.vert.spv"
                "-DOUTPUT=${SHADER_OUT_DIR}/present_color_vert_spv.h"
                "-DARRAY_NAME=kPresentColorVertSpv"
                -P "${CMAKE_CURRENT_SOURCE_DIR}/shaders/wrap_spv.cmake"
        DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/shaders/present_color.vert"
                "${CMAKE_CURRENT_SOURCE_DIR}/shaders/wrap_spv.cmake"
        COMMENT "Compiling Vulkan vertex shader to binary SPIR-V header"
    )

    add_custom_command(
        OUTPUT "${SHADER_OUT_DIR}/present_color_frag_spv.h"
        COMMAND "${CMAKE_COMMAND}" -E make_directory "${SHADER_OUT_DIR}"
        COMMAND "${GLSLC_EXECUTABLE}" -O
                "${CMAKE_CURRENT_SOURCE_DIR}/shaders/present_color.frag"
                -o "${SHADER_OUT_DIR}/present_color.frag.spv"
        COMMAND "${CMAKE_COMMAND}"
                "-DINPUT=${SHADER_OUT_DIR}/present_color.frag.spv"
                "-DOUTPUT=${SHADER_OUT_DIR}/present_color_frag_spv.h"
                "-DARRAY_NAME=kPresentColorFragSpv"
                -P "${CMAKE_CURRENT_SOURCE_DIR}/shaders/wrap_spv.cmake"
        DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/shaders/present_color.frag"
                "${CMAKE_CURRENT_SOURCE_DIR}/shaders/wrap_spv.cmake"
        COMMENT "Compiling Vulkan fragment shader to binary SPIR-V header"
    )

    target_sources(retrobridge PRIVATE
        "${SHADER_OUT_DIR}/present_color_vert_spv.h"
        "${SHADER_OUT_DIR}/present_color_frag_spv.h"
    )
    target_include_directories(retrobridge PRIVATE "${SHADER_OUT_DIR}")
    target_compile_definitions(retrobridge PRIVATE HAVE_VK_COLOR_SHADERS=1)
else()
    message(STATUS "NDK glslc not found; Vulkan backend will use zero-copy vkCmdBlitImage fallback")
endif()

target_link_libraries(retrobridge
    android
    log
    EGL
    GLESv3
    dl
)
