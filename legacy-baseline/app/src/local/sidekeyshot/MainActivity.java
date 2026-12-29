package local.sidekeyshot;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.List;

/**
 * 两个页面：截图 / 网页看图，底部标签栏切换。
 * 视觉由 {@link Ui} 提供；这里只负责拼装、状态刷新与动作。
 */
public final class MainActivity extends Activity {
    private SharedPreferences settings;
    private ScrollView scroll;
    private LinearLayout content;
    private boolean webScreen;

    private View headerBar;
    private View dock;
    private GlassDock dockView;
    private Bitmap glassBackdrop;
    private final Runnable glassUpdate = this::refreshGlass;
    private TextView headerTitle;
    private TextView headerSubtitle;
    private final Ui.Icon[] tabIcons = new Ui.Icon[2];
    private final TextView[] tabLabels = new TextView[2];

    // 截图页
    private Ui.Badge statusBadge;
    private TextView statusDetail;
    private TextView captureToggle;
    private TextView capturedValue;
    private TextView sentValue;
    private Ui.Row rootRow;
    private Ui.Row learnRow;
    private Ui.Row keyRow;

    // 网页页
    private WebServer web;
    private Ui.Badge webBadge;
    private Ui.Row overlayRow;
    private Ui.Row aiRow;
    private Ui.Row aiKeyRow;
    private TextView urlValue;
    private TextView webHintView;
    private TextView webToggle;

    private String rootReport = "正在检查 root…";
    private boolean rootChecked;
    private final Runnable stateChanged = this::refresh;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        settings = getSharedPreferences(ShotService.PREFS, MODE_PRIVATE);

        // 全屏沉浸：状态栏/导航栏透明，内容可以伸到边缘
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                        | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setBackgroundColor(Ui.BG);

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipToPadding(false);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(6), dp(18), dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));

        headerBar = header();
        root.addView(headerBar, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP));

        dockView = new GlassDock(this);
        dock = dockView;
        buildDockItems(dockView);
        android.widget.FrameLayout.LayoutParams dockParams = new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT, dp(64), Gravity.BOTTOM);
        dockParams.leftMargin = dp(16);
        dockParams.rightMargin = dp(16);
        dockParams.bottomMargin = dp(12);
        root.addView(dock, dockParams);

        setContentView(root);

        scroll.getViewTreeObserver().addOnScrollChangedListener(this::scheduleGlass);
        scroll.getViewTreeObserver().addOnGlobalLayoutListener(this::scheduleGlass);

        // 用系统栏尺寸把头部和底部留出来，内容穿过头部/底部滚动（玻璃效果）
        getWindow().getDecorView().setOnApplyWindowInsetsListener((view, insets) -> {
            int top = insets.getInsets(android.view.WindowInsets.Type.statusBars()).top;
            int bottom = insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom;
            int headerHeight = top + dp(78);
            headerBar.setPadding(dp(20), top + dp(8), dp(20), dp(11));
            android.view.ViewGroup.LayoutParams headerParams = headerBar.getLayoutParams();
            headerParams.height = headerHeight;
            headerBar.setLayoutParams(headerParams);
            scroll.setPadding(0, headerHeight + dp(6), 0, bottom + dp(74) + dp(12));
            dockParams.bottomMargin = bottom + dp(14);
            dock.setLayoutParams(dockParams);
            return insets;
        });

        showScreen(false);
    }

    @Override protected void onResume() {
        super.onResume();
        ShotService.stateListener = stateChanged;
        refresh();
        if (!rootChecked) {
            rootChecked = true;
            requestRootSetup();
        }
    }

    @Override protected void onPause() {
        if (ShotService.stateListener == stateChanged) ShotService.stateListener = null;
        if (statusBadge != null) statusBadge.pulse(false);
        if (webBadge != null) webBadge.pulse(false);
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (web != null) {
            web.close();
            web = null;
        }
        super.onDestroy();
    }

    // ── 骨架 ────────────────────────────────────────────────────────────

    private void showScreen(boolean webScreen) {
        this.webScreen = webScreen;
        content.removeAllViews();
        statusBadge = null;
        statusDetail = null;
        captureToggle = null;
        capturedValue = null;
        sentValue = null;
        rootRow = null;
        learnRow = null;
        keyRow = null;
        webBadge = null;
        overlayRow = null;
        aiRow = null;
        urlValue = null;
        webHintView = null;
        webToggle = null;

        updateHeader();
        if (webScreen) buildWeb();
        else buildCapture();

        selectTab(webScreen ? 1 : 0);
        scheduleGlass();
        scroll.scrollTo(0, 0);
        refresh();
        Ui.enter(content);
    }

    private View header() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        // 玻璃：半透明白 + 底部发丝线，内容从下面穿过去
        wrap.setBackground(glassBackground(true));
        wrap.setElevation(dp(2));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(box, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        headerTitle = Ui.text(this, webScreen ? "网页看图" : "侧键截图", 28, Ui.INK);
        TextView title = headerTitle;
        title.setTypeface(Ui.medium());
        title.setLetterSpacing(-0.01f);
        title.setIncludeFontPadding(false);
        box.addView(title);

        headerSubtitle = Ui.text(this, webScreen
                ? "另一台手机用浏览器就能看、能存"
                : "root 截屏 · 截图里看不到悬浮窗", 13, Ui.MUTED);
        TextView subtitle = headerSubtitle;
        subtitle.setLetterSpacing(0.01f);
        subtitle.setPadding(0, dp(3), 0, 0);
        box.addView(subtitle);
        return wrap;
    }

    /** 玻璃质感背景：半透明白色圆角 + 发丝描边。 */
    private android.graphics.drawable.Drawable glassBackground(boolean withBottomLine) {
        android.graphics.drawable.GradientDrawable glass =
                new android.graphics.drawable.GradientDrawable();
        glass.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        glass.setColor(Color.argb(252, 252, 252, 254));
        if (!withBottomLine) {
            glass.setCornerRadius(dp(26));
            glass.setStroke(Math.max(1, dp(0.8f)), Color.argb(26, 60, 60, 67));
            return glass;
        }
        return glass;
    }

    private void updateHeader() {
        if (headerTitle != null) headerTitle.setText(webScreen ? "网页看图" : "侧键截图");
        if (headerSubtitle != null) {
            headerSubtitle.setText(webScreen
                    ? "另一台手机用浏览器就能看、能存"
                    : "root 截屏 · 截图里看不到悬浮窗");
        }
    }

    // ── 底部悬浮 dock ───────────────────────────────────────────────────

    private void buildDockItems(LinearLayout bar) {
        bar.addView(tab(0, Ui.Icon.SHOT, "截图"), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1));
        bar.addView(tab(1, Ui.Icon.WEB, "网页看图"), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1));
    }

    private View tab(int index, int iconType, String label) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setPadding(0, dp(7), 0, dp(6));
        item.setClickable(true);

        Ui.Icon icon = new Ui.Icon(this, iconType);
        tabIcons[index] = icon;
        LinearLayout.LayoutParams iconParams =
                new LinearLayout.LayoutParams(dp(24), dp(24));
        iconParams.gravity = Gravity.CENTER_HORIZONTAL;
        item.addView(icon, iconParams);

        TextView text = Ui.text(this, label, 11, Ui.MUTED);
        text.setTypeface(Ui.medium());
        text.setGravity(Gravity.CENTER);
        text.setIncludeFontPadding(false);
        text.setPadding(0, dp(4), 0, 0);
        tabLabels[index] = text;
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        labelParams.gravity = Gravity.CENTER_HORIZONTAL;
        item.addView(text, labelParams);

        item.setOnClickListener(view -> {
            boolean target = index == 1;
            if (target == webScreen) return;
            Ui.tap(view);
            showScreen(target);
        });
        return item;
    }

    private void selectTab(int selected) {
        for (int i = 0; i < 2; i++) {
            int color = i == selected ? Ui.PRIMARY : Ui.MUTED;
            if (tabIcons[i] != null) tabIcons[i].tint(color);
            if (tabLabels[i] != null) tabLabels[i].setTextColor(color);
        }
    }

    // ── 截图页 ──────────────────────────────────────────────────────────

    private void buildCapture() {
        // 英雄卡片：状态 + 两个计数 + 主操作
        LinearLayout hero = Ui.hero(this, Ui.HERO_A, Ui.HERO_B);
        statusBadge = new Ui.Badge(this);
        hero.addView(statusBadge, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView[] captured = new TextView[1];
        TextView[] sent = new TextView[1];
        LinearLayout stats = Ui.row(this);
        stats.addView(Ui.heroStat(this, "已截屏", captured), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                Math.max(1, dp(0.5f)), dp(52));
        dividerParams.gravity = Gravity.CENTER_VERTICAL;
        dividerParams.rightMargin = dp(22);
        stats.addView(Ui.heroDivider(this), dividerParams);
        stats.addView(Ui.heroStat(this, "已发送", sent), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        capturedValue = captured[0];
        sentValue = sent[0];
        hero.addView(stats, Ui.wide(this, 24));

        statusDetail = Ui.text(this, "", 13, Ui.ON_DARK_DIM);
        hero.addView(statusDetail, Ui.wide(this, 20));

        captureToggle = Ui.pill(this, "开启截图", Color.WHITE, Ui.INK, this::toggleCapture);
        hero.addView(captureToggle, Ui.wide(this, 16));
        content.addView(hero, Ui.wide(this, 0));

        // 权限
        content.addView(Ui.caption(this, "权限"), Ui.wide(this, 26));
        Ui.Group permission = new Ui.Group(this);
        rootRow = permission.add(new Ui.Row(this, "Root 权限", Ui.Row.INFO));
        permission.add(new Ui.Row(this, "检查 root 并授权", Ui.Row.ACTION)
                .click(this::requestRootSetup));
        content.addView(permission, Ui.wide(this, 0));

        // 触发按键
        content.addView(Ui.caption(this, "触发按键"), Ui.wide(this, 26));
        Ui.Group keys = new Ui.Group(this);
        keyRow = keys.add(new Ui.Row(this, "当前绑定", Ui.Row.INFO));
        learnRow = keys.add(new Ui.Row(this, "识别侧键", Ui.Row.ACTION).click(() -> {
            ShotService service = ShotService.instance;
            if (service != null) service.learnKey();
        }));
        keys.add(new Ui.Row(this, "绑定侧键", Ui.Row.ACTION)
                .click(() -> bind(ShotService.DEFAULT_KEY)));
        keys.add(new Ui.Row(this, "清除绑定", Ui.Row.ACTION).click(() -> bind("")));
        content.addView(keys, Ui.wide(this, 0));
        content.addView(Ui.footer(this, "侧键对应 BTN_TRIGGER_HAPPY32。ColorOS 里请把侧边快捷键设为"
                + "「无操作」，否则按侧键会同时唤起相机。"), Ui.wide(this, 0));

        // 悬浮窗
        content.addView(Ui.caption(this, "悬浮窗"), Ui.wide(this, 26));
        Ui.Group overlayGroup = new Ui.Group(this);
        overlayRow = overlayGroup.add(new Ui.Row(this, "显示悬浮窗", Ui.Row.ACTION).click(() -> {
            ShotService service = ShotService.instance;
            if (service == null) return;
            service.setOverlayVisible(!service.isOverlayVisible());
        }));
        overlayGroup.add(new Ui.Row(this, "快捷键", Ui.Row.INFO)
                .subtitle("音量加 = 显示，音量减 = 隐藏"));
        content.addView(overlayGroup, Ui.wide(this, 0));

        // AI 解答
        content.addView(Ui.caption(this, "AI 解答"), Ui.wide(this, 26));
        Ui.Group aiGroup = new Ui.Group(this);
        final boolean aiMode = settings.getBoolean("ai_mode", true);
        aiGroup.add(new Ui.Row(this, "解答方式", Ui.Row.ACTION)
                .value(aiMode ? "本机解答" : "发送到手机", aiMode ? Ui.PRIMARY : Ui.MUTED)
                .click(() -> {
                    boolean next = !settings.getBoolean("ai_mode", true);
                    ShotService service = ShotService.instance;
                    if (service != null) service.setAiMode(next);
                    else settings.edit().putBoolean("ai_mode", next).apply();
                    showScreen(false);
                }));
        aiRow = aiGroup.add(new Ui.Row(this, "自动解答", Ui.Row.ACTION).click(() -> {
            boolean enabled = !settings.getBoolean("ai_enabled", true);
            settings.edit().putBoolean("ai_enabled", enabled).apply();
            refresh();
        }));
        aiKeyRow = aiGroup.add(new Ui.Row(this, "API Key", Ui.Row.ACTION).click(this::editApiKey));
        aiGroup.add(new Ui.Row(this, "模型", Ui.Row.ACTION)
                .value(settings.getString("ai_model", AiSolver.DEFAULT_MODEL), Ui.MUTED)
                .click(this::editModel));
        aiGroup.add(new Ui.Row(this, "解答待上传图片", Ui.Row.ACTION).click(() -> {
            ShotService service = ShotService.instance;
            if (service == null) {
                Toast.makeText(this, "先开启截图", Toast.LENGTH_SHORT).show();
                return;
            }
            service.solvePending();
        }));
        aiGroup.add(new Ui.Row(this, "查看答案", Ui.Row.ACTION).click(this::showAnswer));
        aiGroup.add(new Ui.Row(this, "提示词", Ui.Row.INFO)
                .subtitle(settings.getString("ai_prompt", AiSolver.DEFAULT_PROMPT)));
        content.addView(aiGroup, Ui.wide(this, 0));
        content.addView(Ui.footer(this, "悬浮窗上有「截图 / 解答」两个按钮：多张截图会累积，点解答一次性发给 DeepSeek。"),
                Ui.wide(this, 0));

        // 数据
        content.addView(Ui.caption(this, "数据"), Ui.wide(this, 26));
        Ui.Group data = new Ui.Group(this);
        data.add(new Ui.Row(this, "清除计数", Ui.Row.DANGER).click(this::clearCounts));
        content.addView(data, Ui.wide(this, 0));
        content.addView(Ui.footer(this, "悬浮窗在屏幕右上角，按住可拖动；它不会出现在系统截屏、"
                + "录屏和应用内截图里。"), Ui.wide(this, 0));
    }

    // ── 网页页 ──────────────────────────────────────────────────────────

    private void buildWeb() {
        LinearLayout hero = Ui.hero(this, Ui.WEB_A, Ui.WEB_B);
        webBadge = new Ui.Badge(this);
        hero.addView(webBadge, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        webHintView = Ui.text(this, "", 13, Ui.ON_DARK_DIM);
        hero.addView(webHintView, Ui.wide(this, 22));

        urlValue = Ui.text(this, "", 19, Ui.ON_DARK);
        urlValue.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        urlValue.setTextIsSelectable(true);
        urlValue.setLineSpacing(dp(5), 1f);
        hero.addView(urlValue, Ui.wide(this, 8));

        webToggle = Ui.pill(this, "开启网页", Color.WHITE, Ui.INK, this::toggleWeb);
        hero.addView(webToggle, Ui.wide(this, 22));
        content.addView(hero, Ui.wide(this, 0));

        content.addView(Ui.caption(this, "地址"), Ui.wide(this, 26));
        Ui.Group address = new Ui.Group(this);
        address.add(new Ui.Row(this, "复制网址", Ui.Row.ACTION).click(this::copyUrl));
        address.add(new Ui.Row(this, "刷新地址", Ui.Row.ACTION).click(() -> {
            refresh();
            Toast.makeText(this, "地址已刷新", Toast.LENGTH_SHORT).show();
        }));
        content.addView(address, Ui.wide(this, 0));
        content.addView(Ui.footer(this, "先让另一台手机连上这台手机的热点，再在它的浏览器里打开上面的"
                + "地址。页面实时更新；「已发送」按网页上点开过的原图计数。"), Ui.wide(this, 0));

        content.addView(Ui.caption(this, "清空"), Ui.wide(this, 26));
        Ui.Group danger = new Ui.Group(this);
        danger.add(new Ui.Row(this, "清空网页图片", Ui.Row.DANGER).click(this::confirmClear));
        content.addView(danger, Ui.wide(this, 0));
        content.addView(Ui.footer(this, "删除全部已保存的截图（包括旧版留在相册里的），网页会立刻变空。"),
                Ui.wide(this, 0));
    }

    // ── 状态刷新 ────────────────────────────────────────────────────────

    // ── AI 设置 ─────────────────────────────────────────────────────────

    private void editApiKey() {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setSingleLine(true);
        input.setText(settings.getString("ai_key", ""));
        input.setHint("sk-...");
        new android.app.AlertDialog.Builder(this)
                .setTitle("DeepSeek API Key")
                .setView(input)
                .setPositiveButton("保存", (dialog, which) -> {
                    settings.edit().putString("ai_key", input.getText().toString().trim()).apply();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void editModel() {
        android.widget.EditText input = new android.widget.EditText(this);
        input.setSingleLine(true);
        input.setText(settings.getString("ai_model", AiSolver.DEFAULT_MODEL));
        new android.app.AlertDialog.Builder(this)
                .setTitle("模型")
                .setMessage("视觉模型：deepseek-flash / deepseek-v4-flash-vision-exp")
                .setView(input)
                .setPositiveButton("保存", (dialog, which) -> {
                    settings.edit().putString("ai_model", input.getText().toString().trim()).apply();
                    showScreen(false);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showAnswer() {
        String answer = MathText.format(settings.getString("answer", ""));
        if (answer.isEmpty()) {
            Toast.makeText(this, "还没有答案，先截一张图", Toast.LENGTH_SHORT).show();
            return;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle("答案")
                .setMessage(answer)
                .setPositiveButton("复制", (dialog, which) -> {
                    getSystemService(ClipboardManager.class).setPrimaryClip(
                            ClipData.newPlainText("答案", answer));
                    Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("关闭", null)
                .show();
    }
    private void refresh() {
        if (webScreen) {
            refreshWeb();
            return;
        }
        if (statusBadge == null) return;
        ShotService service = ShotService.instance;
        boolean active = service != null && service.isRunning();

        if (active) {
            statusBadge.set("运行中", Ui.GREEN_ON_DARK, Ui.ON_DARK, Ui.GLASS);
        } else {
            statusBadge.set("已停止", Color.argb(150, 255, 255, 255), Ui.ON_DARK_DIM, Ui.GLASS);
        }
        statusBadge.pulse(active);

        statusDetail.setText(active ? service.status() : "开启后，按侧键即可截图");
        if (active) {
            Ui.stylePill(captureToggle, "停止截图", Ui.GLASS, Ui.ON_DARK);
        } else {
            Ui.stylePill(captureToggle, "开启截图", Color.WHITE, Ui.INK);
        }

        setCount(capturedValue, settings.getInt("captured", 0));
        setCount(sentValue, settings.getInt("sent", 0));

        if (aiRow != null) {
            boolean aiOn = settings.getBoolean("ai_enabled", true);
            aiRow.value(aiOn ? "开" : "关", aiOn ? Ui.GREEN : Ui.MUTED);
        }
        if (aiKeyRow != null) {
            boolean hasKey = !settings.getString("ai_key", "").isEmpty();
            aiKeyRow.value(hasKey ? "已设置" : "未设置", hasKey ? Ui.GREEN : Ui.RED);
        }
        if (overlayRow != null) {
            boolean overlayVisible = service == null || !active || service.isOverlayVisible();
            overlayRow.title(overlayVisible ? "隐藏悬浮窗" : "显示悬浮窗", Ui.PRIMARY);
            overlayRow.value(overlayVisible ? "显示中" : "已隐藏",
                    overlayVisible ? Ui.GREEN : Ui.MUTED);
            overlayRow.available(active);
        }

        if (rootReport.startsWith("root 可用")) {
            rootRow.value("已授权", Ui.GREEN).subtitle(rootReport);
        } else if (rootReport.startsWith("未获取")) {
            rootRow.value("未授权", Ui.RED).subtitle(rootReport);
        } else {
            rootRow.value("检查中…", Ui.MUTED).subtitle("");
        }

        keyRow.value(ShotService.keyName(ShotService.boundKey(settings)), Ui.MUTED);
        learnRow.available(active).subtitle(active ? "" : "需要先开启截图");
    }

    private void setCount(TextView view, int count) {
        String next = String.valueOf(count);
        if (next.contentEquals(view.getText())) {
            view.setTag(Boolean.TRUE);
            return;
        }
        boolean shown = view.getTag() != null; // 首次填充不弹，之后数字变化才弹
        view.setText(next);
        view.setTag(Boolean.TRUE);
        if (shown) Ui.bump(view);
    }

    private void refreshWeb() {
        if (webBadge == null) return;
        boolean on = web != null;
        if (on) {
            webBadge.set("已开启", Ui.GREEN_ON_DARK, Ui.ON_DARK, Ui.GLASS);
            Ui.stylePill(webToggle, "停止网页", Ui.GLASS, Ui.ON_DARK);
        } else {
            webBadge.set("未开启", Color.argb(150, 255, 255, 255), Ui.ON_DARK_DIM, Ui.GLASS);
            Ui.stylePill(webToggle, "开启网页", Color.WHITE, Ui.INK);
        }
        webBadge.pulse(on);

        boolean ready = !WebServer.endpoints().isEmpty();
        webHintView.setText(ready
                ? (on ? "在另一台手机的浏览器打开" : "开启后，在另一台手机的浏览器打开")
                : "先开热点或连 Wi-Fi（移动数据地址不可用）");
        urlValue.setText(ready ? webAddresses() : "—");
    }

    private String webAddresses() {
        List<String[]> list = WebServer.endpoints();
        if (list.isEmpty()) return "没有可用的局域网地址：请先开热点或连 Wi-Fi";
        StringBuilder builder = new StringBuilder();
        for (String[] endpoint : list) {
            builder.append(WebServer.describe(endpoint[1]));
            if (endpoint[0] != null && WebServer.isHotspot(endpoint[0])) {
                builder.append("  ← 热点");
            }
            builder.append('\n');
        }
        return builder.toString().trim();
    }

    private String preferredUrl() {
        List<String[]> list = WebServer.endpoints();
        if (list.isEmpty()) return null;
        for (String[] endpoint : list) {
            if (endpoint[0] != null && WebServer.isHotspot(endpoint[0])) {
                return WebServer.describe(endpoint[1]);
            }
        }
        return WebServer.describe(list.get(0)[1]);
    }

    // ── 动作 ────────────────────────────────────────────────────────────

    private void toggleCapture() {
        ShotService service = ShotService.instance;
        if (service != null && service.isRunning()) {
            startService(new Intent(this, ShotService.class).setAction(ShotService.ACTION_STOP));
        } else {
            startForegroundService(new Intent(this, ShotService.class).setAction(ShotService.ACTION_START));
        }
        refresh();
    }

    private void toggleWeb() {
        if (web == null) {
            WebServer server = new WebServer(this);
            try {
                server.start();
                web = server;
                Toast.makeText(this, "网页已开启", Toast.LENGTH_SHORT).show();
            } catch (IOException error) {
                server.close();
                web = null;
                Toast.makeText(this, "端口 8899 被占用或没有网络", Toast.LENGTH_SHORT).show();
            }
        } else {
            web.close();
            web = null;
        }
        refresh();
    }

    private void copyUrl() {
        String url = preferredUrl();
        if (url == null) {
            Toast.makeText(this, "还没有热点/Wi-Fi 地址，先开热点", Toast.LENGTH_SHORT).show();
            return;
        }
        getSystemService(ClipboardManager.class)
                .setPrimaryClip(ClipData.newPlainText("截图网址", url));
        Toast.makeText(this, "已复制 " + url, Toast.LENGTH_SHORT).show();
    }

    private void clearCounts() {
        ShotService service = ShotService.instance;
        if (service != null) service.clearCounts();
        else settings.edit().putInt("captured", 0).putInt("sent", 0).apply();
        refresh();
        Toast.makeText(this, "计数已清零", Toast.LENGTH_SHORT).show();
    }

    /** 清空是不可恢复的操作，多一步确认。 */
    private void confirmClear() {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("清空全部截图？")
                .setMessage("会删除所有已保存的截图（包括旧版留在相册里的），网页立刻变空，无法恢复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (d, which) -> new Thread(() -> {
                    int removed = WebServer.clearFolder(this);
                    runOnUiThread(() -> {
                        ShotService service = ShotService.instance;
                        if (service != null) service.refreshCounters();
                        Toast.makeText(this, "已清空 " + removed + " 张截图", Toast.LENGTH_SHORT).show();
                        refresh();
                    });
                }, "SideKeyShot-clear").start())
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Ui.RED);
    }

    private void requestRootSetup() {
        rootReport = "正在检查 root…";
        refresh();
        new Thread(() -> {
            RootShell.invalidate();
            String report;
            if (!RootShell.available()) {
                report = "未获取 root：请在 Magisk / KernelSU 里允许本应用";
            } else {
                String pkg = getPackageName();
                report = "root 可用（" + RootShell.dialect() + "）";
                try {
                    RootShell.exec("appops set " + pkg + " SYSTEM_ALERT_WINDOW allow", 8000);
                } catch (IOException ignored) {
                    // 悬浮窗授权失败时退回无拖动模式
                }
                try {
                    RootShell.exec("pm grant " + pkg + " android.permission.POST_NOTIFICATIONS", 8000);
                } catch (IOException ignored) {
                    // Android 12 及以下没有这个权限
                }
                try {
                    RootShell.exec("cmd deviceidle whitelist +" + pkg, 8000);
                } catch (IOException ignored) {
                    // 可选
                }
            }
            String finalReport = report;
            runOnUiThread(() -> {
                rootReport = finalReport;
                refresh();
            });
        }, "SideKeyShot-root").start();
    }

    private void bind(String name) {
        ShotService service = ShotService.instance;
        if (service != null) service.setKey(name);
        else settings.edit().putString("keyName", name).apply();
        refresh();
    }

    // ── 液态玻璃 dock ───────────────────────────────────────────────────

    private void scheduleGlass() {
        if (scroll == null) return;
        scroll.removeCallbacks(glassUpdate);
        scroll.postDelayed(glassUpdate, 50);
    }

    /** 把滚动内容按 1/10 抓成一帧，缩放回去就是模糊背景。 */
    private void refreshGlass() {
        if (dockView == null || scroll == null) return;
        int w = scroll.getWidth();
        int h = scroll.getHeight();
        if (w <= 0 || h <= 0) return;
        final int scale = 20;
        int bw = Math.max(1, w / scale);
        int bh = Math.max(1, h / scale);
        if (glassBackdrop == null || glassBackdrop.getWidth() != bw
                || glassBackdrop.getHeight() != bh || glassBackdrop.isRecycled()) {
            if (glassBackdrop != null && !glassBackdrop.isRecycled()) glassBackdrop.recycle();
            try {
                glassBackdrop = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            } catch (OutOfMemoryError error) {
                return;
            }
        }
        Canvas canvas = new Canvas(glassBackdrop);
        canvas.drawColor(Ui.BG, PorterDuff.Mode.SRC);
        canvas.scale(1f / scale, 1f / scale);
        scroll.draw(canvas);
        dockView.setBackdrop(glassBackdrop, scale, scroll.getScrollY());
    }

    /** 透明玻璃 dock：背后是模糊过的真实内容。 */
    private final class GlassDock extends LinearLayout {
        private Bitmap backdrop;
        private int scale = 10;
        private int scrollY;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Rect src = new Rect();
        private final RectF dstRect = new RectF();
        private final Path clipPath = new Path();

        GlassDock(Context context) {
            super(context);
            setOrientation(HORIZONTAL);
            setWillNotDraw(false);
            setElevation(0);
            setClipToOutline(false);
            setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dockRadius());
                }
            });
        }

        private float dockRadius() {
            return dp(30);
        }

        void setBackdrop(Bitmap bitmap, int s, int y) {
            backdrop = bitmap;
            scale = s;
            scrollY = y;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float radius = dockRadius();
            dstRect.set(0, 0, getWidth(), getHeight());
            clipPath.reset();
            clipPath.addRoundRect(dstRect, radius, radius, Path.Direction.CW);

            canvas.save();
            canvas.clipPath(clipPath);

            boolean hasBackdrop = backdrop != null && !backdrop.isRecycled();
            if (hasBackdrop) {
                int sx = (int) (getLeft() / (float) scale);
                int sy = (int) ((getTop() + scrollY) / (float) scale);
                int sw = Math.max(1, getWidth() / scale);
                int sh = Math.max(1, getHeight() / scale);
                src.set(sx, sy, sx + sw, sy + sh);
                canvas.drawBitmap(backdrop, src, dstRect, bitmapPaint);
            } else {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.rgb(250, 250, 252));
                canvas.drawRect(dstRect, paint);
            }

            // 白色雾面 + 顶部高光，压住背景细节
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(hasBackdrop ? 118 : 0, 252, 252, 254));
            canvas.drawRect(dstRect, paint);
            paint.setShader(new LinearGradient(0, 0, 0, getHeight(),
                    Color.argb(120, 255, 255, 255), Color.argb(0, 255, 255, 255),
                    Shader.TileMode.CLAMP));
            canvas.drawRect(dstRect, paint);
            paint.setShader(null);
            canvas.restore();

            // 边缘光：上沿高光 -> 中部透明 -> 下沿内阴影，一圈玻璃质感
            float stroke = dp(1.7f);
            RectF rim = new RectF(dstRect);
            rim.inset(stroke / 2f, stroke / 2f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setShader(new LinearGradient(0, dstRect.top, 0, dstRect.bottom,
                    new int[]{Color.argb(210, 255, 255, 255),
                            Color.argb(60, 255, 255, 255),
                            Color.argb(0, 255, 255, 255),
                            Color.argb(46, 15, 23, 42)},
                    new float[]{0f, 0.30f, 0.62f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rim, radius - stroke / 2f, radius - stroke / 2f, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
        }
    }
    private int dp(float value) {
        return Ui.dp(this, value);
    }
}
























