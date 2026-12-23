cmake_minimum_required(VERSION 3.22.1)
project(retrobridge LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(retrobridge SHARED
    libretro_bridge.cpp
)

target_compile_options(retrobridge PRIVATE
    -O3
    -DNDEBUG
    -fno-exceptions
    -fno-rtti
    -ffunction-sections
    -fdata-sections
    -fvisibility=hidden
)

target_link_options(retrobridge PRIVATE
    -Wl,--gc-sections
    -Wl,--as-needed
    -Wl,-z,max-page-size=16384
)

target_link_libraries(retrobridge
    android
    log
    EGL
    GLESv3
    dl
)
