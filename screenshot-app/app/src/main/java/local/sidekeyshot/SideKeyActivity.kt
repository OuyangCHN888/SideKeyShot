package local.sidekeyshot

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.IOException

class SideKeyActivity : ComponentActivity() {
    private lateinit var prefs: SharedPreferences
    private var data by mutableStateOf(ScreenData())
    private var web: WebServer? = null
    private var rootStatus = "待检查"
    private val listener = Runnable { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val transparentBar = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = transparentBar, navigationBarStyle = transparentBar)
        window.isNavigationBarContrastEnforced = false
        prefs = getSharedPreferences(ShotService.PREFS, MODE_PRIVATE)
        setContent { SideKeyScreen(data, ::perform, ::getSetting, ::setSetting) }
    }

    override fun onResume() {
        super.onResume()
        ShotService.stateListener = listener
        refresh()
    }

    override fun onPause() {
        if (ShotService.stateListener === listener) ShotService.stateListener = null
        super.onPause()
    }

    override fun onDestroy() {
        web?.close()
        super.onDestroy()
    }

    private fun refresh() {
        val service = ShotService.instance
        val addresses = WebServer.endpoints().map { (_, address) -> WebServer.describe(address) }
        data = ScreenData(
            running = service?.isRunning() ?: false,
            starting = service?.isStarting() ?: false,
            solving = service?.isSolving() ?: false,
            status = service?.status() ?: "截图服务已停止",
            rootStatus = if (service?.isRunning() == true) "已授权" else rootStatus,
            native = OverlayBridge.usingNative(),
            visible = service?.isOverlayVisible() ?: false,
            count = prefs.getInt("captured", 0),
            sent = prefs.getInt("sent", 0),
            pending = service?.pendingCount() ?: 0,
            key = ShotService.keyName(ShotService.boundKey(prefs)),
            aiMode = prefs.getBoolean("ai_mode", true),
            singleImage = ShotService.singleImageMode(prefs),
            hasKey = getSetting(Editable.ApiKey).isNotEmpty(),
            model = getSetting(Editable.Model),
            webSearch = prefs.getBoolean(AiSolver.WEB_SEARCH_SETTING, false),
            webSearchSupported = AiSolver.supportsWebSearch(prefs),
            thinking = prefs.getBoolean(AiSolver.THINKING_SETTING, false),
            thinkingEffort = AiSolver.normalizeThinkingEffort(
                prefs.getString(AiSolver.THINKING_EFFORT_SETTING, AiSolver.THINKING_HIGH).orEmpty()),
            // ShotService 已经完成排版；流式阶段优先读取服务中的实时文本。
            answer = service?.currentAnswer() ?: prefs.getString("answer", "").orEmpty(),
            webRunning = web != null,
            addresses = addresses,
            overlayPermission = Settings.canDrawOverlays(this),
        )
    }

    private fun getSetting(setting: Editable): String = when (setting) {
        Editable.ApiKey -> prefs.getString("ai_key", "").orEmpty()
        Editable.Model -> prefs.getString("ai_model", AiSolver.DEFAULT_MODEL).orEmpty()
        Editable.Prompt -> prefs.getString("ai_prompt", AiSolver.DEFAULT_PROMPT).orEmpty()
    }

    private fun setSetting(setting: Editable, value: String) {
        val cleaned = value.trim()
        prefs.edit().apply {
            when (setting) {
                Editable.ApiKey -> putString("ai_key", cleaned)
                Editable.Model -> putString("ai_model", cleaned.ifEmpty { AiSolver.DEFAULT_MODEL })
                Editable.Prompt -> putString("ai_prompt", cleaned.ifEmpty { AiSolver.DEFAULT_PROMPT })
            }
        }.apply()
        refresh()
    }

    private fun perform(action: Action) {
        val service = ShotService.instance
        when (action) {
            Action.Root -> checkRoot()
            Action.OverlayPermission -> startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            Action.ToggleCapture -> {
                val intent = Intent(this, ShotService::class.java)
                if (data.running) startService(intent.setAction(ShotService.ACTION_STOP))
                else {
                    startForegroundService(intent.setAction(ShotService.ACTION_START))
                    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                    }
                }
            }
            Action.Capture -> if (data.running) {
                startService(Intent(this, ShotService::class.java).setAction(ShotService.ACTION_CAPTURE))
            }
            Action.ToggleOverlay -> service?.setOverlayVisible(!data.visible)
            Action.Learn -> service?.learnKey()
            Action.BindDefault -> bind(ShotService.DEFAULT_KEY)
            Action.ClearBinding -> bind("")
            Action.ToggleMode -> if (service != null) service.setAiMode(!data.aiMode)
                else prefs.edit().putBoolean("ai_mode", !data.aiMode).apply()
            Action.ToggleWebSearch -> if (data.webSearch || (data.aiMode && data.webSearchSupported)) {
                prefs.edit().putBoolean(AiSolver.WEB_SEARCH_SETTING, !data.webSearch).apply()
            }
            Action.ToggleThinking -> prefs.edit()
                .putBoolean(AiSolver.THINKING_SETTING, !data.thinking).apply()
            Action.CycleThinkingEffort -> prefs.edit()
                .putString(AiSolver.THINKING_EFFORT_SETTING,
                    AiSolver.nextThinkingEffort(data.thinkingEffort)).apply()
            Action.Solve -> service?.solvePending()
            Action.CancelSolve -> service?.cancelSolve()
            Action.ClearPending -> service?.clearPending()
            Action.CopyAnswer -> copy("答案", data.answer)
            Action.ClearCounts -> if (service != null) service.clearCounts()
                else prefs.edit().putInt("captured", 0).putInt("sent", 0).apply()
            Action.ToggleWeb -> toggleWeb()
            Action.RefreshWeb -> Unit
            Action.CopyUrl -> data.addresses.firstOrNull()?.let { copy("网页地址", it) }
            Action.DeleteShots -> Thread({
                val removed = WebServer.clearFolder(this)
                runOnUiThread {
                    if (!isDestroyed) {
                        ShotService.instance?.refreshCounters()
                        toast("已删除 $removed 张截图")
                        refresh()
                    }
                }
            }, "sks-standard-clear").start()
        }
        refresh()
    }

    private fun bind(key: String) {
        val service = ShotService.instance
        if (service != null) service.setKey(key) else prefs.edit().putString("keyName", key).apply()
    }

    private fun checkRoot() {
        rootStatus = "检查中…"
        Thread({
            RootShell.invalidate()
            val rooted = RootShell.available()
            runOnUiThread {
                if (!isDestroyed) {
                    rootStatus = if (rooted) "已授权" else "请在 KernelSU 或 Magisk 授权"
                    refresh()
                }
            }
        }, "sks-standard-root").start()
    }

    private fun toggleWeb() {
        val old = web
        if (old != null) {
            old.close()
            web = null
            return
        }
        val next = WebServer(this)
        try {
            next.start()
            web = next
        } catch (_: IOException) {
            next.close()
            toast("端口 ${WebServer.PORT} 当前不可用")
        }
    }

    private fun copy(label: String, text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
        toast("已复制")
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
