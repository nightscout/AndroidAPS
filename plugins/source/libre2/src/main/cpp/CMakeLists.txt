cmake_minimum_required(VERSION 3.22.1)
project(aapslibre2 LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)

add_library(aapslibre2 SHARED
        libre2_jni.cpp
        libre2_imp/gen2/legacy.cpp
        libre2_imp/gen2/protocol.c)

target_include_directories(aapslibre2 PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
# No fused multiply-add and no fast math: the glucose maths must give the same result on every CPU type, the same as
# the reference decoding. With contraction on, arm64 and x86_64 builds can round a value differently.
target_compile_options(aapslibre2 PRIVATE -O2 -fvisibility=hidden -ffp-contract=off -fno-fast-math)
# 16 KB page size, required for new apps on Android 15+.
target_link_options(aapslibre2 PRIVATE "-Wl,-z,max-page-size=16384")
