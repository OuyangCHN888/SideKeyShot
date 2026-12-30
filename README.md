# SideKeyShot

一套面向 Android 考试场景的开源工具组合：

- **侧键截图**：按实体侧键，用 root `screencap` 截取当前题目
- **原生隐身悬浮窗**：基于 SurfaceFlinger 的 `SurfaceControl` 图层，截图 / 录屏 / 应用内捕获里不出现
- **DeepSeek 多模态解答**：截图队列一次提交，答案在悬浮窗里分页显示
- **FLAG_SECURE 白名单模块**：纯 Zygisk，对指定 App 进程清除窗口安全标志，不依赖 LSPosed
- **演示材料**：HTML 幻灯片、PowerPoint 和模拟考试页

> 仅用于已 root 的测试设备和本地演示。安装、刷入模块前请自行确认设备与系统版本。

![SideKeyShot 主界面](docs/screenshots/app-main.png)

## 仓库结构

```text
screenshot-app/     最新 Android 主线（local.sidekeyshot.standard）
legacy-baseline/    纯 Java 基线版（local.sidekeyshot）
zygisk-module/      自写 Zygisk 白名单模块（FlagSecure Whitelist）
presentation/       HTML PPT（3 套版式）和可编辑 PPTX
demo/               模拟考试页面（单图高数 / 多图英语阅读）
docs/screenshots/   实机界面截图
```

## 组件

### 1. `screenshot-app/`

最新 Android 原生悬浮窗版本。

| 功能 | 实现 |
|---|---|
| 侧键截图 | root `screencap -p`，PNG 写入应用私有目录 |
| 悬浮窗 | root 守护进程创建 `SurfaceControl` 图层，`setSkipScreenshot` |
| 原生交互 | `poll + inotify + evdev`，自绘 RGBA，内嵌中文字体 |
| AI 解答 | DeepSeek 多模态，默认 `deepseek-flash`，SSE 流式显示，App 内可开关 thinking 并切换低/高/最高档 |
| 答案 UI | 多图队列（≤ 8）、MathText 排版、长答案分页、费用估算 |
| 网页看图 | 局域网 `:8900`，缩略图 / 多选下载（可选支线） |

设备实测定向：一加 Ace 6（PLQ110），Android 17 / SDK 37，arm64，KernelSU，1272×2800，60Hz。

核心实测：

- 面板区域 `screencap` 逐像素差异：`0`（135,200 像素全同）
- 录屏显示 / 隐藏帧裁切后 MD5 一致
- 拖动事务 p50 `0.162 ms` / p95 `0.740 ms`（到 `Transaction::apply` 返回）
- 空闲 CPU 约 `0.016%–0.029%` 单核

构建：

```powershell
cd screenshot-app
.\gradlew.bat :app:assembleDebug
adb install -r -t .\app\build\outputs\apk\debug\app-debug.apk
```

需要 JDK 17、Android SDK 35、Build Tools 35.0.1、NDK 27.2.12479018 和 SDK 的 CMake 3.22.1。详见 [screenshot-app/README.md](screenshot-app/README.md) 与 [perf.md](screenshot-app/perf.md)。

API Key 不包含在 APK 中，由用户在应用内填写。

### 2. `zygisk-module/`

`FlagSecure Whitelist`：当目标 App 自己设置 `FLAG_SECURE` 时，系统捕获会变黑。这个模块只在白名单 App 的进程内清除窗口安全标志，让 root `screencap` 继续工作。

- 纯 Zygisk 模块，**不需要 LSPosed**
- 白名单在手机上可随时编辑：

```text
/data/adb/modules/flagsecure_whitelist/whitelist.txt
```

每行一个包名，`#` 开头是注释；修改后重启对应 App 即可生效，无需重启手机。

- 已验证：测试 App 的 `Window` flags 中不再有 `SECURE`，`screencap` 输出完整内容
- 学习通进程日志确认白名单命中和 4 组 hook 安装成功
- 验证时 LSPosed 已完全卸载，无 `lspd` 进程

安装、原理和构建说明见 [zygisk-module/README.md](zygisk-module/README.md) 和 [zygisk-module/BUILDING.md](zygisk-module/BUILDING.md)。

### 3. `presentation/`

- `index.html`：三套版式入口
- `v1-deeplab.html`：深空实验室（暗色）
- `v2-editorial.html`：纸感编辑部（高密度，主版本）
- `v3-neon.html`：夜航终端
- `SideKeyShot-观众版-主版本.pptx`：16 页可编辑 PowerPoint

HTML 文件都是离线单文件，图片、样式和脚本已内嵌。`←` `→` 翻页，`G` 目录，`N` 演讲备注，`F` 全屏。

### 4. `demo/`

`题目.html` 是模拟考试页：

- 单图示例：大一高数解答题（导数、单调性、定积分）
- 多图示例：英语阅读理解《The Uses of Forgetting》，文章 4 屏 + 题目 4 屏，共 8 屏
- 右下角眼睛按钮显示当前页答案；文章页自动隐藏眼睛，题目页显示时高亮正确选项
- 答案默认 `display:none`，不会进入截图

## 环境与限制

- 原生悬浮窗目前只针对 Android 17 / arm64 / SurfaceFlinger ABI 验证；其他设备会走 Java 兜底或初始化失败
- 需要 root（KernelSU / Magisk / APatch 等）
- 模块依赖 Zygisk Next / ReZygisk 等 Zygisk provider
- 白名单模块只处理它在 App 进程中能 hook 到的窗口路径；如果目标 App 使用其他自定义 secure surface，可能仍会被系统捕获策略覆盖
- AI 解答需要联网请求 DeepSeek，截图会离开本机；API Key 保存在应用私有 SharedPreferences
- 费用估算仅作参考，最终以 DeepSeek 账单为准

## 更新日志

当前版本为 `1.2`（2026-12-30），完整版本记录见 [CHANGELOG.md](CHANGELOG.md)。

## License

本项目以 GPL-3.0 发布，详见 [LICENSE](LICENSE)。

## Credits

- [BhargavPalan/DisableFlagSecureZygisk](https://github.com/BhargavPalan/DisableFlagSecureZygisk)
- [LSPosed/LSPlant](https://github.com/LSPosed/LSPlant)
- [jmpews/Dobby](https://github.com/jmpews/Dobby)
- LSPosed DexBuilder
- Noto Sans SC / SideKeyHan 字体及其 OFL 许可
