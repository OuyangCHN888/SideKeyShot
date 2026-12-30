# SideKeyShot 原生悬浮窗版

当前主线版本，应用 ID 为 `local.sidekeyshot.standard`，网页端口为 8900。  
本目录是完整的 Android 工程：Compose 界面、业务层、DeepSeek 请求、网页看图，以及 root 原生 SurfaceFlinger 悬浮窗。悬浮窗源码在 `native/`，由 Gradle 构建时自动编译并打包为 `assets/arm64-v8a/ovl`。

## 构建与安装

需要 JDK 17、Android SDK 35、Build Tools 35.0.1、NDK 27.2.12479018 和 SDK 的 CMake 3.22.1。Gradle Wrapper 使用 8.11.1。

```powershell
.\gradlew.bat :app:assembleDebug
adb install -r -t .\app\build\outputs\apk\debug\app-debug.apk
```

在 KernelSU 或 Magisk 中给「侧键截图新版」授予 root 权限，在应用中点「开启截图」，然后查看「悬浮窗后端」。目前原生 SurfaceFlinger ABI 和触摸映射在一加 Ace 6 PLQ110、Android 17 / SDK 37、arm64 竖屏上验证。

## 架构

```mermaid
flowchart LR
    E["触屏与物理键（evdev）"] --> N["root ovl（poll）"]
    F["控制文件（inotify）"] --> N
    A["APK 配置、截屏、解答"] <-->|"JSON 行：内容与动作"| N
    N --> R["中文字体与像素绘制"]
    R --> B["ANativeWindow 缓冲区 / BLAST"]
    N --> T["可复用的 C++ Transaction"]
    B --> S["SurfaceFlinger"]
    T --> S
```

- `input.cpp` 每个 `SYN_REPORT` 合并一组坐标。拖动只调用 `setPosition` 和异步 `apply`。显隐、重建图层和内容变化分别处理。200 ms 的 `poll` 超时提供退出和已有 APK 保活检查的唤醒，触摸、按键与文件读取由 fd 事件触发。
- Android 输入系统仍会把触摸派发给下层窗口，原生端同时使用 evdev 坐标处理面板。
- `render.cpp` 在锁定的 RGBA 缓冲区内按像素步长自绘。按键区域、展开与收起、换行、分页和页码由原生端维护。展开态宽为屏宽的 2/3，高为屏高的 4/5。字形来自内嵌的 Noto Sans SC 子集，共 6,763 个汉字以及拉丁字符和符号；主字体缺少的 Unicode 上下标由第二个 Noto Sans 子集补字。两个字体都缺少的字符才显示为方框。
- `composer.cpp` 使用 `dlopen` 和 `dlsym` 探测私有 C++ 接口，在当前设备验证过的 ABI 上构造和复用一个 `Transaction`。图层 Z 序为 `0x7FFFFFF`，设置可信覆盖层与 `eLayerSkipScreenshot`。实测系统库提供 `setFlags`，使用其 `0x40` 位。 [AOSP LayerState.h](https://android.googlesource.com/platform/frameworks/native/+/76101a278419ed07e1f7e111137f01de062d34f3/libs/gui/include/gui/LayerState.h)
- APK 通过 stdin/stdout 交换 JSON，并继续负责截屏队列、DeepSeek SSE 流式请求及取消、MathText 和模式设置。旧 Java 反射后端与内置预览仍使用原来的绘制逻辑。原生初始化或提交失败时由 APK 启用 Java 后端，其透明触摸层需要已有的系统悬浮窗授权。
- 音量减隐藏，音量加显示。APK 启动时，守护进程保留原有的按需解冻机制。Shell 独立运行时，绘制、翻页、拖动和显隐由守护进程处理。截图、解答、清空按钮输出动作事件，业务需由 APK 处理。

## 独立启动

```powershell
adb push .\app\build\generated\overlay-assets\arm64-v8a\ovl /data/local/tmp/ovl-test.bin
adb shell "su -c 'chmod 700 /data/local/tmp/ovl-test.bin && exec /data/local/tmp/ovl-test.bin --dir /data/local/tmp/ovl-test --socket /data/local/tmp/ovl-test/ovl.sock --w 520 --h 420 --x 100 --y 1400'"
```

字体和绘图代码已编入守护进程。单独使用 shell 时，运行目录默认是 `/data/local/tmp/ovl`，诊断状态为 `status.json`。示例选用独立目录，可在保留 APK 实例的情况下验证。运行时向 socket 或 stdin 发一行 UTF-8 JSON。Socket 权限为 root 专用。

```json
{"cmd":"content","status":"就绪","pending":2,"answer":"第一步：计算 2²。\n答案：4。","cost":"本轮约 ¥0.00","ai":true}
```

控制命令包括 `move`（参数 `x` 和 `y`）、`show`、`hide`、`stop`。也可向运行目录的 `visible` 写入 `0` 或 `1`。`--licenses` 显示随二进制嵌入的第三方许可，原始来源与版本见 [第三方依赖](native/third_party/README.md)。

## 验证

```powershell
.\verify.ps1
.\verify.ps1 -Replay .\app\build\replay -Record
```

第一条在系统设置静态页面验证独立启动、空闲 CPU、截图逐像素对比及退出清理。第二条加上拖动回放和本地录屏。先用下方命令编译回放工具。它向 Ace 6 的触摸设备发送固定轨迹，测试时请保持屏幕解锁、竖屏。

```powershell
$clang = "$env:ANDROID_SDK_ROOT\ndk\27.2.12479018\toolchains\llvm\prebuilt\windows-x86_64\bin\clang.exe"
& $clang --target=aarch64-linux-android30 -O2 .\tools\replay.c -o .\app\build\replay
```

详细设备、步骤和数据见 [perf.md](perf.md)。
