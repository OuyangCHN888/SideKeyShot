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

import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** root 截图服务：侧键监听 + 截屏；悬浮窗与网页由它带起来。 */
public final class ShotService extends Service {
    static final String PREFS = "sidekeyshot";
    private static final String SINGLE_IMAGE = "single_image";
    /** 一加 Ace 6 侧边键：/dev/input/event0 gpio-keys，keycode 735。 */
    static final String DEFAULT_KEY = "BTN_TRIGGER_HAPPY32";
    private static final String LEGACY_VOLUME = "KEY_VOLUMEDOWN";

    static final String ACTION_START = "local.sidekeyshot.standard.START";
    static final String ACTION_STOP = "local.sidekeyshot.standard.STOP";
    static final String ACTION_CAPTURE = "local.sidekeyshot.standard.CAPTURE";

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
    private volatile String answerText = "";
    private DeepSeekCost.Round roundCost = new DeepSeekCost.Round();
    private AiSolver.CancelToken activeRequest;
    private volatile boolean solving;
    private volatile boolean expanded;
    private volatile int solveGeneration;
    private int automaticSolveGeneration = -1;
    private volatile boolean busy;
    private volatile boolean learning;
    private volatile boolean running;
    private volatile boolean starting;
    private volatile String status = "已停止";

    private final Runnable learningTimeout = () -> {
        if (!learning) return;
        learning = false;
        OverlayBridge.setLearning(false);
        status = "未收到按键，请重试或点「绑定侧键」";
        changed();
    };

    private final NativeOverlay.Events nativeEvents = new NativeOverlay.Events() {
        @Override public void onAction(int action) {
            main.post(() -> {
                if (!running || !overlayVisible) return;
                switch (action) {
                    case 0: capture(); break;
                    case 1: if (aiMode()) solveOrCancel(); break;
                    case 2: if (aiMode()) clearPending(); break;
                    case 3: setSingleImageMode(true); break;
                    case 4: setSingleImageMode(false); break;
                    default: break;
                }
            });
        }

        @Override public void onLayout(boolean expandedNow, int page) {
            main.post(() -> {
                if (!running) return;
                if (expanded != expandedNow) status = expandedNow ? "已放大" : "已收起";
                expanded = expandedNow;
                panel = new OverlayBridge.Panel(panel.width, panel.height, page, panel.pageCount);
            });
        }

        @Override public void onDrop(int x, int y) {
            main.post(() -> {
                if (!running) return;
                settings.edit().putInt("overlay_x", x).putInt("overlay_y", y).apply();
            });
        }

        @Override public void onKey(int code) {
            switch (code) {
                case 735: ShotService.this.onKey(DEFAULT_KEY); break;
                case 114: ShotService.this.onKey("KEY_VOLUMEDOWN"); break;
                case 115: ShotService.this.onKey("KEY_VOLUMEUP"); break;
                default: break;
            }
        }

        @Override public void onVisibility(NativeOverlay source, boolean visible) {
            main.post(() -> {
                if (!running || !OverlayBridge.isCurrent(source) || overlayVisible == visible) return;
                overlayVisible = visible;
                OverlayBridge.rememberVisibility(ShotService.this, visible);
                visibilityChanged(visible);
            });
        }

        @Override public void onExit(NativeOverlay ended) {
            new Thread(() -> {
                if (!running || !OverlayBridge.recover(ShotService.this, ended)) return;
                main.post(() -> {
                    if (!running) return;
                    startJavaInput();
                    status = "已切换至 Java 悬浮窗";
                    changed();
                    if (overlayVisible) attachTouchLayer();
                });
            }, "sks-native-recovery").start();
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        settings = getSharedPreferences(PREFS, MODE_PRIVATE);
        answerText = settings.getString("answer", "");
        worker = Executors.newSingleThreadExecutor();
        instance = this;
        startForeground(NOTIFICATION_ID, notification());
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            shutdown();
            return START_NOT_STICKY;
        } else if (ACTION_CAPTURE.equals(action)) {
            main.post(this::capture);
            return running || starting ? START_STICKY : START_NOT_STICKY;
        } else {
            startCapture();
        }
        return START_STICKY;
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
            boolean baselineActive = false;
            if (rooted) {
                baselineActive = baselineListening();
                if (!baselineActive) OverlayBridge.ensure(this, nativeEvents);
            }
            final boolean conflicts = baselineActive;
            main.post(() -> {
                if (!starting) {
                    OverlayBridge.stop();
                    return;
                }
                starting = false;
                if (!rooted || conflicts) {
                    status = conflicts ? "请先在基线版停止截图，再开启新版" : "未获取 root 权限";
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
        if (!OverlayBridge.usingNative()) startJavaInput();
        overlayVisible = true;
        OverlayBridge.setVisible(this, true);
        attachTouchLayer();
        running = true;
        status = "就绪，按键 " + keyName(boundKey(settings));
        changed();
    }

    private void startJavaInput() {
        if (keys == null) {
            keys = new KeyWatcher(this::onKey);
            keys.start();
        }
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
        if (OverlayBridge.usingNative()) {
            OverlayBridge.move(this, x, y);
            return;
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
        cancelActiveRequest();
        solveGeneration++;
        automaticSolveGeneration = -1;
        persistAnswer();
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
        OverlayBridge.setLearning(true);
        status = "请在 10 秒内按一下要绑定的按键";
        main.removeCallbacks(learningTimeout);
        main.postDelayed(learningTimeout, 10_000);
        changed();
    }

    void setKey(String name) {
        learning = false;
        OverlayBridge.setLearning(false);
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
        if ((learning || "KEY_VOLUMEUP".equals(name) || "KEY_VOLUMEDOWN".equals(name)
                || name.equals(settings.getString("keyName", DEFAULT_KEY))) && baselineListening()) return;
        main.post(() -> handleKey(name));
    }

    private static boolean baselineListening() {
        try { return RootShell.exec("pidof sksoverlay", 1200).trim().matches("[0-9 ]+"); }
        catch (java.io.IOException ignored) { return false; }
    }

    private void handleKey(String name) {
        if (!running) return;
        if (learning) {
            setKey(name);
            return;
        }
        // 音量加显示悬浮窗，音量减隐藏。
        if ("KEY_VOLUMEUP".equals(name)) {
            setOverlayVisible(true);
            return;
        }
        if ("KEY_VOLUMEDOWN".equals(name)) {
            setOverlayVisible(false);
            return;
        }
        if (name.equals(boundKey(settings))) {
            capture(aiMode() && singleImageMode());
        }
    }

    /** 悬浮窗显示/隐藏：图层与透明拖动窗口一起处理。 */
    void setOverlayVisible(boolean visible) {
        OverlayBridge.setVisible(this, visible);
        if (OverlayBridge.usingNative()) return;
        overlayVisible = visible;
        if (touch != null) {
            touch.close();
            touch = null;
        }
        if (visible) attachTouchLayer();
        visibilityChanged(visible);
    }

    private void visibilityChanged(boolean visible) {
        status = visible ? "悬浮窗已显示" : "悬浮窗已隐藏";
        changed();
    }

    private void capture() {
        capture(false);
    }

    private void capture(boolean autoSolve) {
        if (!running || busy) return;
        if (autoSolve) resetRound();
        final DeepSeekCost.Round captureRound = roundCost;
        final int captureGeneration = solveGeneration;
        busy = true;
        status = "正在截图";
        changed();
        worker.execute(() -> {
            byte[] shot = null;
            String failure = null;
            try {
                shot = RootCapture.grab(this);
            } catch (Exception error) {
                failure = error.getMessage();
            }
            if (shot != null) {
                settings.edit().putInt("captured", settings.getInt("captured", 0) + 1).apply();
                try { ShotStore.save(this, shot); } catch (Exception ignored) { }
            }
            final byte[] png = shot;
            final String problem = failure;
            main.post(() -> {
                if (!running) return;
                if (autoSolve && (captureRound != roundCost || captureGeneration != solveGeneration)) {
                    busy = false;
                    changed();
                    return;
                }
                if (png == null) {
                    finish("截图失败：" + (problem == null ? "root 截屏失败" : problem));
                    return;
                }
                if (aiMode() && pending.size() < 8) pending.add(png);
                if (autoSolve && aiMode() && singleImageMode()) {
                    busy = false;
                    solve(Collections.singletonList(png), true);
                    return;
                }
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
            if (!solving && x < panel.width / 2f) {
                int page = panel.page + (x < panel.width / 4f ? -1 : 1);
                if (page >= 0 && page < panel.pageCount) refreshPanel(page);
            }
            return;
        }
        int actionsTop = panel.height - OverlayBridge.footerHeight(ai);
        if (ai) {
            int mode = OverlayBridge.modeButtonAt(panel.width, x, y - actionsTop);
            if (mode != 0) {
                setSingleImageMode(mode > 0);
                return;
            }
            actionsTop += OverlayBridge.MODE_ROW_HEIGHT;
        }
        if (y < actionsTop || (ai && y >= actionsTop + OverlayBridge.ACTION_BUTTON_HEIGHT)) return;
        if (!ai || x < panel.width / 3f) capture();
        else if (x < panel.width * 2f / 3f) solveOrCancel();
        else clearPending();
    }

    /** 悬浮窗只有一个解答按钮：空闲时提交，生成中变成取消。 */
    void solveOrCancel() {
        if (solving) cancelSolve();
        else solvePending();
    }

    /** 把累积的截图一次性发给 DeepSeek。 */
    void solvePending() {
        if (solving || activeRequest != null) return;
        if (singleImageMode() && automaticSolveGeneration == solveGeneration) return;
        if (pending.isEmpty()) {
            status = "先截图，再点解答";
            changed();
            return;
        }
        solve(new java.util.ArrayList<>(pending), false);
    }

    void cancelSolve() {
        if (!solving && activeRequest == null) return;
        cancelActiveRequest();
        solveGeneration++;
        automaticSolveGeneration = -1;
        persistAnswer();
        status = "已取消解答";
        changed();
    }

    private void persistAnswer() {
        settings.edit().putString("answer", answerText).apply();
    }

    private void cancelActiveRequest() {
        AiSolver.CancelToken request = activeRequest;
        activeRequest = null;
        solving = false;
        if (request != null) request.cancel();
    }

    private boolean isCurrentSolve(int generation, DeepSeekCost.Round requestRound) {
        return running && generation == solveGeneration && requestRound == roundCost;
    }

    private void solve(List<byte[]> shots, boolean automatic) {
        if (solving || activeRequest != null) return;
        final int generation = ++solveGeneration;
        if (automatic) automaticSolveGeneration = generation;
        final DeepSeekCost.Round requestRound = roundCost;
        final boolean thinking = settings.getBoolean(AiSolver.THINKING_SETTING, false);
        final AiSolver.CancelToken cancellation = new AiSolver.CancelToken();
        activeRequest = cancellation;
        solving = true;
        status = thinking ? "AI 思考中…" : "AI 请求中…";
        changed();
        new Thread(() -> {
            final java.util.concurrent.atomic.AtomicBoolean contentStarted =
                    new java.util.concurrent.atomic.AtomicBoolean(false);
            AiSolver.StreamListener listener = new AiSolver.StreamListener() {
                @Override public void onThinking() {
                    main.post(() -> {
                        if (!isCurrentSolve(generation, requestRound)) return;
                        if (!"AI 思考中…".equals(status)) {
                            status = "AI 思考中…";
                            changed();
                        }
                    });
                }

                @Override public void onContent(String raw) {
                    boolean first = contentStarted.compareAndSet(false, true);
                    String formatted = MathText.format(raw);
                    main.post(() -> {
                        if (!isCurrentSolve(generation, requestRound)) return;
                        boolean statusChanged = false;
                        if (first && !"AI 生成中…".equals(status)) {
                            status = "AI 生成中…";
                            statusChanged = true;
                        }
                        boolean answerChanged = !formatted.isEmpty() && !formatted.equals(answerText);
                        if (answerChanged) answerText = formatted;
                        if (statusChanged) changed();
                        else if (answerChanged) changed(false);
                    });
                }
            };
            AiSolver.Result result = AiSolver.solve(this, shots, listener, cancellation);
            String answer = result.answer == null ? null : MathText.format(result.answer);
            main.post(() -> {
                if (!running || requestRound != roundCost) return;
                if (generation != solveGeneration) return;
                if (activeRequest == cancellation) {
                    activeRequest = null;
                    solving = false;
                }
                requestRound.record(result.cost);
                automaticSolveGeneration = -1;
                if (result.cancelled) {
                    persistAnswer();
                    status = "已取消解答";
                } else if (answer == null) {
                    persistAnswer();
                    status = "AI 失败：" + result.error;
                } else {
                    answerText = answer;
                    persistAnswer();
                    // 只移除本次请求包含的截图；流式等待期间新拍的图继续留在队列。
                    pending.removeAll(shots);
                    status = "答案已生成";
                }
                changed();
            });
        }, "sks-ai").start();
    }

    /** 清空待解答队列和当前答案。 */
    void clearPending() {
        resetRound();
        status = "已清空";
        changed();
    }

    private void resetRound() {
        cancelActiveRequest();
        solveGeneration++;
        automaticSolveGeneration = -1;
        roundCost = new DeepSeekCost.Round();
        pending.clear();
        answerText = "";
        settings.edit().putString("answer", "").apply();
        OverlayBridge.clearLogs(this);
    }

    int pendingCount() { return pending.size(); }

    boolean aiMode() { return settings.getBoolean("ai_mode", true); }

    static boolean singleImageMode(SharedPreferences preferences) {
        return preferences.getBoolean(SINGLE_IMAGE, false);
    }

    private boolean singleImageMode() { return singleImageMode(settings); }

    private void setSingleImageMode(boolean single) {
        if (!aiMode() || singleImageMode() == single) return;
        settings.edit().putBoolean(SINGLE_IMAGE, single).apply();
        changed();
    }

    void setAiMode(boolean ai) {
        settings.edit().putBoolean("ai_mode", ai).apply();
        if (!ai) {
            cancelActiveRequest();
            solveGeneration++;
            automaticSolveGeneration = -1;
            pending.clear();
            answerText = "";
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
    boolean isStarting() { return starting; }
    boolean isLearning() { return learning; }
    boolean isSolving() { return solving; }
    String currentAnswer() { return answerText; }

    /** 网页端改了计数后调用：立刻刷新悬浮窗与通知。 */
    void refreshCounters() {
        main.post(this::changed);
    }

    private void changed() {
        changed(true);
    }

    /** 流式正文只刷新面板和已打开的 Activity，避免每段内容都重建通知。 */
    private void changed(boolean refreshNotification) {
        if (running) refreshPanel(panel.page);
        if (refreshNotification) refreshNotification();
        Runnable listener = stateListener;
        if (listener != null) listener.run();
    }

    private void refreshPanel(int page) {
        boolean ai = aiMode();
        String answer = ai ? answerText : "";
        if (solving || !answer.equals(panelAnswer)) page = 0;
        panelAnswer = answer;
        OverlayBridge.Panel updated = OverlayBridge.update(this, settings.getInt("sent", 0),
                ai ? pending.size() : 0, status, answer, roundCost.label(), ai, singleImageMode(),
                solving, expanded, page);
        if (updated != null) panel = updated;
        else if (panel.page != page) panel = new OverlayBridge.Panel(panel.width, panel.height, page, panel.pageCount);
        if (touch != null) touch.setSize(panel.width, panel.height);
    }
}
















