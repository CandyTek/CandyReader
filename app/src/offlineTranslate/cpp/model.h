#pragma once

#include <android/asset_manager.h>
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <memory>
#include <stdexcept>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

// The three read-only assets are pinned by SHA-256 at build time. The parsers here
// cover just this Marian graph and its two SentencePiece unigram vocabularies.
namespace enzh {
constexpr int Width = 384, Words = 32000, FirstPiece = 263;
using std::string;
using std::string_view;
using std::vector;

struct Buffer {
    const char *data;
    size_t left;

    const char *take(size_t n) {
        if (n > left) throw std::runtime_error("Truncated asset");
        data += n;
        left -= n;
        return data - n;
    }

    template<class T> T read() {
        T value;
        std::memcpy(&value, take(sizeof(T)), sizeof(T));
        return value;
    }
};

struct Asset {
    std::unique_ptr<AAsset, decltype(&AAsset_close)> file;
    Asset(AAssetManager *manager, const char *path)
        : file(AAssetManager_open(manager, path, AASSET_MODE_BUFFER), AAsset_close) {}

    Buffer buffer() const {
        const void *data = file ? AAsset_getBuffer(file.get()) : nullptr;
        if (!data) throw std::runtime_error("Cannot open translation asset");
        return {static_cast<const char *>(data), static_cast<size_t>(AAsset_getLength(file.get()))};
    }
};

struct Tensor {
    Buffer buffer;
    int rows, cols;

    const float *floats(int count) const {
        if (buffer.left < count * sizeof(float)) throw std::runtime_error("Bad vector size");
        return reinterpret_cast<const float *>(buffer.data);
    }
};

struct Matrix {
    const int8_t *weights;
    int input, output;
    float multiplier, scale;
};

class Weights {
    Asset file;
    std::unordered_map<string, Tensor> tensors;
public:
    explicit Weights(AAssetManager *manager) : file(manager, "en-zh/model.enzh.intgemm.alphas.bin.nmt") {
        Buffer b = file.buffer();
        if (b.read<uint64_t>() != 1 || b.read<uint64_t>() != 253)
            throw std::runtime_error("Unexpected translation model");
        struct Header { uint64_t name, type, rank, size; };
        Header headers[253];
        std::memcpy(headers, b.take(sizeof(headers)), sizeof(headers));
        vector<string> names;
        for (auto &h : headers) names.emplace_back(b.take(h.name), h.name - 1);
        for (size_t i = 0; i < names.size(); ++i) {
            int rows = b.read<int32_t>(), cols = headers[i].rank == 2 ? b.read<int32_t>() : 1;
            tensors[names[i]] = {{}, rows, cols};
        }
        b.take(b.read<uint64_t>()); // padding before the mapped tensors
        for (size_t i = 0; i < names.size(); ++i) {
            size_t size = headers[i].size;
            tensors.at(names[i]).buffer = {b.take(size), size};
        }
    }

    const float *bias(const string &name, int n = Width) const {
        return tensors.at(name).floats(n);
    }

    Matrix matrix(const string &name, bool embedding = false) const {
        auto &t = tensors.at(name);
        // Linear weights are already transposed. The tied decoder embedding
        // also serves as the projection onto the complete Chinese vocabulary.
        int in = embedding ? t.cols : t.rows, out = embedding ? t.rows : t.cols;
        Buffer values = t.buffer;
        auto weights = reinterpret_cast<const int8_t *>(values.take(size_t(in) * out));
        float scale = values.read<float>();
        float multiplier = 1;
        if (name == "decoder_Wemb") {
            // Marian stores this particular scalar as a one-byte quantized tensor.
            Buffer a = tensors.at(name + "_QuantMultA").buffer;
            int8_t value = a.read<int8_t>();
            multiplier = value / a.read<float>();
        } else if (!embedding) {
            multiplier = *bias(name + "_QuantMultA", 1);
        }
        return {weights, in, out, multiplier, 1.f / scale};
    }
};

class Vocabulary {
    Asset source, target;
    struct Piece { int id; float score; };
    std::unordered_map<string_view, Piece> pieces;
    size_t longest = 0;
    vector<string_view> chinese;
public:
    explicit Vocabulary(AAssetManager *manager)
        : source(manager, "en-zh/srcvocab.enzh.spm.nmt"), target(manager, "en-zh/trgvocab.enzh.spm.nmt") {
        // In this pair every piece record and UTF-8 string has a single-byte length.
        for (bool src : {true, false}) {
            Buffer b = src ? source.buffer() : target.buffer();
            for (int i = 0; i < Words; ++i) {
                if (b.read<uint8_t>() != 10) throw std::runtime_error("Bad vocabulary");
                size_t len = b.read<uint8_t>();
                Buffer item{b.take(len), len};
                item.take(1);
                size_t n = item.read<uint8_t>();
                string_view text(item.take(n), n);
                item.take(1);
                float score = item.read<float>();
                if (!src) chinese.push_back(text);
                else if (i >= FirstPiece) {
                    pieces.emplace(text, Piece{i, score});
                    longest = std::max(longest, n);
                }
            }
        }
    }

    vector<int> encode(string_view s) const {
        // Highest scoring segmentation, with a byte token for unknown input.
        struct Step { float score = -1e30f; int id = -1; size_t prev = 0; };
        vector<Step> path(s.size() + 1);
        path[0].score = 0;
        for (size_t i = 0; i < s.size(); ++i) {
            auto accept = [&](size_t len, Piece piece) {
                float score = path[i].score + piece.score;
                if (score > path[i + len].score) path[i + len] = {score, piece.id, i};
            };
            accept(1, {7 + static_cast<uint8_t>(s[i]), -24});
            for (size_t n = 1; n <= std::min(longest, s.size() - i); ++n) {
                auto it = pieces.find(s.substr(i, n));
                if (it != pieces.end()) accept(n, it->second);
            }
        }
        vector<int> ids{0}; // EOS
        for (size_t i = s.size(); i; i = path[i].prev) ids.push_back(path[i].id);
        std::reverse(ids.begin(), ids.end());
        return ids;
    }

    string_view decode(int id) const { return chinese.at(id); }
};
} // namespace enzh
