#pragma once

#include <cstdint>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>
#include "third_party/stb_truetype.h"

std::u32string decodeText(std::string_view utf8);

class Font {
public:
    struct Glyph {
        int width, height, x, y, advance;
        std::vector<unsigned char> alpha;
    };

    Font();
    bool valid() const { return initialized; }
    const Glyph& glyph(char32_t character, int size);
    int width(std::u32string_view text, int size);

private:
    stbtt_fontinfo info{};
    stbtt_fontinfo fallback{};
    bool initialized;
    bool fallbackInitialized;
    std::unordered_map<uint64_t, Glyph> glyphs;
};