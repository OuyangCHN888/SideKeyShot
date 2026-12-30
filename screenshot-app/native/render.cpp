#include "render.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace {
struct Color { int r, g, b, a = 255; };
constexpr Color ink{15, 23, 42}, muted{71, 85, 105}, white{255, 255, 255};
constexpr Color blue{37, 99, 235}, grayButton{241, 245, 249};

class Canvas {
public:
    Canvas(ANativeWindow_Buffer& target, Font& font) :
            pixels(static_cast<unsigned char*>(target.bits)), stride(target.stride),
            width(target.width), height(target.height), font(font) {
        std::memset(pixels, 0, static_cast<size_t>(stride) * height * 4);
    }

    void rounded(int left, int top, int right, int bottom, int radius, Color a, Color b) {
        radius = std::min({radius, (right - left) / 2, (bottom - top) / 2});
        for (int y = std::max(top, 0); y < std::min(bottom, height); ++y) {
            const float corner = std::max({0.f, top + radius - y - .5f, y + .5f - (bottom - radius)});
            const float inset = radius - std::sqrt(std::max(0.f, radius * radius - corner * corner));
            const int edge = static_cast<int>(inset);
            const int row = y - top, range = std::max(1, bottom - top - 1);
            const auto mix = [=](int x, int z) { return x + (z - x) * row / range; };
            const Color color{mix(a.r, b.r), mix(a.g, b.g), mix(a.b, b.b), mix(a.a, b.a)};
            for (int x = std::max(left + edge, 0); x < std::min(right - edge, width); ++x) {
                const bool boundary = x == left + edge || x == right - edge - 1;
                blend(x, y, color, boundary ? static_cast<int>((1.f - inset + edge) * 255) : 255);
            }
        }
    }

    void rounded(int l, int t, int r, int b, int radius, Color color) {
        rounded(l, t, r, b, radius, color, color);
    }

    void text(std::u32string_view value, int x, int base, int size, Color color, int right) {
        for (auto character : value) {
            const auto& g = font.glyph(character, size);
            if (x + g.advance > right) break;
            for (int row = 0; row < g.height; ++row) {
                const int y = base + g.y + row;
                if (y < 0 || y >= height) continue;
                for (int col = 0; col < g.width; ++col) {
                    const int glyphX = x + g.x + col;
                    const auto opacity = g.alpha[row * g.width + col];
                    if (glyphX >= 0 && glyphX < right && opacity) blend(glyphX, y, color, opacity);
                }
            }
            x += g.advance;
        }
    }

    void label(std::u32string_view value, int l, int top, int r, int h, int size, Color color) {
        text(value, std::max(l, (l + r - font.width(value, size)) / 2),
             top + (h + size * 3 / 4) / 2, size, color, r);
    }

private:
    void blend(int x, int y, Color color, int coverage) {
        auto* p = pixels + (static_cast<size_t>(y) * stride + x) * 4;
        const int a = (color.a * coverage + 127) / 255, inverse = 255 - a;
        p[0] = (color.r * a + p[0] * inverse + 127) / 255;
        p[1] = (color.g * a + p[1] * inverse + 127) / 255;
        p[2] = (color.b * a + p[2] * inverse + 127) / 255;
        p[3] = a + (p[3] * inverse + 127) / 255;
    }

    unsigned char* pixels;
    int stride, width, height;
    Font& font;
};
}

bool Panel::update(Content next) {
    const bool newAnswer = content.answer != next.answer || content.ai != next.ai;
    const bool startedSolving = !content.solving && next.solving;
    if (!newAnswer && !startedSolving && content.status == next.status &&
        content.pending == next.pending && content.sent == next.sent &&
        content.cost == next.cost && content.single == next.single &&
        content.solving == next.solving) return false;
    if (newAnswer || startedSolving) page = 0;
    content = std::move(next);
    return true;
}

void Panel::layout(int screenWidth, int screenHeight, int compactWidth, int compactHeight) {
    width = std::min(screenWidth, expanded ? screenWidth * 2 / 3 : compactWidth);
    const std::string answer = content.ai ? content.answer : std::string();
    const int nextSize = expanded ? 34 : 26;
    if (wrapWidth != width || wrappedAnswer != answer || answerSize != nextSize) {
        wrappedAnswer = answer;
        wrapWidth = width;
        answerSize = nextSize;
        lines.clear();
        std::u32string line;
        int used = 0;
        for (auto code : decodeText(wrappedAnswer)) {
            if (code == U'\r') continue;
            if (code == U'\t') code = U' ';
            const int advance = code == U'\n' ? 0 : font.glyph(code, answerSize).advance;
            if (code == U'\n' || (!line.empty() && used + advance > width - 52)) {
                lines.push_back(std::move(line));
                line.clear();
                used = 0;
            }
            if (code != U'\n') {
                line.push_back(code);
                used += advance;
            }
        }
        if (!line.empty()) lines.push_back(std::move(line));
    }
    lineHeight = expanded ? 44 : 34;
    answerTop = content.pending > 0 && content.ai ? 144 : 112;
    constexpr int modeButtonHeight = 54, modeGap = 10;
    height = expanded ? screenHeight * 4 / 5 : compactHeight > 0 ? compactHeight :
            (content.ai ? answerTop + 228 + modeButtonHeight + modeGap +
                          std::min(22, static_cast<int>(lines.size())) * lineHeight : 190);
    if (content.ai && !expanded) height = std::max(260, height);
    height = std::min(height, screenHeight);
    const bool compactFooter = !expanded && height < 460 && compactHeight > 0;
    const int pageH = content.ai ? (compactFooter ? 48 : 112) : 0;
    const int pageGap = content.ai ? (compactFooter ? 8 : 12) : 0;
    actionH = compactFooter && content.ai ? 42 : 64;
    pageTop = height - pageH;
    actionTop = pageTop - pageGap - actionH - 14;
    modeH = compactFooter ? 32 : modeButtonHeight;
    modeTop = actionTop - (compactFooter ? 4 : modeGap) - modeH;
    answerBottom = content.ai ? modeTop : actionTop;
    if (content.ai && height < 318) answerTop = 81;
    linesPerPage = std::max(1, (answerBottom - answerTop - (compactFooter ? 0 : 12)) / lineHeight);
    pages = lines.empty() ? 0 : (static_cast<int>(lines.size()) + linesPerPage - 1) / linesPerPage;
    page = std::clamp(page, 0, std::max(0, pages - 1));
}

PanelTap Panel::hit(int x, int y) const {
    if (y < 80 && x > width - 130) return PanelTap::Expand;
    if (content.ai && !content.solving && y >= pageTop && x < width / 2) {
        return x < width / 4 ? PanelTap::Previous : PanelTap::Next;
    }
    if (content.ai && y >= modeTop && y < modeTop + modeH) {
        if (x >= 14 && x < width / 2 - 5) return PanelTap::Single;
        if (x >= width / 2 + 5 && x < width - 14) return PanelTap::Multi;
        return PanelTap::None;
    }
    if (y < actionTop || y >= actionTop + actionH) return PanelTap::None;
    if (!content.ai || x < width / 3) return PanelTap::Capture;
    return x < width * 2 / 3 ? PanelTap::Solve : PanelTap::Clear;
}

bool Panel::pageBy(int offset) {
    if (content.solving) return false;
    const int next = page + offset;
    if (next < 0 || next >= pages) return false;
    page = next;
    return true;
}

int Panel::layerWidth(int screenWidth, int compactWidth) const {
    return expanded ? screenWidth * 2 / 3 : std::min(screenWidth, compactWidth);
}

int Panel::layerHeight(int screenHeight, int compactHeight) const {
    if (expanded) return screenHeight * 4 / 5;
    if (compactHeight > 0) return compactHeight;
    return std::min(screenHeight, kCompactLayerHeight);
}

bool Panel::draw(ANativeWindow_Buffer& buffer) {
    if (!buffer.bits || buffer.format != WINDOW_FORMAT_RGBA_8888 ||
        buffer.width < width || buffer.height < height || buffer.stride < buffer.width) return false;
    Canvas canvas(buffer, font);
    canvas.rounded(0, 0, width, height, 34, {248, 250, 252, 242}, {120, 138, 158, 220});
    canvas.rounded(2, 2, width - 2, height - 2, 32, {255, 255, 255, 238}, {225, 235, 250, 248});
    auto dot = Color{34, 197, 94};
    if (content.status.find("失败") != std::string::npos) dot = {239, 68, 68};
    else if (content.status.find("中") != std::string::npos) dot = {245, 158, 11};
    canvas.rounded(24, 25, 38, 39, 7, dot);
    auto status = decodeText(content.status);
    const int statusRoom = width - 155;
    if (font.width(status, 23) > statusRoom) {
        int used = font.glyph(U'…', 23).advance;
        size_t end = 0;
        for (; end < status.size(); ++end) {
            used += font.glyph(status[end], 23).advance;
            if (used > statusRoom) break;
        }
        status.resize(end);
        status += U'…';
    }
    canvas.text(status, 49, 40, 23, ink, width - 106);
    const Color dots[] = {{248, 113, 113}, {251, 191, 36}, {74, 222, 128}};
    for (int i = 0; i < 3; ++i) {
        const int x = width - 86 + i * 23;
        canvas.rounded(x, 25, x + 14, 39, 7, dots[i]);
    }
    const auto detail = decodeText(content.ai ? content.cost : "已发送 " + std::to_string(content.sent) + " 张");
    const bool shortPanel = content.ai && height < 318;
    const int costX = content.ai ? std::max(24, width - 24 - font.width(detail, 22)) : 24;
    canvas.text(detail, costX, shortPanel ? 70 : 78, 22, muted, width - 24);
    if (content.ai && content.pending > 0) {
        canvas.text(decodeText("待解答 " + std::to_string(content.pending) + " 张"),
                    24, shortPanel ? 70 : 111, 23, blue, shortPanel ? costX - 8 : width - 24);
    }
    if (!lines.empty() && answerBottom - answerTop >= answerSize + 4) {
        canvas.rounded(14, answerTop, width - 14, answerBottom - 2, 19, {235, 242, 252}, {250, 252, 255});
        const int count = std::min(linesPerPage, static_cast<int>(lines.size()) - page * linesPerPage);
        for (int i = 0; i < count; ++i) {
            canvas.text(lines[page * linesPerPage + i], 26, answerTop + answerSize + i * lineHeight,
                        answerSize, ink, width - 25);
        }
    }
    const auto button = [&](int l, int r, const std::u32string& label, Color fill, Color text,
                            int top, int h) {
        canvas.rounded(l, top, r, top + h, 18, fill);
        canvas.label(label, l, top, r, h, 24, text);
    };
    if (!content.ai) {
        button(14, width - 14, U"截图", blue, white, actionTop, actionH);
        return true;
    }
    constexpr Color selected{219, 234, 254}, selectedText{29, 78, 216};
    const int mid = width / 2;
    button(14, mid - 5, U"单图答题", content.single ? selected : grayButton,
           content.single ? selectedText : muted, modeTop, modeH);
    button(mid + 5, width - 14, U"多图答题", content.single ? grayButton : selected,
           content.single ? muted : selectedText, modeTop, modeH);
    const int third = width / 3;
    button(14, third - 5, U"截图", grayButton, ink, actionTop, actionH);
    button(third + 5, 2 * third - 5,
           decodeText(content.solving ? "取消"
                   : content.pending > 0 ? "解答 " + std::to_string(content.pending) : "解答"),
           blue, white, actionTop, actionH);
    button(2 * third + 5, width - 14, U"清空", grayButton, muted, actionTop, actionH);
    const int pageHeight = height - pageTop;
    canvas.rounded(14, pageTop + 1, width - 14, height - 14, 19, {238, 245, 255});
    canvas.label(U"<", 14, pageTop, width / 4, pageHeight - 13, 34,
                 !content.solving && page > 0 ? blue : muted);
    canvas.label(U">", width / 4, pageTop, width / 2, pageHeight - 13, 34,
                 !content.solving && page + 1 < pages ? blue : muted);
    const auto pageLabel = std::to_string(pages ? page + 1 : 0) + "/" + std::to_string(pages) + " 页";
    canvas.label(decodeText(pageLabel), width / 2, pageTop, width - 14, pageHeight - 13, 25, muted);
    return true;
}
