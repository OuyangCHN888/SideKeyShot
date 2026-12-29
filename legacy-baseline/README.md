# SideKeyShot 基线版（纯 Java）

> 旧版纯 Java 基线，保留用于对照和兼容性回退；当前主线在仓库根目录的 `screenshot-app/`。

SideKeyShot 在已 root 的 Android 手机上监听侧键，把截图保存到应用私有目录。可在本机将截图交给 DeepSeek 解答，也可在同一局域网内通过浏览器查看和下载截图。

## 安装与启动

```powershell
adb install -r -t .\SideKeyShot.apk
adb shell am start -n local.sidekeyshot/.MainActivity
```

1. 在应用里点「检查 root」，按需在 KernelSU 和 Android 设置里授权 root 与悬浮窗。
2. 点「开启截图」，按侧键或悬浮窗上的「截图」。默认绑定 `BTN_TRIGGER_HAPPY32`，可以在「触发按键」里重新绑定。
3. 可拖动悬浮窗，点右上角三色圆点展开或收起。展开时面板会避开系统栏和屏幕缺口，收起后回到上次拖动的位置。音量加键显示面板，音量减键隐藏面板。

截图路径为 `/sdcard/Android/data/local.sidekeyshot/files/shots/shot-<ts>.png`。应用将新截图保存在私有目录，避免触发相册的截图共享提示。

## 本机解答

在「解答方式」选择「本机解答」，并填写 DeepSeek API Key。截图会积累到内存队列（最多 8 张），点面板上的「解答」才会把当前批次发给服务。面板上的「清空」会清除待解答队列和当前答案，已保存的截图仍可从网页查看。

长答案会自动分页。点面板底部的 `<` 或 `>` 翻页，右侧显示「当前页/总页数」。应用里的「查看答案」可复制完整文本。

面板顶部显示「本轮约 ¥…」。开启截图服务或点「清空」后开始新一轮。应用按 DeepSeek 返回的缓存命中、未命中和输出 Token 数累计人民币估算，使用当前内置的峰谷价和 2026–2027 年放假日期。自定义接口或缺少用量的请求标为未计入。实际扣费以 DeepSeek 账单为准。[API 用量字段](https://api-docs.deepseek.com/zh-cn/api/create-chat-completion/) · [官方模型价格](https://api-docs.deepseek.com/zh-cn/quick_start/pricing/)

## 发送到手机

在「解答方式」选择「发送到手机」，切到「网页看图」，点「开启网页」。另一台设备连接同一 Wi-Fi 或手机热点，在浏览器打开应用显示的地址（端口 `8899`）。

- 网页约每 2 秒刷新一次缩略图列表，支持预览、多选和下载。
- 「已发送」按打开过的原图去重计数。网页无需登录，局域网上能访问此端口的用户都可浏览。
- 「清空网页图片」会删除已保存的截图，并尝试清理旧版本留在相册中的截图。

## 构建

```powershell
pwsh -NoProfile -File .\build.ps1
```

默认从 `$env:TEMP\SideKeyShot-toolchain` 查找已准备的工具链。若缓存位于其他位置，可传入 `-Toolchain <目录>`。脚本使用 Android SDK 35 的 `android.jar`、Build Tools 35.0.1 和 PATH 中的 JDK，并将签名 APK 输出为 `SideKeyShot.apk`。覆盖安装时沿用原有签名文件。

项目使用纯 Java，minSdk 30、targetSdk 33，界面以代码构建。悬浮窗显示层由 root 守护进程通过 `SurfaceControl` 管理，透明触摸层负责拖动和按钮操作。已在一加 Ace 6（PLQ110）上确认 `screencap` 可截取 Edge 页面，截图中没有悬浮窗。

更多维护信息见 [HANDOFF.md](HANDOFF.md)。
