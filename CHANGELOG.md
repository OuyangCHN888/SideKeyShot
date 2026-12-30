# 更新日志

本项目的版本记录采用 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 的结构，版本号与 Git 标签对应。

## [1.2.0] - 2026-12-30

对应标签：[v1.2.0](https://github.com/OuyangCHN888/SideKeyShot/releases/tag/v1.2.0)

### 新增

- DeepSeek 解答改为 SSE 流式输出，正文边生成边显示。
- 增加“思考中 / 生成中 / 请求中”状态，以及 App 内和悬浮窗内的取消解答操作。
- 流式过程中保留已生成的局部答案；清空、停止、关闭 AI 模式会取消当前请求。
- MathText 支持可选根次数、简写/混合分数、组合数、上划线、向量、帽符号、波浪号、点号、cases 环境等写法。
- 补齐 `\setminus`、`\land`、`\lor`、`\varnothing`、`\implies`、`\iff`、`\mathbb`、`\leqslant`、`\geqslant` 等常见集合与逻辑命令。
- 未识别的 LaTeX 命令会保留命令名，不再静默删除。
- 增加 MathText JUnit 单元测试，覆盖根式、分数、组合数、逻辑与集合命令、cases、未知命令等场景。

### 修复

- 修复悬浮窗在流式输出时每增加一行就重建图层造成的画面闪烁。
- 悬浮窗图层容量固定为一页，可见面板仍随内容自动变长。
- 生成过程中固定显示第 1 页；生成结束后可以正常翻页。
- 修复原生与 Java 兜底在答案高度增长时反复重建图层的问题。
- 首次截图之后新拍的图片在解答完成时继续保留在队列中。

### 验证

- `:app:assembleDebug` 构建通过。
- MathText 单元测试 8 组通过。
- 真机验证：可见高度从 504 → 776 → 1184 增长时，图层容量保持 520 × 1184，`renders` 随内容增加而图层尺寸保持不变。
- 真机验证：流式取消调用立即返回，已完成内容可通过“取消解答”保留。

## [1.1.0] - 2026-12-29

对应标签：[v1.1.0](https://github.com/OuyangCHN888/SideKeyShot/releases/tag/v1.1.0)

### 新增

- 增加 thinking 开关与低 / 高 / 最高三档思考强度。
- 增加第二套字体子集，用于补全 Unicode 上下标和修饰字母。
- 扩充 MathText 对 LaTeX 符号、上下标、矩阵、cases、环境和根式的支持。

### 修复

- 修复答案在 Activity 中被重复排版、导致集合花括号被误删的问题。
- 修复数学命令被短命令前缀截断的问题。
- 将应用版本提升到 1.1（versionCode 2）。

## [1.0.0] - 2026-12-29

初始开源发布基础版本。

### 包含

- Android 侧键截图、root `screencap` 与原生 `SurfaceControl` 悬浮窗。
- DeepSeek 多模态解答、多图队列、答案分页和费用估算。
- 局域网网页看图与缩略图下载。
- Zygisk FLAG_SECURE 白名单模块。
- 模拟考试页面、演示截图和展示材料。
