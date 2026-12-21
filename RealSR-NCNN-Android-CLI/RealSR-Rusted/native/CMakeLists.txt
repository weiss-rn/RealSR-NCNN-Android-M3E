cmake_minimum_required(VERSION 3.16)

project(ncnn_bridge LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(CMAKE_POSITION_INDEPENDENT_CODE ON)

find_package(ncnn REQUIRED)

add_library(ncnn_bridge SHARED
    ncnn_bridge.cpp
)

target_link_libraries(ncnn_bridge PRIVATE
    ncnn
)

if(MSVC)
    target_compile_options(ncnn_bridge PRIVATE /O2)
else()
    target_compile_options(ncnn_bridge PRIVATE -O3)
endif()
