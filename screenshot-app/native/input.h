#pragma once

#include <chrono>
#include <functional>
#include <string>

class Input {
public:
    using Touch = std::function<void(int, int, bool, std::chrono::steady_clock::time_point)>;
    using Key = std::function<void(int)>;

    ~Input();
    bool openDevices();
    int touchDescriptor() const { return touchFd; }
    int keyCount() const { return keyCount_; }
    int keyDescriptor(int index) const { return index >= 0 && index < keyCount_ ? keys[index] : -1; }
    const std::string& keyDevices() const { return keyDevices_; }
    void readEvents(int screenWidth, int screenHeight, const Touch& touch, const Key& key);

private:
    // 最多三台按键设备：侧键、音量减、音量加各一台。节点号按能力匹配得到。
    static constexpr int kMaxKeys = 3;
    int touchFd = -1;
    int keys[kMaxKeys] = {-1, -1, -1};
    int keyCount_ = 0;
    std::string keyDevices_;
    int minX = 0, maxX = 0, minY = 0, maxY = 0;
    int slot = 0, rawX = 0, rawY = 0;
    bool primary = false;
    bool wasPrimary = false;
    bool hasX = false, hasY = false;
    bool resyncPending = false;
    void syncAxes();
};