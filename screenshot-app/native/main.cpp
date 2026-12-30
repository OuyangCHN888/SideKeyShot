#include "composer.h"
#include "file_events.h"
#include "input.h"
#include "ipc.h"
#include "keepalive.h"
#include "render.h"
#include "third_party/cJSON.h"

#include <algorithm>
#include <array>
#include <chrono>
#include <cerrno>
#include <csignal>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <linux/input.h>
#include <memory>
#include <poll.h>
#include <string>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <unistd.h>

extern "C" const char sks_licenses[];

namespace {
using Clock = std::chrono::steady_clock;

volatile sig_atomic_t stopping = 0;
void stop(int) { stopping = 1; }

struct Display {
    int width = 1272, height = 2800;
    int left = 0, top = 0, right = 1272, bottom = 2800;
    explicit Display(const std::string& path) {
        std::ifstream stream(path);
        std::string line;
        while (std::getline(stream, line)) {
            if (std::sscanf(line.c_str(), "w=%d", &width) == 1) right = width;
            else if (std::sscanf(line.c_str(), "h=%d", &height) == 1) bottom = height;
            else if (std::sscanf(line.c_str(), "left=%d", &left) == 1) continue;
            else if (std::sscanf(line.c_str(), "top=%d", &top) == 1) continue;
            else if (std::sscanf(line.c_str(), "right=%d", &right) == 1) continue;
            else std::sscanf(line.c_str(), "bottom=%d", &bottom);
        }
    }
};

struct Perf {
    void add(Clock::time_point start, Clock::time_point applied) {
        const auto elapsed = std::chrono::duration_cast<std::chrono::microseconds>(applied - start).count();
        samples[count++ % samples.size()] = elapsed;
        if (!trace) return;
        const auto ns = [](Clock::time_point point) {
            return static_cast<long long>(std::chrono::duration_cast<std::chrono::nanoseconds>(
                    point.time_since_epoch()).count());
        };
        std::printf("drag_us %lld syn_ns=%lld applied_ns=%lld\n",
                static_cast<long long>(elapsed), ns(start), ns(applied));
        std::fflush(stdout);
    }

    bool trace = false;
    size_t count = 0;
    std::array<long long, 512> samples{};
};

std::string stringField(const cJSON* json, const char* key) {
    const auto* value = cJSON_GetStringValue(cJSON_GetObjectItemCaseSensitive(json, key));
    return value ? value : "";
}

bool intField(const cJSON* json, const char* key, int& number) {
    const auto* field = cJSON_GetObjectItemCaseSensitive(json, key);
    if (!cJSON_IsNumber(field)) return false;
    number = field->valueint;
    return true;
}

int fail(const char* problem) {
    std::fprintf(stderr, "%s\n", problem);
    return 1;
}

bool baselineOwnsKeys() {
    return std::system("/system/bin/pidof sksoverlay >/dev/null 2>&1") == 0;
}
}

int main(int argc, char** argv) {
    if (argc == 2 && std::string(argv[1]) == "--help") {
        std::puts("ovl [--dir DIR] [--socket PATH] [--w PX] [--h PX] [--x PX] [--y PX] [--perf 1] [--duration SEC]\n"
                  "ovl --licenses");
        return 0;
    }
    if (argc == 2 && std::string(argv[1]) == "--licenses") {
        std::puts(sks_licenses);
        return 0;
    }
    if (geteuid() != 0) return fail("原生悬浮窗需要 root");
    if (argc % 2 == 0) return fail("启动参数必须成对传入");
    std::string dir = "/data/local/tmp/ovl";
    std::string socket;
    int requestedX = 100, requestedY = 300, duration = 0;
    int compactWidth = 520, compactHeight = 0;
    int appPid = -1, appUid = -1;
    Perf perf;
    for (int index = 1; index + 1 < argc; index += 2) {
        const std::string option = argv[index];
        const char* argument = argv[index + 1];
        if (option == "--dir") dir = argument;
        else if (option == "--socket") socket = argument;
        else if (option == "--x") requestedX = std::atoi(argument);
        else if (option == "--y") requestedY = std::atoi(argument);
        else if (option == "--w") compactWidth = std::clamp(std::atoi(argument), 300, 2400);
        else if (option == "--h") compactHeight = std::clamp(std::atoi(argument), 220, 2400);
        else if (option == "--duration") duration = std::max(0, std::atoi(argument));
        else if (option == "--app-pid") appPid = std::atoi(argument);
        else if (option == "--app-uid") appUid = std::atoi(argument);
        else if (option == "--perf") perf.trace = std::atoi(argument) != 0;
        else return fail("无法识别启动参数");
    }

    umask(077);
    if (mkdir(dir.c_str(), 0700) != 0 && errno != EEXIST) return fail("无法创建运行目录");
    std::signal(SIGTERM, stop);
    std::signal(SIGINT, stop);
    std::signal(SIGPIPE, SIG_IGN);
    prctl(PR_SET_NAME, "sks-ovl-native");
    if (appPid > 0) prctl(PR_SET_PDEATHSIG, SIGTERM);
    ApkKeepalive keepalive(appPid, appUid);

    const Display display(dir + "/screen.txt");
    const auto movePath = dir + "/move.txt";
    const auto visiblePath = dir + "/visible.txt";
    const auto diagnosticDir = appPid > 0 ? std::string("/data/local/tmp/ovl") : dir;
    const auto statusPath = diagnosticDir + "/status.json";
    const auto diagnosticPath = diagnosticDir + "/visible";
    const auto deadline = Clock::now() + std::chrono::seconds(duration);
    FileEvents files(dir, diagnosticDir);
    if (files.descriptor() < 0) return fail("控制目录 inotify 不可用");
    if (socket.empty() && appPid <= 0) socket = dir + "/ovl.sock";
    Ipc ipc(socket);
    if (!ipc.start()) return fail("IPC socket 不可用");

    Panel panel;
    if (!panel.valid()) return fail("内嵌字体初始化失败");
    if (appPid <= 0) panel.content.cost = "本轮 DeepSeek ¥0.00";
    Composer composer;
    if (!composer.connect()) return fail("SurfaceFlinger 原生接口探测失败");
    Input input;
    if (!input.openDevices() && duration == 0) return fail("未找到触摸设备");

    int x = 0, y = 0;
    int layerWidth = 0, layerHeight = 0, renderCount = 0;
    bool visible = true, notifyVisibility = false;
    bool dirty = true, positionDirty = false, visibilityDirty = false, statusDirty = true;
    const auto fit = [&] {
        x = std::clamp(requestedX, display.left, std::max(display.left, display.right - panel.width));
        y = std::clamp(requestedY, display.top, std::max(display.top, display.bottom - panel.height));
    };
    const auto readPosition = [&] {
        std::ifstream move(movePath);
        int nextX, nextY;
        if (move >> nextX >> nextY) {
            requestedX = nextX;
            requestedY = nextY;
            positionDirty = statusDirty = true;
        }
    };
    bool activeTouch = false, dragging = false, pointerDown = false;
    const auto setVisible = [&](bool next) {
        if (visible != next) {
            visible = next;
            visibilityDirty = statusDirty = true;
            if (!visible) activeTouch = dragging = false;
        }
        notifyVisibility = true;
    };
    const auto readVisibility = [&](const std::string& path) {
        std::ifstream flag(path);
        int shown;
        if (flag >> shown) setVisible(shown != 0);
    };
    readPosition();
    readVisibility(visiblePath);

    const auto draw = [&] {
        // SurfaceControl 尺寸按“一页容量”固定，流式正文只改变可见高度，
        // 不再每多一行就销毁/重建图层，避免输出时的闪烁。
        const int capacityWidth = panel.layerWidth(display.width, compactWidth);
        const int capacityHeight = panel.layerHeight(display.height, compactHeight);
        const bool resized = layerWidth != capacityWidth || layerHeight != capacityHeight;
        if (resized && !composer.configure(capacityWidth, capacityHeight, x, y)) return false;
        ANativeWindow_Buffer buffer{};
        if (!composer.lock(buffer)) return false;
        const bool drawn = panel.draw(buffer);
        if (!composer.post() || !drawn) return false;
        ++renderCount;
        layerWidth = capacityWidth;
        layerHeight = capacityHeight;
        visibilityDirty = visibilityDirty || resized;
        return true;
    };
    const auto writeStatus = [&] {
        auto samples = perf.samples;
        const auto n = std::min(perf.count, samples.size());
        std::sort(samples.begin(), samples.begin() + n);
        const auto p50 = n ? samples[(n * 50 + 99) / 100 - 1] : 0;
        const auto p95 = n ? samples[(n * 95 + 99) / 100 - 1] : 0;
        const auto temporary = statusPath + ".tmp";
        if (FILE* file = std::fopen(temporary.c_str(), "w")) {
            std::fprintf(file, "{\"pid\":%d,\"renderer\":\"native\",\"x\":%d,\"y\":%d,\"width\":%d,\"height\":%d,"
                    "\"layer_width\":%d,\"layer_height\":%d,"
                    "\"visible\":%s,\"expanded\":%s,\"page\":%d,\"pages\":%d,\"renders\":%d,"
                    "\"single\":%s,\"pending\":%d,\"keys\":\"%s\","
                    "\"drag_samples\":%zu,\"drag_p50_us\":%lld,\"drag_p95_us\":%lld}\n",
                    getpid(), x, y, panel.width, panel.height, layerWidth, layerHeight,
                    visible ? "true" : "false", panel.expanded ? "true" : "false", panel.page,
                    panel.pages, renderCount, panel.content.single ? "true" : "false",
                    panel.content.pending, input.keyDevices().c_str(), n, p50, p95);
            if (std::fclose(file) == 0) std::rename(temporary.c_str(), statusPath.c_str());
        }
        statusDirty = false;
    };
    panel.layout(display.width, display.height, compactWidth, compactHeight);
    fit();
    if (!draw() || !composer.place(x, y, visible)) return fail("初始图层渲染失败");
    dirty = positionDirty = visibilityDirty = false;
    writeStatus();
    ipc.send("ready", panel.width, panel.height);

    bool wakeApk = false, motionFailed = false, layoutChanged = false;
    Clock::time_point learnUntil;
    int downX = 0, downY = 0, baseX = 0, baseY = 0;

    const auto onTap = [&](int px, int py) {
        const auto tap = panel.hit(px, py);
        switch (tap) {
            case PanelTap::Expand:
                panel.expanded = !panel.expanded;
                panel.content.status = panel.expanded ? "已放大" : "已收起";
                dirty = layoutChanged = true;
                break;
            case PanelTap::Previous:
            case PanelTap::Next:
                if (panel.pageBy(px < panel.width / 4 ? -1 : 1)) dirty = layoutChanged = true;
                break;
            case PanelTap::Capture: wakeApk = true; ipc.send("action", 0); break;
            case PanelTap::Solve: wakeApk = true; ipc.send("action", 1); break;
            case PanelTap::Clear: wakeApk = true; ipc.send("action", 2); break;
            case PanelTap::Single:
            case PanelTap::Multi: {
                const bool single = tap == PanelTap::Single;
                if (appPid > 0) wakeApk = true;
                else if (panel.content.single != single) {
                    panel.content.single = single;
                    dirty = true;
                }
                ipc.send("action", single ? 3 : 4);
                break;
            }
            case PanelTap::None: break;
        }
    };
    const auto onTouch = [&](int px, int py, bool down, Clock::time_point readAt) {
        if (px < 0 || py < 0) {
            statusDirty = statusDirty || dragging;
            activeTouch = dragging = pointerDown = false;
            return;
        }
        if (!pointerDown && down) {
            activeTouch = visible && px >= x && px < x + panel.width && py >= y && py < y + panel.height;
            if (activeTouch) {
                downX = px;
                downY = py;
                baseX = x;
                baseY = y;
                dragging = false;
            }
        } else if (activeTouch && visible) {
            const int dx = px - downX, dy = py - downY;
            if (down && (dragging || dx * dx + dy * dy >= 28 * 28)) {
                dragging = true;
                requestedX = baseX + dx;
                requestedY = baseY + dy;
                const int previousX = x, previousY = y;
                fit();
                if (x != previousX || y != previousY) {
                    motionFailed = !composer.move(x, y);
                    if (!motionFailed) perf.add(readAt, Clock::now());
                }
            } else if (!down) {
                if (dragging) {
                    requestedX = x;
                    requestedY = y;
                    statusDirty = wakeApk = true;
                    ipc.send("drop", x, y);
                } else onTap(downX - baseX, downY - baseY);
                activeTouch = dragging = false;
            }
        }
        pointerDown = down;
    };
    const auto onCommand = [&](const std::string& line) {
        std::unique_ptr<cJSON, decltype(&cJSON_Delete)> json(
                cJSON_ParseWithLengthOpts(line.c_str(), line.size() + 1, nullptr, true), cJSON_Delete);
        auto command = stringField(json.get(), "cmd");
        if (command.empty()) command = stringField(json.get(), "command");
        if (command == "move") {
            int nextX, nextY;
            if (intField(json.get(), "x", nextX) && intField(json.get(), "y", nextY)) {
                requestedX = nextX;
                requestedY = nextY;
                positionDirty = statusDirty = true;
            }
        } else if (command == "show" || command == "hide") {
            setVisible(command == "show");
        } else if (command == "learnKey") {
            learnUntil = Clock::now() + std::chrono::seconds(10);
        } else if (command == "endLearning") {
            learnUntil = {};
        } else if (command == "content") {
            auto next = panel.content;
            if (cJSON_IsString(cJSON_GetObjectItemCaseSensitive(json.get(), "status"))) next.status = stringField(json.get(), "status");
            if (cJSON_IsString(cJSON_GetObjectItemCaseSensitive(json.get(), "answer"))) next.answer = stringField(json.get(), "answer");
            if (cJSON_IsString(cJSON_GetObjectItemCaseSensitive(json.get(), "cost"))) next.cost = stringField(json.get(), "cost");
            intField(json.get(), "pending", next.pending);
            intField(json.get(), "sent", next.sent);
            const auto* ai = cJSON_GetObjectItemCaseSensitive(json.get(), "ai");
            if (cJSON_IsBool(ai)) next.ai = cJSON_IsTrue(ai);
            const auto* single = cJSON_GetObjectItemCaseSensitive(json.get(), "single");
            if (cJSON_IsBool(single)) next.single = cJSON_IsTrue(single);
            const auto* solving = cJSON_GetObjectItemCaseSensitive(json.get(), "solving");
            if (cJSON_IsBool(solving)) next.solving = cJSON_IsTrue(solving);
            dirty = panel.update(std::move(next)) || dirty;
        } else if (command == "stop") stopping = 1;
    };
    const auto onKey = [&](int code) {
        if (code == KEY_VOLUMEUP || code == KEY_VOLUMEDOWN) {
            if (appPid > 0 && baselineOwnsKeys()) return;
            wakeApk = true;
            if (Clock::now() >= learnUntil) {
                setVisible(code == KEY_VOLUMEUP);
                return;
            }
        }
        wakeApk = true;
        if (ipc.send("key", code)) learnUntil = {};
    };

    while (!stopping && (duration == 0 || Clock::now() < deadline)) {
        pollfd ready[] = {
            {input.touchDescriptor(), POLLIN, 0}, {input.keyDescriptor(0), POLLIN, 0},
            {input.keyDescriptor(1), POLLIN, 0}, {input.keyDescriptor(2), POLLIN, 0},
            {ipc.parentDescriptor(), POLLIN, 0}, {ipc.listenerDescriptor(), POLLIN, 0},
            {ipc.peerDescriptor(), POLLIN, 0}, {files.descriptor(), POLLIN, 0},
        };
        if (poll(ready, sizeof(ready) / sizeof(ready[0]), 200) < 0) {
            if (errno == EINTR) continue;
            return fail("事件循环 poll 失败");
        }
        if (ready[0].revents || ready[1].revents || ready[2].revents || ready[3].revents) {
            input.readEvents(display.width, display.height, onTouch, onKey);
        }
        if (motionFailed) return fail("图层移动失败");
        if (!ipc.readLines(ready[4].revents, ready[5].revents, ready[6].revents, onCommand) && appPid > 0) break;
        if (stopping) break;
        const unsigned changed = ready[7].revents ? files.drain() : 0;
        if (changed & FileEvents::Position) readPosition();
        if (changed & FileEvents::Diagnostic) readVisibility(diagnosticPath);
        // APK 回写给 Java 兜底的可见状态不能覆盖原生按键结果。
        if (appPid <= 0 && (changed & FileEvents::Visibility)) readVisibility(visiblePath);

        if (dirty && !dragging) {
            panel.layout(display.width, display.height, compactWidth, compactHeight);
            const int previousX = x, previousY = y;
            fit();
            positionDirty = positionDirty || previousX != x || previousY != y;
            if (!draw()) return fail("无法提交原生面板");
            dirty = false;
            statusDirty = true;
            if (layoutChanged) ipc.send("layout", panel.expanded ? 1 : 0, panel.page);
            layoutChanged = false;
        }
        if (visibilityDirty) {
            fit();
            if (!composer.place(x, y, visible)) return fail("图层显隐失败");
        } else if (positionDirty) {
            fit();
            if (!composer.move(x, y)) return fail("图层位置更新失败");
        }
        positionDirty = visibilityDirty = false;
        if (statusDirty && !dragging) writeStatus();
        keepalive.poll(wakeApk);
        wakeApk = false;
        if (notifyVisibility && ipc.send("visibility", visible ? 1 : 0)) notifyVisibility = false;
    }
    composer.place(x, y, false);
    return 0;
}
