# FlagSecure Whitelist

纯 Zygisk 的 `FLAG_SECURE` 白名单模块：**只对 `whitelist.txt` 中列出的 App** 在其进程内清除窗口安全标志，让 root `screencap`、录屏等可以正常抓到内容。  
**不需要 LSPosed，不是 Xposed/LSPosed 模块。**

> 基于 [BhargavPalan/DisableFlagSecureZygisk](https://github.com/BhargavPalan/DisableFlagSecureZygisk) 改造，保留上游的 LSPlant/Dobby 注入框架，并把作用范围改成“用户可编辑的白名单 + 目标 App 进程内的窗口 hook”。

## 特性

- 白名单文件可随时编辑，无需重新打包或重启
- 只有白名单包会加载 LSPlant 和内嵌 dex；其他 App 不注入 hook
- 仅 hook App 进程，不 hook `system_server`
- 清除这些窗口安全入口：
  - `Window.setFlags` / `Window.addFlags`
  - `SurfaceView.setSecure`
  - `WindowManagerGlobal.addView` / `updateViewLayout`
  - 可用时也会尝试 `SurfaceControl.Transaction.setSecure`
- 适用于 KernelSU / Magisk / APatch 等带 Zygisk provider 的环境

## 已验证环境

- 一加 Ace 6（PLQ110）
- Android 17 / API 37 · ColorOS 17
- KernelSU
- Zygisk Next 1.5.3

验证结果：

- 一个设置 `FLAG_SECURE` 的测试 App：模块生效前窗口带 `SECURE`，`screencap` 为黑屏；生效后 `Window` flags 中不再有 `SECURE`，root `screencap` 抓到完整内容。
- `com.chaoxing.mobile` 进程日志确认白名单命中，4 组 hook 安装成功。
- 验证时 **LSPosed 已完全卸载**，无 `lspd` 进程。

## 安装

1. 下载 Release 中的 `FlagSecureWhitelist-v1.0.0.zip`
2. 在 KernelSU（或 Magisk / APatch）中刷入模块
3. 重启一次
4. 打开白名单里的 App 即可

要求：

- Android 12（API 31）及以上
- arm64-v8a
- 已安装并启用 Zygisk Next / ReZygisk 等 Zygisk provider

## 白名单配置

配置文件位于手机：

```text
/data/adb/modules/flagsecure_whitelist/whitelist.txt
```

格式：每行一个 Android 包名，`#` 开头是注释。

```text
# 一行一个包名
com.chaoxing.mobile
```

改完后，**强制停止 / 重新打开对应 App** 即可生效，不需要重启手机。  
也可以在 KernelSU 里点本模块的“操作”按钮，查看当前白名单和最近的 hook 日志。

常用命令：

```bash
# 查看当前配置
adb shell su -c 'cat /data/adb/modules/flagsecure_whitelist/whitelist.txt'

# 追加一个包
adb shell su -c 'echo com.example.app >> /data/adb/modules/flagsecure_whitelist/whitelist.txt'

# 查看 hook 日志
adb logcat -s FlagSecureWhitelist:V
```

## 原理

1. Zygisk 在 `preAppSpecialize` 阶段拿到即将启动的进程名。
2. Native 层通过 `getModuleDir()` 返回的目录 fd 读取 `whitelist.txt`。
3. 不在白名单的进程直接 `DLCLOSE_MODULE_LIBRARY`，不加载 LSPlant / dex。
4. 白名单进程加载 LSPlant，并执行内嵌的 Java hook dex。
5. Java 层在目标 App 进程内拦截 `Window.setFlags` 等入口，清掉 `FLAG_SECURE`。
6. 后续 `WindowManager` 创建的窗口 / Surface 不再带 secure 标志，root `screencap` 即可正常捕获。

之所以只对 App 进程做 hook：`FLAG_SECURE` 的判定在应用窗口和 `SurfaceFlinger` 的 secure 层上；早期测试发现只 hook `system_server` 的 `WindowState.isSecureLocked()`，系统截屏 App 可能生效，但 root `screencap` 仍会拿到黑屏。必须在目标 App 的窗口标志进入 `WindowManager` 之前清掉。

## 已知限制

- 仅测试了 arm64-v8a；模块包里只有 `arm64-v8a.so`
- Android 12+；目前只在 Android 17 / ColorOS 17 上实测
- 只处理白名单应用；不要往白名单里放银行、支付等不需要的 App
- 如果目标 App 通过其他 secure surface 机制自行创建安全层，本模块覆盖不到；当前 hook 范围见上
- 修改白名单后，已运行的进程需要重启才会重新走 hook
- 需要 root 和 Zygisk provider；不适用于纯 rootless 环境

## 构建

见 [BUILDING.md](BUILDING.md)。

## Credits / License

- 上游框架：[BhargavPalan/DisableFlagSecureZygisk](https://github.com/BhargavPalan/DisableFlagSecureZygisk)
- [LSPlant](https://github.com/LSPosed/LSPlant)
- [Dobby](https://github.com/jmpews/Dobby)
- LSPosed DexBuilder 等第三方组件

本项目沿用 GPL-3.0，详见 [LICENSE](LICENSE) 和上游仓库中的第三方许可。

> 为了尽量减少对上游 native 代码的改动，Java hook 类保留了上游包名 `io.github.lsposed.disableflagsecure`。这只是源码包名；构建产物是纯 Zygisk 模块，不是 LSPosed 模块，也不需要安装 LSPosed。
