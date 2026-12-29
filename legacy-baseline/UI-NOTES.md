# SideKeyShot · UI 改版任务说明

阅读顺序：先看本文件，再看 `README.md`，最后看源码。

## 这是什么 App

一台 OnePlus/ColorOS（Android 17，KernelSU root）上的**侧键截图工具**：

- 按手机侧边键（`BTN_TRIGGER_HAPPY32`）→ root 执行 `screencap` 截屏
- 截图存到应用私有目录（**不写相册**，否则微信会弹截图分享浮层）
- 屏幕上有个**悬浮窗**显示已截屏/已发送数量，可拖动；该图层带 `setSkipScreenshot`，系统截屏/录屏/应用内截图都拍不到它
- 另一台手机连热点后，浏览器打开 `http://<手机IP>:8899/` 看图、多选、下载

## 你要做的事

重做 UI，分成三块，可以只做其中一部分：

1. **App 界面**（`MainActivity.java` + `Ui.java`）—— 主要目标
2. **悬浮窗面板**（`OverlayBridge.writePanel`，用 Canvas 画 520×210 位图）
3. **网页端**（`WebServer.PAGE` 里的 HTML/CSS/JS 字符串）

## 硬性约束（改坏了就编译不过 / 跑不起来）

- **纯 Java，零第三方依赖**。没有 Gradle、没有 AndroidX、没有 Kotlin。
- **只能用代码构建 UI**：不能加 `res/layout/*.xml`，因为没有 R 类。所有 View 用 `new TextView(this)` 这种写法，样式靠 `GradientDrawable` / `RippleDrawable` 等代码绘制。`Ui.java` 就是这套视觉的工厂类。
- 构建方式固定：`pwsh -File .\build.ps1`（javac → d8 → aapt2 → zipalign → apksigner）。改完必须能编过。
- `minSdk 30 / targetSdk 33`，compileSdk 35。
- 不要引入需要额外权限的控件（例如不要用 `SYSTEM_ALERT_WINDOW` 再做一层窗口，悬浮窗已经由 root 守护进程负责）。
- 中文界面，字号/间距以 560dpi 设备为准（1dp ≈ 3.5px）。

## 现有界面结构（供参考，可推翻重做）

`MainActivity` 用 `ScrollView + LinearLayout` 竖直排列：

```
[白色圆角卡片] 标题「侧键截图」+ 副标题 + 状态胶囊（● 运行中 / ● 已停止）
[分段控件] 截图 | 网页看图
截图页：
  卡片「服务」  状态文案 + 主按钮（开启/停止截图）+ root 状态 + 检查 root 按钮
  卡片「计数」  两个并排统计块（已截屏 / 已发送）+ 清除计数
  卡片「触发按键」 当前绑定 + 识别侧键 + 绑定/清除
  底部说明文字
网页页：
  卡片「网页看图」 地址（等宽蓝色）+ 开启/停止 + 复制/刷新地址
  卡片「清空」     清空网页图片（危险色按钮）
```

配色见 `Ui.java`：背景 `#F3F6FB`、卡片白、主色 `#2563EB`、成功绿 `#10B981`、危险红 `#E11D48`。

截图在 `screenshots/` 目录：`current-main.png`（截图页）、`current-web.png`（网页页）。

## 必须保留的行为（重构 UI 时不能丢）

- 状态胶囊要能反映运行中/已停止
- 「开启截图 / 停止截图」是主操作，必须显眼
- 已截屏 / 已发送两个数字要能一眼看到（悬浮窗里也要有）
- 「清空网页图片」是危险操作，要跟普通操作区分
- root 状态要能看到（未授权时给出提示文案）
- 所有现有功能入口都要保留：检查 root、识别侧键、绑定侧键、清除绑定、清除计数、开/关网页、复制网址、刷新地址

## 数据与状态来源

- `ShotService.instance`：单例服务，提供 `status()` / `isRunning()` / `learnKey()` / `setKey()` / `clearCounts()` / `refreshCounters()`
- `SharedPreferences("sidekeyshot")`：`captured`、`sent`、`keyName`、`overlay_x`、`overlay_y`
- `ShotService.stateListener`（Runnable）：服务状态变化时回调，`MainActivity` 用它刷新界面

## 交付方式

改完直接给出改动的 `.java` 文件即可，保持能通过 `build.ps1` 编译。

---

## 改版记录（v2 视觉）

- **App**：iOS 分组列表风格。深色渐变英雄卡片（状态胶囊 + 已截屏/已发送大数字 + 主按钮），其余入口收进分组列表行；
  顶部大标题，底部标签栏（Canvas 手绘图标）切换「截图 / 网页看图」；点击轻震、数字变化弹一下、页面切换依次淡入。
- **清空网页图片** 增加二次确认弹窗。
- **悬浮窗面板**：深色玻璃底，状态点带光晕，两个大数字（已截屏 / 已发送）+ 握把点。尺寸仍为 520×210。
- **网页端**：`web/index.html` 是可读源码，`WebServer.PAGE` 是它转义后的字符串常量（改页面请先改 HTML 再同步）。
  点按预览（左右滑动切换、下滑关闭），长按或「选择」进入多选，底部悬浮操作条；自动适配亮/暗色与桌面宽屏。
