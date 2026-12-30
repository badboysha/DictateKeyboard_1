cmake_minimum_required(VERSION 3.22.1)
project(tinyasr_jni)

# Telegram TinyASR, built from source by tools/build-tinyasr.sh into
# app/src/main/jniLibs/<abi>/libtinyasr.a (not committed, like the sherpa libs).
add_library(tinyasr STATIC IMPORTED)
set_target_properties(tinyasr PROPERTIES
    IMPORTED_LOCATION "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libtinyasr.a")

add_library(tinyasr_jni SHARED tinyasr_jni.cpp)
target_compile_features(tinyasr_jni PRIVATE cxx_std_17)
target_link_libraries(tinyasr_jni tinyasr log dl m)
