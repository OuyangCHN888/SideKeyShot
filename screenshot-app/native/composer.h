#pragma once

#include <android/native_window.h>
#include <cstdint>
#include <memory>

class Composer {
public:
    Composer();
    ~Composer();
    bool connect();
    bool configure(int width, int height, int x, int y);
    bool place(int x, int y, bool visible);
    bool move(int x, int y);
    bool lock(ANativeWindow_Buffer& buffer);
    bool post();

private:
    struct Platform;
    std::unique_ptr<Platform> platform;
};
