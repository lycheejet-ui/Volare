#include "xiaohe_ngram_shadow.h"

#include <chrono>
#include <cstring>

namespace volare {
namespace {

uint32_t DecodeUtf8CodePoint(const std::string& s, size_t& pos) {
    const unsigned char c0 = static_cast<unsigned char>(s[pos]);
    if (c0 < 0x80) {
        pos += 1;
        return c0;
    }
    if ((c0 & 0xE0) == 0xC0 && pos + 1 < s.size()) {
        uint32_t cp = ((c0 & 0x1Fu) << 6) | (static_cast<unsigned char>(s[pos + 1]) & 0x3Fu);
        pos += 2;
        return cp;
    }
    if ((c0 & 0xF0) == 0xE0 && pos + 2 < s.size()) {
        uint32_t cp = ((c0 & 0x0Fu) << 12) |
                      ((static_cast<unsigned char>(s[pos + 1]) & 0x3Fu) << 6) |
                      (static_cast<unsigned char>(s[pos + 2]) & 0x3Fu);
        pos += 3;
        return cp;
    }
    if ((c0 & 0xF8) == 0xF0 && pos + 3 < s.size()) {
        uint32_t cp = ((c0 & 0x07u) << 18) |
                      ((static_cast<unsigned char>(s[pos + 1]) & 0x3Fu) << 12) |
                      ((static_cast<unsigned char>(s[pos + 2]) & 0x3Fu) << 6) |
                      (static_cast<unsigned char>(s[pos + 3]) & 0x3Fu);
        pos += 4;
        return cp;
    }
    pos += 1;
    return 0xFFFDu;
}

bool IsHanCodePoint(uint32_t cp) {
    return (cp >= 0x4E00u && cp <= 0x9FFFu) ||
           (cp >= 0x3400u && cp <= 0x4DBFu) ||
           (cp >= 0x20000u && cp <= 0x2CEAFu);
}

bool IsSentenceEndPunct(uint32_t cp) {
    return cp == '.' || cp == '!' || cp == '?' ||
           cp == 0x3002u /* 。 */ || cp == 0xFF01u /* ！ */ || cp == 0xFF1Fu /* ？ */;
}

struct ParsedContext {
    bool sentence_start = false;
    std::string han_suffix;
};

ParsedContext ExtractNgramContext(const std::string& left_context) {
    ParsedContext ctx;
    if (left_context.empty()) {
        ctx.sentence_start = true;
        return ctx;
    }
    struct SpanCp {
        size_t start;
        size_t end;
        uint32_t cp;
    };
    std::vector<SpanCp> cps;
    size_t pos = 0;
    while (pos < left_context.size()) {
        const size_t st = pos;
        const uint32_t cp = DecodeUtf8CodePoint(left_context, pos);
        cps.push_back({st, pos, cp});
    }
    if (cps.empty()) {
        ctx.sentence_start = true;
        return ctx;
    }
    // Trim trailing spaces
    size_t last = cps.size();
    while (last > 0 && (cps[last - 1].cp == ' ' || cps[last - 1].cp == '\t' || cps[last - 1].cp == '\n')) {
        --last;
    }
    if (last == 0) {
        ctx.sentence_start = true;
        return ctx;
    }
    if (IsSentenceEndPunct(cps[last - 1].cp)) {
        ctx.sentence_start = true;
        return ctx;
    }
    // Collect trailing contiguous Han run
    size_t han_start = last;
    while (han_start > 0 && IsHanCodePoint(cps[han_start - 1].cp)) {
        --han_start;
    }
    if (han_start < last) {
        ctx.han_suffix = left_context.substr(cps[han_start].start, cps[last - 1].end - cps[han_start].start);
    }
    return ctx;
}

void ExtractHistory(
    const T9NgramModel& model,
    const std::string& left_context,
    int32_t* out_h2,
    int32_t* out_h1,
    bool* out_sentence_start
) {
    *out_h2 = T9NgramModel::kUnseen;
    *out_h1 = T9NgramModel::kUnseen;
    const ParsedContext parsed = ExtractNgramContext(left_context);
    *out_sentence_start = parsed.sentence_start;
    if (parsed.han_suffix.empty()) return;

    std::vector<int32_t> parts;
    model.Decompose(parsed.han_suffix, &parts);
    if (parts.empty()) return;
    if (parts.size() >= 2) {
        *out_h2 = parts[parts.size() - 2];
        *out_h1 = parts[parts.size() - 1];
    } else {
        *out_h1 = parts.back();
    }
}

ShadowNgramScore EvaluateWithHistory(
    const std::shared_ptr<const T9NgramModel>& model,
    T9NgramModel::LoadState state,
    int32_t h2,
    int32_t h1,
    bool sentence_start,
    const std::string& text
) {
    const auto t0 = std::chrono::steady_clock::now();
    ShadowNgramScore s;
    s.text = text;
    s.model_state = state;
    s.model_ready = (model != nullptr);
    if (!model || text.empty()) {
        const auto t1 = std::chrono::steady_clock::now();
        s.latency_us = std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count();
        return s;
    }

    s.word_id = model->Id(text);
    std::vector<int32_t> parts;
    if (s.word_id != T9NgramModel::kUnseen) {
        parts.push_back(s.word_id);
        s.unigram_ln = model->Start(s.word_id, false);
        s.bos_ln = model->Start(s.word_id, true);
    } else {
        model->Decompose(text, &parts);
        int32_t a = T9NgramModel::kUnseen;
        int32_t b = T9NgramModel::kUnseen;
        s.unigram_ln = model->Chain(T9NgramModel::kUnseen, T9NgramModel::kUnseen, true, false, parts, &a, &b);
        s.bos_ln = model->Chain(T9NgramModel::kUnseen, T9NgramModel::kUnseen, true, true, parts, &a, &b);
    }
    s.parts_count = static_cast<int32_t>(parts.size());

    int32_t tmp2 = T9NgramModel::kUnseen;
    int32_t tmp1 = T9NgramModel::kUnseen;
    // Compare unconditioned Chain (kUnseen, kUnseen, sentence_start=false) vs conditioned Chain(h2, h1, first=sentence_start?true:first, sentence_start).
    // When h1 != kUnseen (non-empty history), transition uses LogProb3(h2, h1, parts[0]) via first = false.
    const bool has_history = (h1 != T9NgramModel::kUnseen);
    s.no_context_ln = model->Chain(T9NgramModel::kUnseen, T9NgramModel::kUnseen, true, false, parts, &tmp2, &tmp1);

    if (s.word_id != T9NgramModel::kUnseen && !has_history) {
        s.context_ln = sentence_start ? s.bos_ln : s.no_context_ln;
    } else {
        s.context_ln = model->Chain(
            h2,
            h1,
            /*first=*/!has_history,
            sentence_start,
            parts,
            &tmp2,
            &tmp1
        );
    }
    s.context_delta_ln = s.context_ln - s.no_context_ln;

    const auto t1 = std::chrono::steady_clock::now();
    s.latency_us = std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count();
    return s;
}

}  // namespace

ShadowNgramScore XiaoheNgramShadowEvaluator::EvaluateOne(
    const std::shared_ptr<const T9NgramModel>& model,
    T9NgramModel::LoadState state,
    const std::string& left_context,
    const std::string& text
) {
    int32_t h2 = T9NgramModel::kUnseen;
    int32_t h1 = T9NgramModel::kUnseen;
    bool sentence_start = false;
    if (model) {
        ExtractHistory(*model, left_context, &h2, &h1, &sentence_start);
    }
    return EvaluateWithHistory(model, state, h2, h1, sentence_start, text);
}

std::vector<ShadowNgramScore> XiaoheNgramShadowEvaluator::Evaluate(
    const std::string& model_path,
    const std::string& left_context,
    const std::vector<std::string>& candidate_texts
) {
    const auto t0 = std::chrono::steady_clock::now();
    auto model = T9NgramModel::Open(model_path);
    const auto state = T9NgramModel::GetState(model_path);
    std::vector<ShadowNgramScore> out;
    out.reserve(candidate_texts.size());
    if (!model) {
        const auto t1 = std::chrono::steady_clock::now();
        const int64_t fallback_us = std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count();
        for (const auto& text : candidate_texts) {
            ShadowNgramScore s;
            s.text = text;
            s.model_state = state;
            s.model_ready = false;
            s.latency_us = fallback_us;
            out.push_back(std::move(s));
        }
        return out;
    }

    int32_t h2 = T9NgramModel::kUnseen;
    int32_t h1 = T9NgramModel::kUnseen;
    bool sentence_start = false;
    ExtractHistory(*model, left_context, &h2, &h1, &sentence_start);
    for (const auto& text : candidate_texts) {
        out.push_back(EvaluateWithHistory(model, state, h2, h1, sentence_start, text));
    }
    return out;
}

}  // namespace volare
