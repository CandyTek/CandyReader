cmake_minimum_required(VERSION 3.22)
project(chinese_glyph_ocr LANGUAGES C CXX)

# Build a CPU-only runtime for the fixed recognizer. Scalar and baseline SIMD kernels
# run on all four Android ABIs without packaging optional high-end instruction sets.
foreach(feature BUILD_TOOLS BUILD_EXAMPLES BUILD_BENCHMARK BUILD_TESTS INSTALL_SDK
                VULKAN OPENMP RUNTIME_CPU AVX AVX2 AVX512 FMA F16C XOP INT8 BF16 C_API
                VFPV4 ARM82 ARM82DOT ARM82FP16FML ARM84BF16 ARM84I8MM
                ARM86SVE ARM86SVE2 ARM86SVEBF16 ARM86SVEI8MM ARM86SVEF32MM
                PIXEL PIXEL_DRAWING PIXEL_ROTATE PIXEL_AFFINE BATCH)
    set(NCNN_${feature} OFF CACHE BOOL "" FORCE)
endforeach()

# Include the graph's layers and the helpers used internally by the CPU kernels.
set(layers binaryop concat convolution convolutiondepthwise gemm hardsigmoid hardswish
    innerproduct input layernorm multiheadattention permute pooling reshape softmax split
    squeeze swish packing padding flatten crop relu clip sigmoid mish cast matmul)
file(STRINGS "${NCNN_SOURCE_DIR}/src/CMakeLists.txt" definitions REGEX "^ncnn_add_layer\\(")
foreach(line IN LISTS definitions)
    string(REGEX MATCH "^ncnn_add_layer\\(([A-Za-z0-9_]+)" matched "${line}")
    string(TOLOWER "${CMAKE_MATCH_1}" layer)
    if(NOT layer IN_LIST layers)
        set(WITH_LAYER_${layer} OFF CACHE BOOL "" FORCE)
    endif()
endforeach()
add_subdirectory("${NCNN_SOURCE_DIR}" ncnn EXCLUDE_FROM_ALL)
# The debug browser is used for reading too. Keep symbols and optimize the inference kernels.
target_compile_options(ncnn PRIVATE $<$<CONFIG:Debug>:-O2>)
add_library(chineseocr SHARED glyph_recognizer.cpp)
target_link_libraries(chineseocr PRIVATE ncnn android)
