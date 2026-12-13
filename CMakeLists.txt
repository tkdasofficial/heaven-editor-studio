cmake_minimum_required(VERSION 3.22.1)
project("heaven_editor_studio_core" LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

option(HEAVEN_BUILD_TESTS "Build standalone pure-C++23 core unit tests" OFF)

add_library(
    heaven_core
    STATIC
    core/common/StringUtils.cpp
    core/config/AppIdentity.cpp
    core/engine/EngineRegistry.cpp
    core/project/ProjectValidator.cpp
    core/project/ProjectManager.cpp
    core/project/ProjectImporter.cpp
)

target_compile_features(heaven_core PUBLIC cxx_std_23)
target_include_directories(
    heaven_core
    PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/core
    ${CMAKE_CURRENT_SOURCE_DIR}/modules
)

if(HEAVEN_BUILD_TESTS)
    enable_testing()
    add_executable(heaven_core_tests core/tests/core_unit_tests.cpp)
    target_link_libraries(heaven_core_tests PRIVATE heaven_core)
    target_compile_features(heaven_core_tests PRIVATE cxx_std_23)
    add_test(NAME heaven_core_tests COMMAND heaven_core_tests)
endif()
