package local.sidekeyshot;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 视觉系统：iOS 分组列表 + 深色英雄卡片。
 * 全部用代码绘制（没有 XML / R 类），MainActivity 只负责拼装与状态。
 */
final class Ui {
    // ── 色板 ────────────────────────────────────────────────────────────
    static final int BG = Color.rgb(242, 242, 247);
    static final int CARD = Color.WHITE;
    static final int INK = Color.rgb(28, 28, 30);
    static final int MUTED = Color.rgb(110, 110, 118);
    static final int LINE = Color.rgb(229, 229, 234);
    static final int PRIMARY = Color.rgb(10, 122, 255);
    static final int GREEN = Color.rgb(40, 184, 80);
    static final int GREEN_ON_DARK = Color.rgb(60, 214, 110);
    static final int AMBER = Color.rgb(255, 149, 0);
    static final int RED = Color.rgb(255, 59, 48);
    /** 截图页英雄卡片渐变（深夜蓝）。 */
    static final int HERO_A = Color.rgb(18, 20, 32);
    static final int HERO_B = Color.rgb(40, 46, 78);
    /** 网页页英雄卡片渐变（品牌蓝）。 */
    static final int WEB_A = Color.rgb(12, 48, 150);
    static final int WEB_B = Color.rgb(10, 122, 255);
    static final int ON_DARK = Color.WHITE;
    static final int ON_DARK_DIM = Color.argb(165, 255, 255, 255);
    static final int GLASS = Color.argb(38, 255, 255, 255);

    private Ui() { }

    // ── 基础工具 ────────────────────────────────────────────────────────

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static int sp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value,
                context.getResources().getDisplayMetrics()));
    }

    static Typeface medium() {
        return Typeface.create("sans-serif-medium", Typeface.NORMAL);
    }

    static Typeface light() {
        return Typeface.create("sans-serif-light", Typeface.NORMAL);
    }

    static GradientDrawable round(Context context, float radiusDp, int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radiusDp));
        return drawable;
    }

    static RippleDrawable ripple(GradientDrawable content, int rippleColor) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, null);
    }

    /** 触感反馈：点击时轻震一下。 */
    static void tap(View view) {
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    }

    /** 数字变化时轻轻弹一下。 */
    static void bump(View view) {
        view.animate().cancel();
        view.setScaleX(1f);
        view.setScaleY(1f);
        view.animate().scaleX(1.14f).scaleY(1.14f).setDuration(110)
                .withEndAction(() -> view.animate().scaleX(1f).scaleY(1f).setDuration(180).start())
                .start();
    }

    /** 页面切换：子视图依次淡入上浮。 */
    static void enter(ViewGroup parent) {
        int lift = dp(parent.getContext(), 14);
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            child.setAlpha(0f);
            child.setTranslationY(lift);
            child.animate().alpha(1f).translationY(0f).setStartDelay(i * 40L).setDuration(280)
                    .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        }
    }

    // ── 文字 ────────────────────────────────────────────────────────────

    static TextView text(Context context, String value, float sizeSp, int color) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextSize(sizeSp);
        text.setTextColor(color);
        text.setLineSpacing(dp(context, 2), 1f);
        return text;
    }

    /** 页面大标题（iOS Large Title 风格）。 */
    static TextView title(Context context, String value) {
        TextView text = text(context, value, 32, INK);
        text.setTypeface(medium());
        text.setLetterSpacing(-0.01f);
        return text;
    }

    /** 分组上方的小标题。 */
    static TextView caption(Context context, String value) {
        TextView text = text(context, value, 13, MUTED);
        text.setLetterSpacing(0.04f);
        text.setPadding(dp(context, 16), 0, dp(context, 16), dp(context, 8));
        return text;
    }

    /** 分组下方的说明文字。 */
    static TextView footer(Context context, String value) {
        TextView text = text(context, value, 12.5f, MUTED);
        text.setLineSpacing(dp(context, 3), 1f);
        text.setPadding(dp(context, 16), dp(context, 8), dp(context, 16), 0);
        return text;
    }

    // ── 布局 ────────────────────────────────────────────────────────────

    static LinearLayout.LayoutParams wide(Context context, float topMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(context, topMarginDp);
        return params;
    }

    static LinearLayout row(Context context) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    // ── 英雄卡片 ────────────────────────────────────────────────────────

    /** 深色渐变大卡片，右上角叠一团柔光。 */
    static LinearLayout hero(Context context, int from, int to) {
        float radius = dp(context, 28);
        GradientDrawable base = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{from, to});
        base.setCornerRadius(radius);
        GradientDrawable glow = new GradientDrawable();
        glow.setShape(GradientDrawable.RECTANGLE);
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setGradientRadius(dp(context, 230));
        glow.setGradientCenter(0.95f, 0.02f);
        glow.setColors(new int[]{Color.argb(125, 110, 170, 255), Color.argb(0, 110, 170, 255)});
        glow.setCornerRadius(radius);

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(new LayerDrawable(new Drawable[]{base, glow}));
        card.setPadding(dp(context, 22), dp(context, 20), dp(context, 22), dp(context, 22));
        return card;
    }

    /** 英雄卡片里的统计块：大号细体数字 + 说明。 */
    static LinearLayout heroStat(Context context, String caption, TextView[] out) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView number = text(context, "0", 50, ON_DARK);
        number.setTypeface(light());
        number.setLetterSpacing(-0.03f);
        number.setLineSpacing(0, 1f);
        number.setIncludeFontPadding(false);
        out[0] = number;
        TextView label = text(context, caption, 13, ON_DARK_DIM);
        label.setPadding(0, dp(context, 6), 0, 0);
        box.addView(number);
        box.addView(label);
        return box;
    }

    static View heroDivider(Context context) {
        View line = new View(context);
        line.setBackgroundColor(Color.argb(42, 255, 255, 255));
        return line;
    }

    /** 大圆角胶囊按钮（英雄卡片里的主操作）。 */
    static TextView pill(Context context, String label, int background, int foreground,
                         Runnable click) {
        TextView view = new TextView(context);
        view.setGravity(Gravity.CENTER);
        view.setTextSize(16.5f);
        view.setTypeface(medium());
        view.setMinHeight(dp(context, 54));
        view.setPadding(dp(context, 20), dp(context, 12), dp(context, 20), dp(context, 12));
        view.setClickable(true);
        stylePill(view, label, background, foreground);
        view.setOnClickListener(v -> {
            tap(v);
            click.run();
        });
        return view;
    }

    static void stylePill(TextView view, String label, int background, int foreground) {
        view.setText(label);
        view.setTextColor(foreground);
        view.setBackground(ripple(round(view.getContext(), 27, background),
                Color.argb(60, 128, 128, 128)));
    }

    // ── 状态胶囊 ────────────────────────────────────────────────────────

    /** ● 运行中 / ● 已停止：圆点可呼吸。 */
    static final class Badge extends LinearLayout {
        private final View dot;
        private final TextView label;
        private ValueAnimator pulse;

        Badge(Context context) {
            super(context);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(context, 12), dp(context, 7), dp(context, 14), dp(context, 7));
            dot = new View(context);
            LayoutParams dotParams = new LayoutParams(dp(context, 8), dp(context, 8));
            dotParams.rightMargin = dp(context, 8);
            addView(dot, dotParams);
            label = text(context, "", 13, ON_DARK);
            label.setTypeface(medium());
            addView(label);
        }

        void set(String text, int dotColor, int textColor, int backgroundColor) {
            label.setText(text);
            label.setTextColor(textColor);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(dotColor);
            dot.setBackground(circle);
            setBackground(round(getContext(), 20, backgroundColor));
        }

        void pulse(boolean on) {
            if (on) {
                if (pulse != null) return;
                pulse = ValueAnimator.ofFloat(1f, 0.3f);
                pulse.setDuration(950);
                pulse.setRepeatCount(ValueAnimator.INFINITE);
                pulse.setRepeatMode(ValueAnimator.REVERSE);
                pulse.addUpdateListener(a -> dot.setAlpha((Float) a.getAnimatedValue()));
                pulse.start();
            } else {
                if (pulse != null) {
                    pulse.cancel();
                    pulse = null;
                }
                dot.setAlpha(1f);
            }
        }

        @Override protected void onDetachedFromWindow() {
            pulse(false);
            super.onDetachedFromWindow();
        }
    }

    // ── 分组列表 ────────────────────────────────────────────────────────

    /** 白色圆角分组，行与行之间用缩进的细线分隔。 */
    static final class Group extends LinearLayout {
        Group(Context context) {
            super(context);
            setOrientation(VERTICAL);
            setBackground(round(context, 20, CARD));
            setClipToOutline(true);
        }

        <T extends View> T add(T row) {
            Context context = getContext();
            if (getChildCount() > 0) {
                View line = new View(context);
                line.setBackgroundColor(LINE);
                LayoutParams lineParams = new LayoutParams(LayoutParams.MATCH_PARENT,
                        Math.max(1, dp(context, 0.5f)));
                lineParams.leftMargin = dp(context, 16);
                addView(line, lineParams);
            }
            addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            return row;
        }
    }

    /** 列表行：标题 + 可选副标题 + 右侧数值；INFO 只展示，ACTION 蓝字可点，DANGER 红字可点。 */
    static final class Row extends LinearLayout {
        static final int INFO = 0;
        static final int ACTION = 1;
        static final int DANGER = 2;

        private final TextView name;
        private final TextView subtitle;
        private final TextView value;

        Row(Context context, String title, int kind) {
            super(context);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp(context, 56));
            setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12));

            LinearLayout left = new LinearLayout(context);
            left.setOrientation(VERTICAL);
            int color = kind == ACTION ? PRIMARY : kind == DANGER ? RED : INK;
            name = text(context, title, 16.5f, color);
            left.addView(name);
            subtitle = text(context, "", 13, MUTED);
            subtitle.setPadding(0, dp(context, 2), 0, 0);
            subtitle.setVisibility(GONE);
            left.addView(subtitle);
            addView(left, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));

            value = text(context, "", 15.5f, MUTED);
            value.setGravity(Gravity.END);
            value.setVisibility(GONE);
            LayoutParams valueParams = new LayoutParams(LayoutParams.WRAP_CONTENT,
                    LayoutParams.WRAP_CONTENT);
            valueParams.leftMargin = dp(context, 12);
            addView(value, valueParams);
        }

        Row click(Runnable action) {
            setClickable(true);
            setBackground(new RippleDrawable(ColorStateList.valueOf(Color.argb(28, 0, 0, 0)),
                    null, new ColorDrawable(Color.WHITE)));
            setOnClickListener(v -> {
                tap(v);
                action.run();
            });
            return this;
        }

        Row title(String text, int color) {
            name.setText(text);
            name.setTextColor(color);
            return this;
        }

        Row subtitle(String text) {
            subtitle.setText(text);
            subtitle.setVisibility(text == null || text.isEmpty() ? GONE : VISIBLE);
            return this;
        }

        Row value(String text, int color) {
            value.setText(text);
            value.setTextColor(color);
            value.setVisibility(text == null || text.isEmpty() ? GONE : VISIBLE);
            return this;
        }

        Row available(boolean enabled) {
            setEnabled(enabled);
            setAlpha(enabled ? 1f : 0.4f);
            return this;
        }
    }

    // ── 标签栏图标（Canvas 手绘，无需图片资源）──────────────────────────

    static final class Icon extends View {
        static final int SHOT = 0;
        static final int WEB = 1;

        private final int type;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Icon(Context context, int type) {
            super(context);
            this.type = type;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(MUTED);
        }

        void tint(int color) {
            paint.setColor(color);
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float s = Math.min(w, h);
            float cx = w / 2f;
            float cy = h / 2f;
            paint.setStrokeWidth(s * 0.085f);
            if (type == SHOT) {
                // 取景框四角 + 中心圆
                float l = cx - s * 0.40f;
                float t = cy - s * 0.40f;
                float r = cx + s * 0.40f;
                float b = cy + s * 0.40f;
                float k = s * 0.24f;
                float c = s * 0.10f;
                path.reset();
                path.moveTo(l, t + k);
                path.lineTo(l, t + c);
                path.quadTo(l, t, l + c, t);
                path.lineTo(l + k, t);
                path.moveTo(r - k, t);
                path.lineTo(r - c, t);
                path.quadTo(r, t, r, t + c);
                path.lineTo(r, t + k);
                path.moveTo(r, b - k);
                path.lineTo(r, b - c);
                path.quadTo(r, b, r - c, b);
                path.lineTo(r - k, b);
                path.moveTo(l + k, b);
                path.lineTo(l + c, b);
                path.quadTo(l, b, l, b - c);
                path.lineTo(l, b - k);
                canvas.drawPath(path, paint);
                canvas.drawCircle(cx, cy, s * 0.13f, paint);
            } else {
                // 地球：外圆 + 经线 + 赤道
                float r = s * 0.40f;
                canvas.drawCircle(cx, cy, r, paint);
                canvas.drawOval(new RectF(cx - s * 0.17f, cy - r, cx + s * 0.17f, cy + r), paint);
                canvas.drawLine(cx - r, cy, cx + r, cy, paint);
            }
        }
    }
}

