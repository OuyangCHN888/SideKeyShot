package local.sidekeyshot;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** root 截图服务：侧键监听 + 截屏；悬浮窗与网页由它带起来。 */
public final class ShotService extends Service {
    static final String PREFS = "sidekeyshot";
    /** 一加 Ace 6 侧边键：/dev/input/event0 gpio-keys，keycode 735。 */
    static final String DEFAULT_KEY = "BTN_TRIGGER_HAPPY32";
    private static final String LEGACY_VOLUME = "KEY_VOLUMEDOWN";

    static final String ACTION_START = "local.sidekeyshot.START";
    static final String ACTION_STOP = "local.sidekeyshot.STOP";
    static final String ACTION_CAPTURE = "local.sidekeyshot.CAPTURE";

    private static final int NOTIFICATION_ID = 1001;
    private static final String CHANNEL = "capture";

    static volatile ShotService instance;
    static volatile Runnable stateListener;

    private final Handler main = new Handler(Looper.getMainLooper());
    private ExecutorService worker;
    private SharedPreferences settings;
    private KeyWatcher keys;
    private TouchLayer touch;
    private volatile boolean overlayVisible = true;
    private final java.util.List<byte[]> pending = new java.util.ArrayList<>();
    private OverlayBridge.Panel panel = new OverlayBridge.Panel(OverlayBridge.PANEL_WIDTH, 260, 0, 0);
    private String panelAnswer = "";
    private DeepSeekCost.Round roundCost = new DeepSeekCost.Round();
    private volatile boolean expanded;
    private volatile int solveGeneration;
    private volatile boolean busy;
    private volatile boolean learning;
    private volatile boolean running;
    private volatile boolean starting;
    private volatile String status = "已停止";

    private final Runnable learningTimeout = () -> {
        if (!learning) return;
        learning = false;
        status = "未收到按键，请重试或点「绑定侧键」";
        changed();
    };

    @Override public void onCreate() {
        super.onCreate();
        settings = getSharedPreferences(PREFS, MODE_PRIVATE);
        worker = Executors.newSingleThreadExecutor();
        instance = this;
        startForeground(NOTIFICATION_ID, notification());
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            shutdown();
        } else if (ACTION_CAPTURE.equals(action)) {
            main.post(this::capture);
        } else {
            startCapture();
        }
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        stopCapture();
        worker.shutdown();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    private Notification notification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(CHANNEL, "截图服务",
                NotificationManager.IMPORTANCE_MIN);
        channel.setShowBadge(false);
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.enableLights(false);
        manager.createNotificationChannel(channel);

        Intent capture = new Intent(this, ShotService.class).setAction(ACTION_CAPTURE);
        Intent stop = new Intent(this, ShotService.class).setAction(ACTION_STOP);
        android.graphics.drawable.Icon icon =
                android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_menu_camera);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("已截屏 " + settings.getInt("captured", 0) + " 张")
                .setContentText(status)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(icon, "截图",
                        PendingIntent.getService(this, 1, capture, PendingIntent.FLAG_IMMUTABLE)).build())
                .addAction(new Notification.Action.Builder(icon, "停止",
                        PendingIntent.getService(this, 2, stop, PendingIntent.FLAG_IMMUTABLE)).build())
                .build();
    }

    private void refreshNotification() {
        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification());
    }

    void startCapture() {
        if (running || starting) return;
        starting = true;
        status = "正在检查 root";
        changed();
        new Thread(() -> {
            boolean rooted = RootShell.available();
            if (rooted) OverlayBridge.ensure(this);
            main.post(() -> {
                starting = false;
                if (!rooted) {
                    status = "未获取 root 权限";
                    changed();
                    return;
                }
                begin();
            });
        }, "SideKeyShot-root").start();
    }

    private void begin() {
        if (running) return;
        roundCost = new DeepSeekCost.Round();
        keys = new KeyWatcher(this::onKey);
        keys.start();
        overlayVisible = true;
        OverlayBridge.setVisible(this, true);
        attachTouchLayer();
        running = true;
        status = "就绪，按键 " + keyName(boundKey(settings));
        changed();
    }

    /** 透明窗口当拖动把手：屏幕上和截图里都看不见，但能接收手指。 */
    private void attachTouchLayer() {
        int x = settings.getInt("overlay_x", -1);
        int y = settings.getInt("overlay_y", -1);
        if (x < 0 || y < 0) {
            android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
            getSystemService(android.view.WindowManager.class).getDefaultDisplay().getRealMetrics(metrics);
            x = Math.max(0, metrics.widthPixels - OverlayDaemon.WIDTH - 40);
            y = Math.max(0, Math.round(240 * metrics.density / 3f));
        }
        try {
            touch = TouchLayer.create(this, x, y, panel.width, panel.height,
                    new TouchLayer.Mover() {
                @Override public void onMove(int px, int py) {
                    OverlayBridge.move(ShotService.this, px, py);
                }

                @Override public void onDone(int px, int py) {
                    settings.edit().putInt("overlay_x", px).putInt("overlay_y", py).apply();
                }

                @Override public void onTap(int px, int py) {
                    handlePanelTap(px, py);
                }
            });
        } catch (RuntimeException error) {
            touch = null;
            return;
        }
        OverlayBridge.move(this, x, y);
    }

    void stopCapture() {
        running = false;
        starting = false;
        learning = false;
        main.removeCallbacks(learningTimeout);
        if (keys != null) {
            keys.close();
            keys = null;
        }
        if (touch != null) {
            touch.close();
            touch = null;
        }
        OverlayBridge.stop();
        status = "已停止";
        changed();
    }

    void shutdown() {
        stopCapture();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    void learnKey() {
        if (!running) return;
        learning = true;
        status = "请在 10 秒内按一下要绑定的按键";
        main.removeCallbacks(learningTimeout);
        main.postDelayed(learningTimeout, 10_000);
        changed();
    }

    void setKey(String name) {
        learning = false;
        main.removeCallbacks(learningTimeout);
        settings.edit().putString("keyName", name).apply();
        status = name.isEmpty() ? "已清除按键" : "已绑定 " + keyName(name);
        changed();
    }

    /** 清零「已截屏 / 已发送」计数。 */
    void clearCounts() {
        settings.edit().putInt("captured", 0).putInt("sent", 0).apply();
        status = running ? "计数已清零" : "已停止";
        changed();
    }

    static String keyName(String name) {
        if (name == null || name.isEmpty()) return "未绑定";
        if (DEFAULT_KEY.equals(name)) return "侧键";
        if ("KEY_VOLUMEDOWN".equals(name)) return "音量减键";
        if ("KEY_VOLUMEUP".equals(name)) return "音量加键";
        return name.replace("KEY_", "").replace("BTN_", "");
    }

    static String boundKey(SharedPreferences settings) {
        String key = settings.getString("keyName", DEFAULT_KEY);
        if (key.isEmpty()) return "";
        if (LEGACY_VOLUME.equals(key) || "KEY_VOLUMEUP".equals(key)) {
            settings.edit().putString("keyName", DEFAULT_KEY).apply();
            return DEFAULT_KEY;
        }
        return key;
    }

    private void onKey(String name) {
        if (!running) return;
        main.post(() -> handleKey(name));
    }

    private void handleKey(String name) {
        if (!running) return;
        if (learning) {
            setKey(name);
            return;
        }
        // 音量加：呼出悬浮窗；音量减：藏起来（老师来了按一下）
        if ("KEY_VOLUMEUP".equals(name)) {
            setOverlayVisible(true);
            return;
        }
        if ("KEY_VOLUMEDOWN".equals(name)) {
            setOverlayVisible(false);
            return;
        }
        if (name.equals(boundKey(settings))) {
            capture();
        }
    }

    /** 悬浮窗显示/隐藏：图层与透明拖动窗口一起处理。 */
    void setOverlayVisible(boolean visible) {
        overlayVisible = visible;
        OverlayBridge.setVisible(this, visible);
        if (touch != null) {
            touch.close();
            touch = null;
        }
        if (visible) attachTouchLayer();
        status = visible ? "悬浮窗已显示" : "悬浮窗已隐藏";
        changed();
    }

    private void capture() {
        if (!running || busy) return;
        busy = true;
        status = "正在截图";
        changed();
        worker.execute(() -> {
            byte[] png = null;
            String problem = null;
            try {
                png = RootCapture.grab(this);
            } catch (Exception error) {
                problem = error.getMessage();
            }
            if (png == null) {
                String reason = problem == null ? "root 截屏失败" : problem;
                main.post(() -> finish("截图失败：" + reason));
                return;
            }
            settings.edit().putInt("captured", settings.getInt("captured", 0) + 1).apply();
            String message;
            try {
                ShotStore.save(this, png);
                message = "截图已保存";
            } catch (Exception error) {
                message = "截图保存失败";
            }
            final byte[] shot = png;
            main.post(() -> {
                if (!running) return;
                if (aiMode() && pending.size() < 8) pending.add(shot);
                finish("已截屏，" + pending.size() + " 张待解答");
            });
        });
    }
    /** 点击面板：右上三点切换尺寸，底部处理操作和翻页。 */
    private void handlePanelTap(int x, int y) {
        if (y < 80 && x > panel.width - 130) {
            expanded = !expanded;
            status = expanded ? "已放大" : "已收起";
            changed();
            return;
        }
        boolean ai = aiMode();
        if (ai && y >= panel.height - OverlayBridge.PAGE_ROW_HEIGHT) {
            if (x < panel.width / 2f) {
                int page = panel.page + (x < panel.width / 4f ? -1 : 1);
                if (page >= 0 && page < panel.pageCount) refreshPanel(page);
            }
            return;
        }
        int actionsTop = panel.height - OverlayBridge.footerHeight(ai);
        if (y < actionsTop || (ai && y >= actionsTop + OverlayBridge.ACTION_BUTTON_HEIGHT)) return;
        if (!ai || x < panel.width / 3f) capture();
        else if (x < panel.width * 2f / 3f) solvePending();
        else clearPending();
    }

    /** 把累积的截图一次性发给 DeepSeek。 */
    void solvePending() {
        if (pending.isEmpty()) {
            status = "先截图，再点解答";
            changed();
            return;
        }
        final int generation = ++solveGeneration;
        final DeepSeekCost.Round requestRound = roundCost;
        final java.util.List<byte[]> shots = new java.util.ArrayList<>(pending);
        status = "AI 解答中…";
        changed();
        new Thread(() -> {
            AiSolver.Result result = AiSolver.solve(this, shots);
            String answer = result.answer == null ? null : MathText.format(result.answer);
            main.post(() -> {
                if (!running || requestRound != roundCost) return;
                requestRound.record(result.cost);
                if (generation == solveGeneration) {
                    if (answer == null) {
                        status = "AI 失败：" + result.error;
                    } else {
                        settings.edit().putString("answer", answer).apply();
                        pending.clear();
                        status = "答案已生成";
                    }
                }
                changed();
            });
        }, "sks-ai").start();
    }

    /** 清空待解答队列和当前答案。 */
    void clearPending() {
        solveGeneration++;
        roundCost = new DeepSeekCost.Round();
        pending.clear();
        settings.edit().putString("answer", "").apply();
        OverlayBridge.clearLogs(this);
        status = "已清空";
        changed();
    }

    int pendingCount() { return pending.size(); }

    boolean aiMode() { return settings.getBoolean("ai_mode", true); }

    void setAiMode(boolean ai) {
        settings.edit().putBoolean("ai_mode", ai).apply();
        if (!ai) {
            solveGeneration++;
            pending.clear();
            settings.edit().putString("answer", "").apply();
        }
        changed();
    }

    private void finish(String message) {
        busy = false;
        status = message;
        changed();
    }

    boolean isOverlayVisible() { return overlayVisible; }

    String status() { return status; }
    boolean isRunning() { return running; }
    boolean isLearning() { return learning; }

    /** 网页端改了计数后调用：立刻刷新悬浮窗与通知。 */
    void refreshCounters() {
        main.post(this::changed);
    }

    private void changed() {
        if (running) refreshPanel(panel.page);
        refreshNotification();
        Runnable listener = stateListener;
        if (listener != null) listener.run();
    }

    private void refreshPanel(int page) {
        boolean ai = aiMode();
        String answer = ai ? settings.getString("answer", "") : "";
        if (!answer.equals(panelAnswer)) page = 0;
        panelAnswer = answer;
        panel = OverlayBridge.update(this, settings.getInt("sent", 0),
                ai ? pending.size() : 0, status, answer, roundCost.label(), ai, expanded, page);
        if (touch != null) touch.setSize(panel.width, panel.height);
    }
}
















