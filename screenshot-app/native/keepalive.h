#pragma once

#include <chrono>
#include <string>

class ApkKeepalive {
public:
    ApkKeepalive(int pid, int uid);
    ~ApkKeepalive();
    void poll(bool urgent);

private:
    int processDir = -1;
    std::string group;
    std::chrono::steady_clock::time_point nextCheck;
};
