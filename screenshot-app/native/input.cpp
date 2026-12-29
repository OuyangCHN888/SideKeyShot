#include "input.h"

#include <linux/input.h>
#include <sys/ioctl.h>
#include <unistd.h>
#include <fcntl.h>
#include <algorithm>
#include <string>

namespace {
// 三个目标键码。eventN 的编号由驱动 probe 顺序决定，每次开机都可能不同，
// 所以这里按 EVIOCGBIT 能力匹配设备，绝不写死节点号。
constexpr int kWanted[] = {BTN_TRIGGER_HAPPY32, KEY_VOLUMEDOWN, KEY_VOLUMEUP};
constexpr int kWantedCount = 3;

bool supportsKey(int fd, int code) {
    unsigned char bits[(KEY_CNT + 7) / 8] = {};
    if (ioctl(fd, EVIOCGBIT(EV_KEY, sizeof(bits)), bits) < 0) return false;
    if (code < 0 || code >= KEY_CNT) return false;
    return (bits[code / 8] >> (code % 8)) & 1u;
}

bool wanted(int code) {
    for (int i = 0; i < kWantedCount; ++i) {
        if (kWanted[i] == code) return true;
    }
    return false;
}
}

Input::~Input() {
    if (touchFd >= 0) close(touchFd);
    for (int i = 0; i < keyCount_; ++i) {
        if (keys[i] >= 0) close(keys[i]);
    }
}

bool Input::openDevices() {
    bool covered[kWantedCount] = {false, false, false};
    for (int i = 0; i < 32; ++i) {
        const std::string path = "/dev/input/event" + std::to_string(i);
        const int fd = open(path.c_str(), O_RDONLY | O_NONBLOCK | O_CLOEXEC);
        if (fd < 0) continue;

        // 触摸设备用多点坐标能力识别。
        if (touchFd < 0) {
            input_absinfo x{}, y{};
            if (ioctl(fd, EVIOCGABS(ABS_MT_POSITION_X), &x) == 0 &&
                ioctl(fd, EVIOCGABS(ABS_MT_POSITION_Y), &y) == 0 &&
                x.maximum > x.minimum && y.maximum > y.minimum) {
                touchFd = fd;
                minX = x.minimum;
                maxX = x.maximum;
                minY = y.minimum;
                maxY = y.maximum;
                syncAxes();
                continue;
            }
        }

        // 一台设备可以同时提供多个键，只在这台设备带来新键码时才保留它。
        bool adds = false;
        for (int k = 0; k < kWantedCount; ++k) {
            if (covered[k] || !supportsKey(fd, kWanted[k])) continue;
            covered[k] = true;
            adds = true;
        }
        if (!adds || keyCount_ >= kMaxKeys) {
            close(fd);
            continue;
        }
        keys[keyCount_++] = fd;
        if (!keyDevices_.empty()) keyDevices_ += ',';
        keyDevices_ += "event" + std::to_string(i);
    }
    return touchFd >= 0;
}

void Input::syncAxes() {
    input_absinfo selected{};
    if (ioctl(touchFd, EVIOCGABS(ABS_MT_SLOT), &selected) == 0) slot = selected.value;
    int x[] = {ABS_MT_POSITION_X, 0};
    int y[] = {ABS_MT_POSITION_Y, 0};
    hasX = ioctl(touchFd, EVIOCGMTSLOTS(sizeof(x)), x) == 0;
    hasY = ioctl(touchFd, EVIOCGMTSLOTS(sizeof(y)), y) == 0;
    if (hasX) rawX = x[1];
    if (hasY) rawY = y[1];
}

void Input::readEvents(int width, int height, const Touch& touch, const Key& key) {
    input_event event{};
    for (int i = 0; i < keyCount_; ++i) {
        while (keys[i] >= 0 && read(keys[i], &event, sizeof(event)) == sizeof(event)) {
            if (event.type == EV_KEY && event.value == 1 && wanted(event.code)) key(event.code);
        }
    }
    while (touchFd >= 0 && read(touchFd, &event, sizeof(event)) == sizeof(event)) {
        if (resyncPending) {
            if (event.type == EV_SYN && event.code == SYN_REPORT) {
                resyncPending = false;
                syncAxes();
            }
            continue;
        }
        if (event.type == EV_ABS) {
            if (event.code == ABS_MT_SLOT) slot = event.value;
            else if (slot == 0 && event.code == ABS_MT_TRACKING_ID) {
                primary = event.value >= 0;
                // Type B 触摸槽保留坐标，未变化的轴不会随新接触重复上报。
            } else if (slot == 0 && event.code == ABS_MT_POSITION_X) {
                rawX = event.value;
                hasX = true;
            } else if (slot == 0 && event.code == ABS_MT_POSITION_Y) {
                rawY = event.value;
                hasY = true;
            }
        } else if (event.type == EV_SYN && event.code == SYN_DROPPED) {
            primary = hasX = hasY = wasPrimary = false;
            resyncPending = true;
            touch(-1, -1, false, std::chrono::steady_clock::now());
        } else if (event.type == EV_SYN && event.code == SYN_REPORT && hasX && hasY && (primary || wasPrimary)) {
            const auto readAt = std::chrono::steady_clock::now();
            const int x = static_cast<int>(static_cast<int64_t>(std::clamp(rawX, minX, maxX) - minX) * width / (maxX - minX + 1));
            const int y = static_cast<int>(static_cast<int64_t>(std::clamp(rawY, minY, maxY) - minY) * height / (maxY - minY + 1));
            touch(x, y, primary, readAt);
            wasPrimary = primary;
        }
    }
}