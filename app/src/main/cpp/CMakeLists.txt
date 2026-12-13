cmake_minimum_required(VERSION 3.22.1)
project("heaven_editor_studio_native" LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

get_filename_component(HEAVEN_ROOT_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../.." ABSOLUTE)

# Shared cross-platform C++23 core library
add_subdirectory(
    "${HEAVEN_ROOT_DIR}"
    "${CMAKE_CURRENT_BINARY_DIR}/heaven_core_build"
)

find_library(log-lib log)
find_library(android-lib android)
find_library(egl-lib EGL)
find_library(glesv3-lib GLESv3)

# Lightweight JNI bridge shared library for HEAVEN EDITOR STUDIO C++23 Core (libheaven_core.so)
add_library(
    heaven_core_jni
    SHARED
    "${HEAVEN_ROOT_DIR}/platform/android/bridge/core_jni_bridge.cpp"
)
set_target_properties(heaven_core_jni PROPERTIES OUTPUT_NAME "heaven_core")
target_compile_features(heaven_core_jni PRIVATE cxx_std_23)
target_link_libraries(
    heaven_core_jni
    heaven_core
    ${log-lib}
)

# Existing OpenGL ES 3.0 viewport renderer (lazy-loaded only when needed, upgraded to C++23)
add_library(
    heaven_renderer
    SHARED
    gl_context.cpp
    shader_program.cpp
    mesh_gpu_cache.cpp
    studio_renderer.cpp
    native_bridge.cpp
)
target_compile_features(heaven_renderer PRIVATE cxx_std_23)
target_link_libraries(
    heaven_renderer
    ${log-lib}
    ${android-lib}
    ${egl-lib}
    ${glesv3-lib}
)
