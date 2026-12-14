cmake_minimum_required(VERSION 3.22)
project(noveltranslate LANGUAGES C CXX)

add_library(noveltranslate SHARED translate.cpp)
target_compile_features(noveltranslate PRIVATE cxx_std_17)
target_compile_options(noveltranslate PRIVATE -O3 -ffast-math)
target_link_libraries(noveltranslate PRIVATE android)

if(NCNN_SOURCE_DIR)
    add_subdirectory(../../chineseOcr/cpp chineseocr)
endif()
