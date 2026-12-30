#pragma once

#include <android/native_window.h>
#include <string>
#include <vector>
#include "font.h"

struct Content {
    std::string status = "就绪";
    std::string answer;
    std::string cost;
    int pending = 0;
    int sent = 0;
    bool ai = true;
    bool single = false;
    bool solving = false;
};

enum class PanelTap { None, Expand, Previous, Next, Capture, Solve, Clear, Single, Multi };

// 折叠态一页的图层容量。可见面板仍按内容高度自绘，余下区域保持透明。
constexpr int kCompactLayerHeight = 1184;

class Panel {
public:
    bool valid() const { return font.valid(); }
    bool update(Content next);
    void layout(int screenWidth, int screenHeight, int compactWidth, int compactHeight);
    int layerWidth(int screenWidth, int compactWidth) const;
    int layerHeight(int screenHeight, int compactHeight) const;
    PanelTap hit(int x, int y) const;
    bool pageBy(int offset);
    bool draw(ANativeWindow_Buffer& buffer);

    int width = 0;
    int height = 0;
    int page = 0;
    int pages = 0;
    bool expanded = false;
    Content content;

private:
    Font font;
    std::vector<std::u32string> lines;
    std::string wrappedAnswer;
    int wrapWidth = 0;
    int answerSize = 26;
    int actionTop = 0;
    int actionH = 0;
    int modeTop = 0;
    int modeH = 0;
    int pageTop = 0;
    int answerTop = 0;
    int answerBottom = 0;
    int linesPerPage = 1;
    int lineHeight = 34;
};
