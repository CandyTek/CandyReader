#include "model.h"
#include <android/asset_manager_jni.h>
#include <cmath>
#ifdef __aarch64__
#include <arm_neon.h>
#include <asm/hwcap.h>
#include <sys/auxv.h>
#endif

namespace enzh {
using Rows = vector<float>;

// Weights are contiguous per output channel. All widths in this graph are
// multiples of 64. Keep the scalar path available for older CPUs and emulators.
static int dot(const int8_t *x, const int8_t *w, int n) {
    int sum = 0;
    for (int i = 0; i < n; ++i) sum += int(x[i]) * int(w[i]);
    return sum;
}

#ifdef __aarch64__
__attribute__((target("dotprod")))
static int dotArm(const int8_t *x, const int8_t *w, int n) {
    int32x4_t a = vdupq_n_s32(0), b = a, c = a, d = a;
    for (int i = 0; i < n; i += 64) {
        a = vdotq_s32(a, vld1q_s8(x + i), vld1q_s8(w + i));
        b = vdotq_s32(b, vld1q_s8(x + i + 16), vld1q_s8(w + i + 16));
        c = vdotq_s32(c, vld1q_s8(x + i + 32), vld1q_s8(w + i + 32));
        d = vdotq_s32(d, vld1q_s8(x + i + 48), vld1q_s8(w + i + 48));
    }
    return vaddvq_s32(vaddq_s32(vaddq_s32(a, b), vaddq_s32(c, d)));
}
static const auto product = (getauxval(AT_HWCAP) & HWCAP_ASIMDDP) ? dotArm : dot;
#else
static constexpr auto product = dot;
#endif

static Rows linear(const Rows &x, Matrix m, const float *bias = nullptr) {
    int count = x.size() / m.input;
    Rows y(count * m.output);
    vector<int8_t> quant(x.size());
    for (size_t i = 0; i < x.size(); ++i)
        quant[i] = int8_t(std::clamp(std::nearbyint(x[i] * m.multiplier), -127.f, 127.f));
    float factor = m.scale / m.multiplier;
    for (int j = 0; j < m.output; ++j) {
        const int8_t *w = m.weights + j * m.input;
        for (int i = 0; i < count; ++i)
            y[i * m.output + j] = product(quant.data() + i * m.input, w, m.input)
                                  * factor + (bias ? bias[j] : 0);
    }
    return y;
}

static void embed(float *row, Matrix m, int token, int position) {
    constexpr int half = Width / 2;
    for (int i = 0; i < half; ++i) {
        float angle = position * std::pow(10000.f, float(-i) / (half - 1));
        row[i] = std::sin(angle);
        row[i + half] = std::cos(angle);
    }
    if (token < 0) return; // zero embedding at the first decoder step
    float scale = std::sqrt(float(Width)) * m.scale;
    for (int i = 0; i < Width; ++i) row[i] += m.weights[token * Width + i] * scale;
}

// Each of the six encoder and four decoder blocks uses post-normalized residuals.
class Layer {
    const Weights &w;
    const string prefix;

    void residual(Rows &x, const Rows &add, const string &name) const {
        auto scale = w.bias(name + "_ln_scale"), bias = w.bias(name + "_ln_bias");
        for (size_t i = 0; i < x.size(); i += Width) {
            float sum = 0, squares = 0;
            for (int j = 0; j < Width; ++j) {
                float value = x[i+j] += add[i+j];
                sum += value;
                squares += value * value;
            }
            float mean = sum / Width;
            float inv = 1.f / std::sqrt(squares / Width - mean * mean + 1e-6f);
            for (int j = 0; j < Width; ++j)
                x[i+j] = (x[i+j] - mean) * inv * scale[j] + bias[j];
        }
    }

    Rows keys, values;
    string attention;
public:
    Layer(const Weights &weights, const string &name, const Rows &source, bool decoder)
        : w(weights), prefix(name), attention(name + (decoder ? "context_" : "self_")) {
        keys = linear(source, w.matrix(attention + "Wk"), w.bias(attention + "bk"));
        values = linear(source, w.matrix(attention + "Wv"), w.bias(attention + "bv"));
    }

    void run(Rows &x) const {
        constexpr int head = Width / 8;
        int length = keys.size() / Width;
        Rows q = linear(x, w.matrix(attention + "Wq"), w.bias(attention + "bq"));
        Rows context(x.size()), scores(length);
        for (size_t at = 0; at < x.size(); at += head) {
            auto k = keys.data() + at % Width, v = values.data() + at % Width;
            for (int i = 0; i < length; ++i) {
                float sum = 0;
                for (int j = 0; j < head; ++j) sum += q[at+j] * k[i*Width+j];
                scores[i] = sum / std::sqrt(float(head));
            }
            float peak = *std::max_element(scores.begin(), scores.end()), total = 0;
            for (float &s : scores) {
                s = std::exp(s - peak);
                total += s;
            }
            for (int i = 0; i < length; ++i) {
                float weight = scores[i] / total;
                for (int j = 0; j < head; ++j) context[at+j] += weight * v[i*Width+j];
            }
        }
        residual(x, linear(context, w.matrix(attention + "Wo"), w.bias(attention + "bo")), attention + "Wo");
        string f = prefix + "ffn_";
        Rows hidden = linear(x, w.matrix(f + "W1"), w.bias(f + "b1", 4 * Width));
        for (float &h : hidden) h = std::max(0.f, h);
        residual(x, linear(hidden, w.matrix(f + "W2"), w.bias(f + "b2")), f + "ffn");
    }

    // SSRU keeps the unrectified cell between steps. Only the residual uses ReLU.
    void decode(Rows &x, Rows &cell) const {
        string r = prefix + "rnn_";
        Rows gate = linear(x, w.matrix(r + "Wf"), w.bias(r + "bf"));
        Rows update = linear(x, w.matrix(r + "W"));
        for (size_t j = 0; j < x.size(); ++j) {
            float keep = 1.f / (1.f + std::exp(-gate[j]));
            cell[j] = keep * cell[j] + (1 - keep) * update[j];
            update[j] = std::max(0.f, cell[j]);
        }
        residual(x, update, r + "ffn");
        run(x);
    }
};

class Translator {
    const Weights w;
    const Vocabulary vocab;

    struct Hypothesis {
        string text;
        float score;
        int token;
    };

    struct Choice {
        float score = -1e30f;
        int parent = 0, token = 0;
    };

    // Compare continuations across the two paths by log probability. The two
    // best tokens per row suffice, so there is no sort over the 32k vocabulary.
    static void candidates(const float *row, float prior, int parent, Choice (&best)[2]) {
        int first = 0, second = 7;
        if (row[second] > row[first]) std::swap(first, second);
        for (int i = 8; i < Words; ++i) {
            if (row[i] <= row[second]) continue;
            second = i;
            if (row[second] > row[first]) std::swap(first, second);
        }
        float total = 0;
        for (int i = 0; i < Words; ++i) total += std::exp(row[i] - row[first]);
        float score = prior - std::log(total);
        for (int token : {first, second}) {
            Choice c{score + (row[token] - row[first]), parent, token};
            if (c.score > best[0].score) std::swap(c, best[0]);
            if (c.score > best[1].score) best[1] = c;
        }
    }

public:
    explicit Translator(AAssetManager *assets) : w(assets), vocab(assets) {}

    string translate(string_view text) const {
        auto ids = vocab.encode(text);
        // Signal a split to the paragraph processor instead of truncating a sentence.
        if (ids.size() > 96) return "";
        Matrix source = w.matrix("encoder_Wemb", true);
        Rows encoded(ids.size() * Width);
        for (size_t i = 0; i < ids.size(); ++i)
            embed(encoded.data() + i * Width, source, ids[i], i);
        for (int i = 1; i <= 6; ++i)
            Layer(w, "encoder_l" + std::to_string(i) + "_", encoded, false).run(encoded);

        vector<Layer> decoder;
        vector<Rows> state(4, Rows(Width));
        for (int i = 1; i <= 4; ++i)
            decoder.emplace_back(w, "decoder_l" + std::to_string(i) + "_", encoded, true);
        Matrix target = w.matrix("decoder_Wemb", true);
        const float *bias = w.bias("decoder_ff_logit_out_b", Words);
        vector<Hypothesis> active{{"", 0, -1}};
        string result;
        float finished = -1e30f;
        int width = 2;
        for (size_t t = 0; width && t < ids.size() * 3 + 12; ++t) {
            Rows x(Width * active.size());
            for (size_t i = 0; i < active.size(); ++i)
                embed(x.data() + i * Width, target, active[i].token, t);
            for (int i = 0; i < 4; ++i) decoder[i].decode(x, state[i]);
            Rows logits = linear(x, target, bias);
            Choice best[2];
            for (size_t i = 0; i < active.size(); ++i)
                candidates(logits.data() + i * Words, active[i].score, i, best);
            vector<Hypothesis> next;
            vector<Rows> cells(4);
            for (int k = 0; k < width; ++k) {
                Choice c = best[k];
                const string &prefix = active[c.parent].text;
                if (c.token == 0) {
                    // Length normalization avoids preferring a shorter incomplete rendering.
                    float score = c.score / std::pow(float(t + 1), .8f);
                    if (score > finished) {
                        finished = score;
                        result = prefix;
                    }
                    continue;
                }
                next.push_back({prefix, c.score, c.token});
                // Rare characters (including some Hanzi) are generated as UTF-8 byte pieces.
                if (c.token < FirstPiece) next.back().text += static_cast<char>(c.token - 7);
                else next.back().text += vocab.decode(c.token);
                for (int i = 0; i < 4; ++i) {
                    auto begin = state[i].begin() + c.parent * Width;
                    cells[i].insert(cells[i].end(), begin, begin + Width);
                }
            }
            width = next.size();
            active.swap(next);
            state.swap(cells);
        }
        return result; // empty if neither path reached EOS
    }
};
} // namespace enzh

extern "C" JNIEXPORT jlong JNICALL
Java_com_rc_novelreader_reader_OfflineTranslation_create(JNIEnv *env, jclass, jobject assets) {
    auto manager = AAssetManager_fromJava(env, assets);
    if (!manager) return 0;
    try {
        return reinterpret_cast<jlong>(new enzh::Translator(manager));
    } catch (const std::exception &) {
        return 0;
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_rc_novelreader_reader_OfflineTranslation_run(JNIEnv *env, jclass, jlong handle, jbyteArray utf8) {
    try {
        auto len = env->GetArrayLength(utf8);
        std::string input(len, ' ');
        env->GetByteArrayRegion(utf8, 0, len, reinterpret_cast<jbyte *>(input.data()));
        auto text = reinterpret_cast<enzh::Translator *>(handle)->translate(input);
        auto out = env->NewByteArray(text.size());
        if (out && !text.empty())
            env->SetByteArrayRegion(out, 0, text.size(), reinterpret_cast<const jbyte *>(text.data()));
        return out;
    } catch (const std::exception &) {
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_rc_novelreader_reader_OfflineTranslation_destroy(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<enzh::Translator *>(handle);
}
