cmake_minimum_required(VERSION 3.22.1)
project(awaaz_clean C)

# RNNoise (BSD-3): removes background noise from speech, 48 kHz mono, 10 ms frames.
file(GLOB RNNOISE_SRC ${CMAKE_CURRENT_SOURCE_DIR}/rnnoise/src/*.c)
add_library(rnnoise_jni SHARED rnnoise_jni.c ${RNNOISE_SRC})
target_include_directories(rnnoise_jni PRIVATE rnnoise/include rnnoise/src)
target_compile_options(rnnoise_jni PRIVATE -O3 -w)
target_link_libraries(rnnoise_jni m)
# Android 15+ devices may use 16 KB pages.
target_link_options(rnnoise_jni PRIVATE "-Wl,-z,max-page-size=16384")

# TinyASR (Apache-2.0): speech to text and spoken language detection. Built by tools/build_tinyasr.sh and kept here, so
# building the app needs no Rust.
add_library(tinyasr SHARED IMPORTED)
set_target_properties(tinyasr PROPERTIES IMPORTED_LOCATION ${CMAKE_CURRENT_SOURCE_DIR}/tinyasr/${ANDROID_ABI}/libtinyasr.so)
add_library(tinyasr_jni SHARED tinyasr_jni.c)
target_include_directories(tinyasr_jni PRIVATE tinyasr/include)
target_compile_options(tinyasr_jni PRIVATE -O2 -Wall)
target_link_libraries(tinyasr_jni tinyasr)
target_link_options(tinyasr_jni PRIVATE "-Wl,-z,max-page-size=16384")
