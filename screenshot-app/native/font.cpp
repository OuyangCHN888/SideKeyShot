#define STB_TRUETYPE_IMPLEMENTATION
#include "font.h"

#include <algorithm>
#include <cmath>

extern "C" const unsigned char sks_font[];
extern "C" const unsigned char sks_fallback_font[];

std::u32string decodeText(std::string_view utf8) {
    std::u32string result;
    for (size_t i = 0; i < utf8.size();) {
        const auto first = static_cast<unsigned char>(utf8[i++]);
        if (first < 0x80) {
            result.push_back(first);
            continue;
        }
        const int length = first >= 0xc2 && first <= 0xf4 ?
                           (first < 0xe0 ? 1 : first < 0xf0 ? 2 : 3) : 0;
        char32_t code = first & ((1u << (6 - length)) - 1);
        int read = 0;
        while (read < length && i < utf8.size()) {
            const auto next = static_cast<unsigned char>(utf8[i]);
            if ((next & 0xc0) != 0x80) break;
            code = (code << 6) | (next & 0x3f);
            ++i;
            ++read;
        }
        const char32_t minimum[] = {0, 0x80, 0x800, 0x10000};
        const bool valid = length > 0 && read == length && code >= minimum[length] &&
                code <= 0x10ffff && (code < 0xd800 || code > 0xdfff);
        result.push_back(valid ? code : U'\ufffd');
    }
    return result;
}

Font::Font() :
        initialized(stbtt_InitFont(&info, sks_font, 0) != 0),
        fallbackInitialized(stbtt_InitFont(&fallback, sks_fallback_font, 0) != 0) { }

const Font::Glyph& Font::glyph(char32_t character, int size) {
    const stbtt_fontinfo* source = &info;
    int index = stbtt_FindGlyphIndex(&info, static_cast<int>(character));
    int fontId = 0;
    if (!index && fallbackInitialized) {
        index = stbtt_FindGlyphIndex(&fallback, static_cast<int>(character));
        if (index) {
            source = &fallback;
            fontId = 1;
        }
    }
    if (!index) {
        source = &info;
        index = stbtt_FindGlyphIndex(&info, 0x25a1);
    }
    const auto key = (static_cast<uint64_t>(size) << 33) |
            (static_cast<uint64_t>(fontId) << 32) | static_cast<unsigned>(index);
    if (auto found = glyphs.find(key); found != glyphs.end()) return found->second;
    // 保留常用字形，避免长期处理不同答案时缓存无限增长。
    if (glyphs.size() >= 4096) glyphs.clear();
    Glyph result{};
    const float scale = stbtt_ScaleForMappingEmToPixels(source, static_cast<float>(size));
    int advance, bearing;
    stbtt_GetGlyphHMetrics(source, index, &advance, &bearing);
    result.advance = std::max(1, static_cast<int>(std::lround(advance * scale)));
    auto* pixels = stbtt_GetGlyphBitmap(source, scale, scale, index,
            &result.width, &result.height, &result.x, &result.y);
    if (pixels) {
        result.alpha.assign(pixels, pixels + result.width * result.height);
        stbtt_FreeBitmap(pixels, nullptr);
    }
    return glyphs.emplace(key, std::move(result)).first->second;
}

int Font::width(std::u32string_view text, int size) {
    int width = 0;
    for (auto code : text) width += glyph(code, size).advance;
    return width;
}