cmake_minimum_required(VERSION 3.18)
set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")
project(jgltf_draco LANGUAGES CXX)

find_package(JNI REQUIRED)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS OFF)
set(DRACO_TESTS OFF CACHE BOOL "" FORCE)
set(DRACO_GLTF_BITSTREAM ON CACHE BOOL "" FORCE)

include(FetchContent)
FetchContent_Declare(draco
    GIT_REPOSITORY https://github.com/google/draco.git
    GIT_TAG 554628821c3448319d7d4ae48db170b8c63e1aaf
    GIT_SUBMODULES "")
FetchContent_MakeAvailable(draco)
configure_file("${draco_SOURCE_DIR}/LICENSE" "${CMAKE_BINARY_DIR}/LICENSE-draco" COPYONLY)
add_library(jgltf_draco SHARED jgltf_draco.cpp)
target_compile_features(jgltf_draco PRIVATE cxx_std_17)
target_include_directories(jgltf_draco PRIVATE
    ${JNI_INCLUDE_DIRS}
    "${draco_SOURCE_DIR}/src"
    "${CMAKE_CURRENT_BINARY_DIR}")
target_link_libraries(jgltf_draco PRIVATE draco::draco)
set_target_properties(jgltf_draco PROPERTIES
    LIBRARY_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/lib"
    RUNTIME_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/lib"
    LIBRARY_OUTPUT_DIRECTORY_RELEASE "${CMAKE_BINARY_DIR}/lib"
    RUNTIME_OUTPUT_DIRECTORY_RELEASE "${CMAKE_BINARY_DIR}/lib")
