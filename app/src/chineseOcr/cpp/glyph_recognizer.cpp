#include <android/asset_manager_jni.h>
#include <jni.h>
#include <cmath>
#include "net.h"

namespace {
constexpr int width = 64, height = 48;
ncnn::Net network;
bool ready = false;
}

// Called only by synchronized Java inference. One model lives for the app process.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_rc_novelreader_data_GlyphOcr_initialize(JNIEnv* env, jclass, jobject assets) {
    if (ready) return JNI_TRUE;
    auto* manager = AAssetManager_fromJava(env, assets);
    network.opt.num_threads = 1;
    network.opt.use_fp16_packed = false;
    network.opt.use_fp16_storage = false;
    network.opt.use_fp16_arithmetic = false;
    if (!manager || network.load_param(manager, "chinese-ocr/recognizer.param") != 0 ||
        network.load_model(manager, "chinese-ocr/recognizer.bin") != 0) {
        network.clear();
        return JNI_FALSE;
    }
    ready = true;
    return JNI_TRUE;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_rc_novelreader_data_GlyphOcr_recognize(JNIEnv* env, jclass, jintArray pixels, jint alphabetSize) {
    if (!ready || env->GetArrayLength(pixels) != width * height) return 0;
    jint rgb[width * height];
    env->GetIntArrayRegion(pixels, 0, width * height, rgb);
    if (env->ExceptionCheck()) return 0;
    ncnn::Mat input(width, height, 3);
    if (input.empty()) return 0;
    for (int c = 0; c < 3; ++c) {
        float* plane = input.channel(c);
        for (int i = 0; i < width * height; ++i)
            plane[i] = ((rgb[i] >> (8 * c)) & 255) / 127.5f - 1.f;
    }
    auto extractor = network.create_extractor();
    ncnn::Mat logits;
    if (extractor.input("in0", input) != 0 || extractor.extract("out0", logits) != 0 ||
        logits.dims != 2 || logits.w != alphabetSize + 2) return 0;

    // CTC blank is zero. Repeated time steps are one character. Reject multiple
    // characters and the model's trailing space class for this single-glyph input.
    int character = 0, previous = 0;
    float confidence = 0.f;
    for (int t = 0; t < logits.h; ++t) {
        const float* row = logits.row(t);
        int best = 0;
        for (int j = 1; j < logits.w; ++j) if (row[j] > row[best]) best = j;
        if (best != 0) {
            if (best != previous && (character != 0 || best > alphabetSize)) return 0;
            character = best;
            if (row[best] > confidence) confidence = row[best];
        }
        previous = best;
    }
    return character == 0 ? 0 : character * 101 + static_cast<int>(std::lround(confidence * 100));
}
