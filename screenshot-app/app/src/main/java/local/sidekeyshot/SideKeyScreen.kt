package local.sidekeyshot

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class ScreenData(
    val running: Boolean = false,
    val starting: Boolean = false,
    val solving: Boolean = false,
    val status: String = "截图服务已停止",
    val rootStatus: String = "待检查",
    val native: Boolean = false,
    val visible: Boolean = false,
    val count: Int = 0,
    val sent: Int = 0,
    val pending: Int = 0,
    val key: String = "侧键",
    val aiMode: Boolean = true,
    val singleImage: Boolean = false,
    val hasKey: Boolean = false,
    val model: String = "deepseek-flash",
    val webSearch: Boolean = false,
    val webSearchSupported: Boolean = true,
    val thinking: Boolean = false,
    val thinkingEffort: String = "high",
    val answer: String = "",
    val webRunning: Boolean = false,
    val addresses: List<String> = emptyList(),
    val overlayPermission: Boolean = false,
)

internal enum class Editable(val label: String) { ApiKey("DeepSeek API Key"), Model("解答模型"), Prompt("解答提示词") }
internal enum class Action {
    Root, OverlayPermission, ToggleCapture, Capture, ToggleOverlay, Learn, BindDefault, ClearBinding,
    ToggleMode, ToggleWebSearch, ToggleThinking, CycleThinkingEffort, Solve, CancelSolve, ClearPending, CopyAnswer, ClearCounts, ToggleWeb, RefreshWeb, CopyUrl, DeleteShots,
}

private val Brand = Color(0xFF0B6B5C)
private val Ink = Color(0xFF15221E)
private val Muted = Color(0xFF596760)
private val Lime = Color(0xFFC9F27A)
private val Line = Color(0xFFE8E4D9)
private val IconPaper = Color(0xFFE4F0EA)
private val IdlePaper = Color(0xFFECE9DF)
private val Green = Color(0xFF17794D)
private val GreenPaper = Color(0xFFDFF3E6)
private val Amber = Color(0xFF9A5B00)
private val AmberPaper = Color(0xFFFFEFD2)
private val Danger = Color(0xFFB3392B)
private val DangerPaper = Color(0xFFFBEAE7)
private val TouchTarget = 48.dp
private val ActionGap = 8.dp
private val palette = lightColorScheme(
    primary = Brand, onPrimary = Color.White,
    primaryContainer = GreenPaper, onPrimaryContainer = Ink,
    surface = Color.White, surfaceContainerHigh = Color.White,
    onSurface = Ink, onSurfaceVariant = Muted, outline = Line,
)
private val destinations = listOf(
    "截图" to R.drawable.sks_scan,
    "网页" to R.drawable.sks_globe,
    "悬浮窗预览" to R.drawable.sks_panel,
)

/** 三态运行状态：动效按它切换，避免 starting→running 在一帧里跳完。 */
private enum class RunPhase { Stopped, Starting, Running }

private val ScreenData.phase: RunPhase
    get() = when {
        running -> RunPhase.Running
        starting -> RunPhase.Starting
        else -> RunPhase.Stopped
    }

/** 统一节奏：退出比入场快，读数用同一条曲线，避免各控件各跳各的。 */
private const val MotionEnter = 260
private const val MotionExit = 150

private enum class BadgeTone { Neutral, Success, Warning }
private enum class ButtonStyle { Primary, Lime, Glass, Outline, Danger }
private enum class Confirmation(val title: String, val detail: String, val label: String, val action: Action) {
    Counts("清零统计？", "已截屏和已发送的计数将归零。", "清零", Action.ClearCounts),
    Round("清空本轮答题？", "待解答截图、当前答案和本轮费用记录将被清空。", "清空本轮", Action.ClearPending),
    WebImages("清空网页图片？", "这会删除当前应用保存的全部截图。", "清空图片", Action.DeleteShots),
}

@Composable
internal fun SideKeyScreen(data: ScreenData, action: (Action) -> Unit,
                           read: (Editable) -> String, save: (Editable, String) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(0) }
    var expandedPreview by rememberSaveable { mutableStateOf(false) }
    var edit by remember { mutableStateOf<Editable?>(null) }
    var answerOpen by remember { mutableStateOf(false) }
    var confirmation by rememberSaveable { mutableStateOf<Confirmation?>(null) }
    val paper = colorResource(R.color.side_key_background)
    val backdrop = rememberBarBackdrop()
    MaterialTheme(colorScheme = palette.copy(background = paper)) {
        Scaffold(
            containerColor = paper,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = { SideKeyHeader(data.running, data.starting, Modifier.frostedBar(backdrop, paper, top = true)) },
            bottomBar = { SideKeyNavigation(tab, Modifier.frostedBar(backdrop, paper, top = false)) { tab = it } },
        ) { insets ->
            val direction = LocalLayoutDirection.current
            Box(Modifier.fillMaxSize().captureBarBackdrop(backdrop).background(paper), contentAlignment = Alignment.TopCenter) {
                key(tab) {
                    Column(
                        Modifier.widthIn(max = 620.dp).fillMaxSize()
                            .padding(
                                start = insets.calculateStartPadding(direction),
                                end = insets.calculateEndPadding(direction),
                            )
                            .consumeWindowInsets(insets)
                            .verticalScroll(rememberScrollState())
                            .padding(
                                start = 16.dp,
                                top = insets.calculateTopPadding() + 6.dp,
                                end = 16.dp,
                                bottom = insets.calculateBottomPadding() + 18.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        when (tab) {
                            0 -> Capture(data, action, { edit = it }, { answerOpen = true }, { confirmation = it })
                            1 -> Web(data, action, { confirmation = Confirmation.WebImages })
                            else -> PanelPreview(expandedPreview) { expandedPreview = it }
                        }
                    }
                }
            }
        }
        edit?.let { setting ->
            var value by remember(setting) { mutableStateOf(read(setting)) }
            AlertDialog(
                onDismissRequest = { edit = null },
                title = { Text(setting.label) },
                text = {
                    OutlinedTextField(value, { value = it }, modifier = Modifier.fillMaxWidth(), singleLine = setting != Editable.Prompt,
                        label = { Text(if (setting == Editable.ApiKey) "API Key" else setting.label) },
                        visualTransformation = if (setting == Editable.ApiKey) PasswordVisualTransformation() else VisualTransformation.None)
                },
                confirmButton = { TextButton({ save(setting, value); edit = null }) { Text("保存") } },
                dismissButton = { TextButton({ edit = null }) { Text("取消") } },
            )
        }
        if (answerOpen) AlertDialog(
            onDismissRequest = { answerOpen = false }, title = { Text("最近答案") },
            text = { SelectionContainer { Text(data.answer, Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) } },
            confirmButton = { TextButton({ action(Action.CopyAnswer); answerOpen = false }) { Text("复制") } },
            dismissButton = { TextButton({ answerOpen = false }) { Text("关闭") } },
        )
        confirmation?.let { request ->
            AlertDialog(
                onDismissRequest = { confirmation = null }, title = { Text(request.title) },
                text = { Text(request.detail) },
                confirmButton = {
                    TextButton(
                        onClick = { confirmation = null; action(request.action) },
                        colors = ButtonDefaults.textButtonColors(contentColor = Danger),
                    ) { Text(request.label) }
                },
                dismissButton = { TextButton({ confirmation = null }) { Text("取消") } },
            )
        }
    }
}

@Composable
private fun SideKeyHeader(running: Boolean, starting: Boolean, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            // 固定标题覆盖滚动内容，拦住下方控件的触摸。
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .padding(start = 20.dp, top = 14.dp, end = 20.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("侧键截图", Modifier.weight(1f).semantics { heading() },
            color = Ink, fontWeight = FontWeight.Bold, fontSize = 24.sp)
        AnimatedContent(
            targetState = when {
                running -> RunPhase.Running
                starting -> RunPhase.Starting
                else -> RunPhase.Stopped
            },
            transitionSpec = {
                (fadeIn(tween(MotionEnter, easing = FastOutSlowInEasing)) + slideInVertically { it / 4 })
                    .togetherWith(fadeOut(tween(MotionExit)) + slideOutVertically { -it / 4 })
                    .using(SizeTransform(clip = false) { _, _ -> tween(MotionEnter, easing = FastOutSlowInEasing) })
            },
            label = "header-badge",
        ) { phase ->
            when (phase) {
                RunPhase.Running -> StatusBadge("运行中", BadgeTone.Success, dot = true)
                RunPhase.Starting -> StatusBadge("启动中", BadgeTone.Warning, dot = true)
                RunPhase.Stopped -> StatusBadge("已停止", dot = true)
            }
        }
    }
}

@Composable
private fun SideKeyNavigation(tab: Int, modifier: Modifier, selectTab: (Int) -> Unit) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(horizontal = 10.dp)
                .selectableGroup(),
        ) {
            destinations.forEachIndexed { index, (label, icon) ->
                val selected = tab == index
                val tint = if (selected) Brand else Muted
                Column(
                    Modifier.weight(1f)
                        .selectable(selected = selected, role = Role.Tab, onClick = { selectTab(index) })
                        .heightIn(min = TouchTarget)
                        .padding(vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Box(
                        Modifier.size(width = 58.dp, height = 30.dp)
                            .background(if (selected) Color(0xFFDCEEE6) else Color.Transparent, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { Glyph(icon, tint) }
                    Text(label, color = tint, fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun Capture(data: ScreenData, action: (Action) -> Unit, edit: (Editable) -> Unit,
                    answer: () -> Unit, confirm: (Confirmation) -> Unit) {
    StatusCard(data, action) { confirm(Confirmation.Counts) }
    // 服务起来后「本轮答题」卡片从下方展开，而不是整块突然出现。
    AnimatedVisibility(
        visible = data.aiMode && (data.running || data.answer.isNotBlank()),
        enter = expandVertically(expandFrom = Alignment.Top,
            animationSpec = tween(MotionEnter, easing = FastOutSlowInEasing)) +
            fadeIn(tween(MotionEnter, easing = FastOutSlowInEasing)),
        exit = shrinkVertically(shrinkTowards = Alignment.Top, animationSpec = tween(MotionExit)) +
            fadeOut(tween(MotionExit)),
    ) {
        AnswerRound(data, { action(Action.Solve) }, { action(Action.CancelSolve) }, answer, { edit(Editable.ApiKey) }) { confirm(Confirmation.Round) }
    }
    Section("设备与悬浮窗") {
        Setting(R.drawable.sks_shield, "Root 权限", data.rootStatus,
            if (data.rootStatus == "已授权") BadgeTone.Success else BadgeTone.Warning) { action(Action.Root) }
        Rule()
        Setting(R.drawable.sks_panel, "悬浮窗后端",
            if (!data.running) "待启动" else if (data.native) "原生" else "Java 兜底",
            if (data.running && data.native) BadgeTone.Success else BadgeTone.Neutral)
        Rule()
        Setting(R.drawable.sks_side, "触发键", data.key)
        Rule()
        FlowRow(
            Modifier.fillMaxWidth().padding(start = 56.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(ActionGap),
            verticalArrangement = Arrangement.spacedBy(ActionGap),
        ) {
            SmallControl("识别按键", data.running) { action(Action.Learn) }
            SmallControl("绑定侧键") { action(Action.BindDefault) }
            SmallControl("清除", danger = true) { action(Action.ClearBinding) }
        }
        Rule()
        ToggleSetting(R.drawable.sks_eye, "隐藏悬浮窗", checked = data.running && !data.visible, enabled = data.running) {
            action(Action.ToggleOverlay)
        }
        if (!data.overlayPermission) {
            Rule()
            Setting(R.drawable.sks_touch, "Java 兜底触摸权限", "去授权", BadgeTone.Warning) { action(Action.OverlayPermission) }
        }
    }
    Section("解答设置") {
        Setting(R.drawable.sks_spark, "解答方式", if (data.aiMode) "本机解答" else "发送到手机") { action(Action.ToggleMode) }
        Rule()
        ToggleSetting(
            R.drawable.sks_globe, "联网搜索",
            checked = data.webSearch,
            enabled = data.webSearch || (data.aiMode && data.webSearchSupported),
            detail = when {
                !data.aiMode -> "用于本机解答"
                !data.webSearchSupported -> "需要 DeepSeek 官方接口和 deepseek-flash 模型"
                else -> "由 DeepSeek 按需搜索，答案附上来源"
            },
        ) { action(Action.ToggleWebSearch) }
        Rule()
        ToggleSetting(
            R.drawable.sks_spark, "思考模式",
            checked = data.thinking,
            enabled = true,
            detail = if (data.thinking) "先推理再作答；响应更慢，输出 token 预算随等级提高"
            else "直接作答；开启后先推理，答案通常更稳",
        ) { action(Action.ToggleThinking) }
        if (data.thinking) {
            Rule()
            SettingRow(
                R.drawable.sks_spark, "思考等级",
                click = { action(Action.CycleThinkingEffort) },
                detail = "点击切换：低 → 高 → 最高（8K / 16K / 32K）",
            ) {
                StatusBadge(thinkingEffortLabel(data.thinkingEffort), BadgeTone.Neutral, arrow = true)
            }
        }
        Rule()
        Setting(R.drawable.sks_key, "DeepSeek API Key", if (data.hasKey) "已设置" else "未设置",
            if (data.hasKey) BadgeTone.Success else BadgeTone.Warning) { edit(Editable.ApiKey) }
        Rule()
        Setting(R.drawable.sks_cpu, "模型", data.model, mono = true) { edit(Editable.Model) }
        Rule()
        Setting(R.drawable.sks_text, "提示词", "编辑") { edit(Editable.Prompt) }
    }
}

@Composable
private fun StatusCard(data: ScreenData, action: (Action) -> Unit, resetCounts: () -> Unit) {
    val mode = when {
        !data.aiMode -> "发送到手机"
        data.singleImage -> "单图答题"
        else -> "多图答题"
    }
    val guide = when {
        data.key == "未绑定" -> "先绑定截图键，才能用按键截图。"
        !data.running -> "开启后可按${data.key}截图。"
        !data.aiMode -> "按${data.key}截图，图片可在网页查看。"
        data.singleImage -> "按${data.key}截一张图，立即交给 AI 解答。"
        else -> "按${data.key}累积截图，准备好后点解答。"
    }
    val capturing = data.running && data.status == "正在截图"
    val statusInRound = data.aiMode && data.running &&
        (capturing || data.status.startsWith("AI ") || data.status == "答案已生成")
    val status = data.status.takeUnless {
        statusInRound || it == "截图服务已停止" || it == "已停止" || it.startsWith("就绪，按键")
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).drawWithCache {
            val base = Brush.linearGradient(listOf(Color(0xFF124138), Color(0xFF0A2521)),
                end = Offset(size.width * 0.6f, size.height))
            val grid = Path()
            val step = 22.dp.toPx()
            var x = step
            while (x < size.width) {
                grid.moveTo(x, 0f)
                grid.lineTo(x, size.height)
                x += step
            }
            var y = step
            while (y < size.height) {
                grid.moveTo(0f, y)
                grid.lineTo(size.width, y)
                y += step
            }
            val gridColor = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.10f), Color.Transparent),
                endY = size.height * 0.75f)
            onDrawBehind {
                drawRect(base)
                drawPath(grid, gridColor, style = Stroke(width = 1.dp.toPx()))
            }
        }.padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val dot by animateColorAsState(
                    targetValue = if (data.running) Lime else Color(0xFF6E8C84),
                    animationSpec = tween(MotionEnter, easing = FastOutSlowInEasing),
                    label = "status-dot",
                )
                Box(Modifier.size(10.dp).background(dot, CircleShape))
                AnimatedContent(
                    targetState = data.phase,
                    transitionSpec = {
                        (fadeIn(tween(MotionEnter, easing = FastOutSlowInEasing)) + slideInVertically { it / 3 })
                            .togetherWith(fadeOut(tween(MotionExit)) + slideOutVertically { -it / 3 })
                    },
                    label = "status-title",
                ) { phase ->
                    Text(
                        when (phase) {
                            RunPhase.Running -> "截图服务运行中"
                            RunPhase.Starting -> "正在启动截图服务"
                            RunPhase.Stopped -> "截图服务已停止"
                        },
                        Modifier.semantics { heading() },
                        color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp,
                    )
                }
            }
            Text(status ?: guide, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = Color.White.copy(alpha = 0.82f), fontSize = 14.sp, lineHeight = 21.sp)
            Text(
                mode,
                Modifier.padding(top = 5.dp)
                    .background(Color.White.copy(alpha = 0.12f), CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                color = Lime, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Metric("已截屏", data.count, Modifier.weight(1f))
            Metric("已发送", data.sent, Modifier.weight(1f))
            if (data.aiMode) Metric("待解答", data.pending, Modifier.weight(1f))
            TextButton(
                onClick = resetCounts,
                modifier = Modifier.sizeIn(minWidth = TouchTarget, minHeight = TouchTarget),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            ) { Text("清零", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp) }
        }
        AnimatedContent(
            targetState = data.running,
            transitionSpec = {
                (
                    fadeIn(tween(MotionEnter, delayMillis = 40, easing = FastOutSlowInEasing)) +
                        scaleIn(initialScale = 0.94f, animationSpec = tween(MotionEnter, easing = FastOutSlowInEasing))
                    ).togetherWith(
                    fadeOut(tween(MotionExit, easing = FastOutSlowInEasing)) +
                        scaleOut(targetScale = 1.04f, animationSpec = tween(MotionExit))
                ).using(SizeTransform(clip = false) { _, _ -> tween(MotionEnter + 20, easing = FastOutSlowInEasing) })
            },
            label = "capture-actions",
        ) { running ->
            if (running) {
                PairedActions(
                    firstWeight = 1.4f,
                    first = { slot ->
                        Control(if (capturing) "正在截图…" else "立即截图",
                            { action(Action.Capture) }, slot, ButtonStyle.Lime,
                            enabled = !capturing, icon = R.drawable.sks_bolt)
                    },
                    second = { slot -> Control("停止截图", { action(Action.ToggleCapture) }, slot, ButtonStyle.Glass) },
                )
            } else {
                Control(if (data.starting) "开启中…" else "开启截图",
                    { action(Action.ToggleCapture) }, Modifier.fillMaxWidth(), ButtonStyle.Lime,
                    enabled = !data.starting)
            }
        }
    }
}

@Composable
private fun AnswerRound(data: ScreenData, solve: () -> Unit, cancelSolve: () -> Unit,
                        viewAnswer: () -> Unit, editApiKey: () -> Unit, clear: () -> Unit) {
    val solving = data.running && data.solving
    val capturing = data.running && data.status == "正在截图"
    val failed = data.running && data.status.startsWith("AI 失败")
    val pending = data.running && data.pending > 0
    val hasAnswer = data.answer.isNotBlank()
    val needsKey = data.running && !data.hasKey
    val title = when {
        solving && data.status.startsWith("AI 思考中") -> "AI 正在思考"
        solving && data.status.startsWith("AI 生成中") -> "AI 正在生成答案"
        solving -> "正在连接 DeepSeek"
        capturing -> "正在准备截图"
        failed -> "解答失败"
        pending -> "${data.pending} 张截图待解答"
        hasAnswer -> "答案已就绪"
        else -> "等待截图"
    }
    val detail = when {
        failed -> if (data.status.contains("Connection reset", ignoreCase = true)) {
            "连接中途断开。检查网络后可重试本轮截图。"
        } else {
            data.status.removePrefix("AI 失败").trimStart('：', ':', ' ')
        }
        solving && data.status.startsWith("AI 生成中") -> "答案会随生成逐段显示，可随时取消。"
        needsKey -> "请先填写 API Key，再提交截图解答。"
        else -> null
    }
    val viewIsPrimary = !solving && !pending && hasAnswer && !needsKey
    val inlineClear = data.running && !pending && !hasAnswer && !needsKey && !capturing && !solving &&
        LocalDensity.current.fontScale < 1.4f
    val clearButton: @Composable () -> Unit = {
        TextButton(
            onClick = clear,
            modifier = Modifier.heightIn(min = TouchTarget),
            colors = ButtonDefaults.textButtonColors(contentColor = Muted),
        ) { Text("清空本轮") }
    }
    Section("本轮答题") {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(ActionGap),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IconTile(R.drawable.sks_spark)
                Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                    Text(title, color = if (failed) Danger else Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    if (!detail.isNullOrBlank()) Text(detail, color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
                }
                if (inlineClear) clearButton()
            }
            when {
                solving -> {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = title },
                        color = Brand, trackColor = GreenPaper,
                    )
                    Control("取消解答", cancelSolve, Modifier.fillMaxWidth(), ButtonStyle.Outline)
                }
                capturing -> LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = title },
                    color = Brand, trackColor = GreenPaper,
                )
                needsKey -> Control("设置 API Key", editApiKey, Modifier.fillMaxWidth())
                pending -> Control(if (failed) "重试解答" else "解答 ${data.pending} 张", solve, Modifier.fillMaxWidth())
                viewIsPrimary -> Control("查看答案", viewAnswer, Modifier.fillMaxWidth())
            }
            if ((data.running && !inlineClear) || (hasAnswer && !viewIsPrimary)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ActionGap, Alignment.End)) {
                    if (hasAnswer && !viewIsPrimary) {
                        TextButton(viewAnswer, Modifier.heightIn(min = TouchTarget)) { Text("查看答案") }
                    }
                    if (data.running) {
                        clearButton()
                    }
                }
            }
        }
    }
}

@Composable
private fun Metric(label: String, count: Int, modifier: Modifier) {
    Column(modifier.clearAndSetSemantics { contentDescription = "$label $count 张" },
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        AnimatedContent(
            targetState = count,
            transitionSpec = {
                (
                    fadeIn(tween(MotionEnter, easing = FastOutSlowInEasing)) + slideInVertically { it / 2 }
                    ).togetherWith(
                    fadeOut(tween(MotionExit)) + slideOutVertically { -it / 2 }
                ).using(SizeTransform(clip = false) { _, _ -> tween(MotionEnter) })
            },
            label = "metric-$label",
        ) { value ->
            Text(value.toString(), color = Color.White, fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium, fontSize = 32.sp, lineHeight = 34.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(label, color = Color.White.copy(alpha = 0.68f), fontSize = 12.sp)
    }
}

@Composable
private fun Web(data: ScreenData, action: (Action) -> Unit, delete: () -> Unit) {
    val online = data.webRunning && data.addresses.isNotEmpty()
    val state = when {
        online -> "可访问"
        data.webRunning -> "等待网络"
        else -> "已停止"
    }
    val guidance = when {
        online -> "在同一局域网内，用电脑浏览器打开下方地址。"
        data.webRunning -> "连接 Wi-Fi 或开启热点后，点刷新地址。"
        else -> "开启网页后，就能在电脑浏览器查看截图。"
    }
    PaperCard {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconTile(R.drawable.sks_globe, large = true)
                Text("网页看图", Modifier.weight(1f).semantics { heading() },
                    color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                val tone = if (online) BadgeTone.Success else if (data.webRunning) BadgeTone.Warning else BadgeTone.Neutral
                StatusBadge(state, tone, dot = true)
            }
            Text(guidance, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = Muted, fontSize = 14.sp, lineHeight = 21.sp)
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .drawWithCache {
                        val border = if (online) Color(0xFFBFE0CC) else Color(0xFFCFCABB)
                        val stroke = Stroke(width = 1.dp.toPx(),
                            pathEffect = if (online) null else PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
                        val corner = CornerRadius(12.dp.toPx())
                        onDrawBehind {
                            drawRoundRect(if (online) Color(0xFFEAF7EF) else Color(0xFFF1EFE7), cornerRadius = corner)
                            drawRoundRect(border, cornerRadius = corner, style = stroke)
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (!online) {
                    Text(if (data.webRunning) "未检测到局域网地址" else "开启网页后显示地址",
                        color = Muted, fontSize = 14.sp, textAlign = TextAlign.Center)
                } else {
                    SelectionContainer {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            data.addresses.forEach { address ->
                                Text(address, color = if (online) Green else Muted, fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
            Control(if (data.webRunning) "停止网页" else "开启网页", { action(Action.ToggleWeb) },
                Modifier.fillMaxWidth(), if (data.webRunning) ButtonStyle.Outline else ButtonStyle.Primary)
            PairedActions(
                first = { Control("复制地址", { action(Action.CopyUrl) }, it, ButtonStyle.Outline, enabled = online) },
                second = { Control("刷新地址", { action(Action.RefreshWeb) }, it, ButtonStyle.Outline) },
            )
        }
    }
    Section("网页图片") {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("截屏后的图片可在网页查看", Modifier.fillMaxWidth().padding(vertical = 6.dp),
                color = Muted, fontSize = 13.sp, textAlign = TextAlign.Center)
            Control("清空网页图片", delete, Modifier.fillMaxWidth(), ButtonStyle.Danger)
        }
    }
}

@Composable
private fun PanelPreview(expanded: Boolean, onExpandedChange: (Boolean) -> Unit) {
    val image = remember(expanded) { OverlayBridge.preview(expanded).asImageBitmap() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("预览尺寸")
        Row(
            Modifier.fillMaxWidth().background(Color(0xFFE9E6DB), RoundedCornerShape(14.dp))
                .padding(4.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf("折叠", "展开").forEachIndexed { index, label ->
                val selected = expanded == (index == 1)
                Surface(
                    modifier = Modifier.weight(1f)
                        .selectable(selected, role = Role.Tab, onClick = { onExpandedChange(index == 1) }),
                    shape = RoundedCornerShape(11.dp),
                    color = if (selected) Color.White else Color.Transparent,
                    shadowElevation = if (selected) 1.dp else 0.dp,
                ) {
                    Box(Modifier.heightIn(min = TouchTarget), contentAlignment = Alignment.Center) {
                        Text(label, color = if (selected) Brand else Muted, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    }
                }
            }
        }
    }
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).drawWithCache {
            val mint = Brush.radialGradient(listOf(Color(0xFFCFE6DC), Color.Transparent),
                center = Offset(size.width * 0.20f, size.height * 0.15f), radius = size.width * 0.65f)
            val sand = Brush.radialGradient(listOf(Color(0xFFF1DDB8), Color.Transparent),
                center = Offset(size.width * 0.85f, size.height * 0.80f), radius = size.width * 0.67f)
            val step = 16.dp.toPx()
            onDrawBehind {
                drawRect(Color(0xFFE6E3D8))
                drawRect(mint)
                drawRect(sand)
                var x = step / 2f
                while (x < size.width) {
                    var y = step / 2f
                    while (y < size.height) {
                        drawCircle(Ink.copy(alpha = 0.15f), radius = 0.8.dp.toPx(), center = Offset(x, y))
                        y += step
                    }
                    x += step
                }
            }
        }.padding(horizontal = 14.dp, vertical = 18.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        val imageSize = if (expanded) {
            Modifier.fillMaxWidth().heightIn(max = 530.dp)
        } else {
            Modifier.width(262.dp).aspectRatio(image.width.toFloat() / image.height)
        }
        Image(image, if (expanded) "展开悬浮窗预览" else "折叠悬浮窗预览",
            imageSize,
            contentScale = ContentScale.Fit)
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        SectionTitle(title)
        PaperCard(content)
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(title, Modifier.padding(start = 4.dp, top = 3.dp).semantics { heading() }, color = Muted, fontSize = 14.sp,
        fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
}

@Composable
private fun PaperCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        color = Color.White, border = BorderStroke(1.dp, Line),
    ) { Column(content = content) }
}

@Composable
private fun Rule() { HorizontalDivider(color = Line) }

@Composable
private fun Setting(icon: Int, title: String, value: String, tone: BadgeTone = BadgeTone.Neutral,
                    mono: Boolean = false, click: (() -> Unit)? = null) {
    SettingRow(icon, title, click) { StatusBadge(value, tone, mono = mono, arrow = click != null) }
}

@Composable
private fun ToggleSetting(icon: Int, title: String, checked: Boolean, enabled: Boolean,
                          detail: String? = null, toggle: () -> Unit) {
    SettingRow(
        icon, title,
        modifier = Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = { toggle() }),
        detail = detail,
    ) {
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Brand, checkedThumbColor = Color.White,
                uncheckedTrackColor = IdlePaper, uncheckedThumbColor = Color.White,
                uncheckedBorderColor = Color(0xFFCFCBBE),
            ),
        )
    }
}

@Composable
private fun SettingRow(icon: Int, title: String, click: (() -> Unit)? = null,
                       modifier: Modifier = Modifier, detail: String? = null,
                       trailing: @Composable () -> Unit) {
    val interaction = if (click != null) Modifier.clickable(role = Role.Button, onClick = click) else Modifier
    Row(
        modifier.fillMaxWidth().then(interaction).heightIn(min = 62.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        IconTile(icon)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Ink)
            if (detail != null) Text(detail, fontSize = 12.sp, lineHeight = 17.sp, color = Muted)
        }
        trailing()
    }
}

@Composable
private fun StatusBadge(label: String, tone: BadgeTone = BadgeTone.Neutral, dot: Boolean = false,
                        mono: Boolean = false, arrow: Boolean = false) {
    val (fill, tint) = when (tone) {
        BadgeTone.Success -> GreenPaper to Green
        BadgeTone.Warning -> AmberPaper to Amber
        BadgeTone.Neutral -> IdlePaper to Muted
    }
    Row(
        Modifier.widthIn(max = 148.dp).background(fill, CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (dot) Box(Modifier.size(7.dp).background(if (tone == BadgeTone.Success) Green else Color(0xFF9AA59F), CircleShape))
        Text(label, color = tint, fontSize = 12.sp, fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (arrow) Glyph(R.drawable.sks_chevron, tint, Modifier.size(13.dp))
    }
}

@Composable
private fun IconTile(icon: Int, large: Boolean = false) {
    Box(
        Modifier.size(if (large) 44.dp else 36.dp).background(IconPaper, RoundedCornerShape(if (large) 14.dp else 11.dp)),
        contentAlignment = Alignment.Center,
    ) { Glyph(icon) }
}

@Composable
private fun Glyph(icon: Int, tint: Color = Brand, modifier: Modifier = Modifier.size(20.dp)) {
    Icon(painterResource(icon), contentDescription = null, modifier = modifier, tint = tint)
}

private fun thinkingEffortLabel(value: String): String = when (value) {
    "low" -> "低"
    "max" -> "最高"
    else -> "高"
}

@Composable
private fun SmallControl(label: String, enabled: Boolean = true, danger: Boolean = false, click: () -> Unit) {
    TextButton(
        onClick = click, enabled = enabled, modifier = Modifier.sizeIn(minHeight = TouchTarget, minWidth = TouchTarget),
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
        colors = ButtonDefaults.textButtonColors(
            containerColor = if (danger) DangerPaper else Color(0xFFEFF4F1),
            contentColor = if (danger) Danger else Brand, disabledContainerColor = Color(0xFFF5F5F1),
        ),
    ) { Text(label, fontSize = 13.sp, maxLines = 1) }
}

@Composable
private fun PairedActions(firstWeight: Float = 1f, first: @Composable (Modifier) -> Unit,
                          second: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 265.dp || LocalDensity.current.fontScale >= 1.4f) {
            Column(verticalArrangement = Arrangement.spacedBy(ActionGap)) {
                first(Modifier.fillMaxWidth())
                second(Modifier.fillMaxWidth())
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(ActionGap)) {
                first(Modifier.weight(firstWeight))
                second(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Control(label: String, click: () -> Unit, modifier: Modifier = Modifier,
                    style: ButtonStyle = ButtonStyle.Primary, enabled: Boolean = true, icon: Int? = null) {
    val (fill, tint, outline) = when (style) {
        ButtonStyle.Primary -> Triple(Brand, Color.White, null)
        ButtonStyle.Lime -> Triple(Lime, Color(0xFF10301A), null)
        ButtonStyle.Glass -> Triple(Color.White.copy(alpha = 0.10f), Color.White, Color.White.copy(alpha = 0.22f))
        ButtonStyle.Outline -> Triple(Color.White, Ink, Line)
        ButtonStyle.Danger -> Triple(Color.White, Danger, Color(0xFFF0CFCA))
    }
    Button(
        onClick = click, enabled = enabled, modifier = modifier.sizeIn(minHeight = TouchTarget, minWidth = TouchTarget),
        shape = RoundedCornerShape(14.dp),
        border = outline?.let { BorderStroke(1.dp, if (enabled) it else it.copy(alpha = 0.45f)) },
        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 6.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = fill, contentColor = tint,
            disabledContainerColor = if (style == ButtonStyle.Primary) Color(0xFFE4ECE7) else fill,
            disabledContentColor = Muted.copy(alpha = 0.70f),
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (icon != null) Glyph(icon, tint, Modifier.size(17.dp))
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        }
    }
}

@Preview(showBackground = true, locale = "zh-CN")
@Composable
private fun CapturePreview() {
    SideKeyScreen(ScreenData(running = true, native = true, visible = true, count = 12, sent = 4,
        pending = 2, hasKey = true, rootStatus = "已授权", status = "就绪，按键侧键"), {}, { "" }, { _, _ -> })
}

@Preview(showBackground = true, locale = "zh-CN")
@Composable
private fun OverlayPreview() {
    MaterialTheme(colorScheme = palette.copy(background = colorResource(R.color.side_key_background))) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { PanelPreview(false) {} }
    }
}
