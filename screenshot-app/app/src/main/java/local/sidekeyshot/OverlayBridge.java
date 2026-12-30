package local.sidekeyshot;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.WindowInsets;
import android.view.WindowManager;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 把业务数据传给原生守护进程，并保留 Java 渲染作为兜底。 */
final class OverlayBridge {
    static final int PANEL_WIDTH = 520;
    private static final int COMPACT_LAYER_HEIGHT = 1184;
    static final int ACTION_BUTTON_HEIGHT = 64;
    static final int PAGE_ROW_HEIGHT = 112;
    private static final int MODE_BUTTON_HEIGHT = 54;
    static final int MODE_ROW_HEIGHT = MODE_BUTTON_HEIGHT + 10;
    private static final int ACTION_ROW_HEIGHT = 78;
    private static final int PAGE_ROW_GAP = 12;
    private static final int ANSWER_FONT = 26;

    static final class Panel {
        final int width;
        final int height;
        final int page;
        final int pageCount;

        Panel(int width, int height, int page, int pageCount) {
            this.width = width;
            this.height = height;
            this.page = page;
            this.pageCount = pageCount;
        }
    }

    private static volatile File directory;
    private static int screenWidth = 1272;
    private static int screenHeight = 2800;
    private static int screenLeft;
    private static int screenTop;
    private static int screenRight = screenWidth;
    private static int screenBottom = screenHeight;
    private static Process daemon;
    private static volatile NativeOverlay nativeDaemon;
    private static final String JAVA_DAEMON = "sks-ovl-java";

    private OverlayBridge() { }

    static File dir(Context context) {
        File current = directory;
        if (current == null) {
            current = new File(context.getCacheDir(), "overlay");
            //noinspection ResultOfMethodCallIgnored
            current.mkdirs();
            directory = current;
        }
        return current;
    }

    static synchronized void ensure(Context context, NativeOverlay.Events events) {
        if (usingNative() || (daemon != null && daemon.isAlive())) return;
        File folder = dir(context);
        writeGeometry(context, folder);
        setVisible(context, true);
        try {
            nativeDaemon = NativeOverlay.start(context, folder, events);
            return;
        } catch (IOException error) {
            android.util.Log.w("SideKeyShotNative", "原生初始化失败，启用 Java 兜底", error);
        }
        startJava(context);
    }

    static boolean usingNative() {
        NativeOverlay running = nativeDaemon;
        return running != null && running.isAlive();
    }

    static boolean isCurrent(NativeOverlay candidate) {
        return nativeDaemon == candidate;
    }

    static synchronized boolean recover(Context context, NativeOverlay ended) {
        if (nativeDaemon != ended) return false;
        nativeDaemon = null;
        return startJava(context);
    }

    private static boolean startJava(Context context) {
        try {
            RootShell.exec("pkill -f '^" + JAVA_DAEMON + "$'", 3000);
            File folder = dir(context);
            writePanel(folder, 0, 0, "就绪", "", "", true, false, false, false, 0);
            writeJavaStop(folder, false);
            String command = "CLASSPATH=" + NativeOverlay.quote(context.getPackageCodePath())
                    + " exec app_process /system/bin --nice-name=" + JAVA_DAEMON + " local.sidekeyshot.OverlayDaemon "
                    + NativeOverlay.quote(dir(context).getAbsolutePath());
            daemon = RootShell.stream(command);
            return true;
        } catch (IOException ignored) {
            return false;
        }
    }

    static synchronized void stop() {
        NativeOverlay running = nativeDaemon;
        nativeDaemon = null;
        if (running != null) running.close();
        if (daemon != null) {
            if (directory != null) writeJavaStop(directory, true);
            try { daemon.getOutputStream().close(); } catch (IOException ignored) { }
            daemon.destroy();
            daemon = null;
        }
        try {
            RootShell.exec("pkill -f '^" + JAVA_DAEMON + "$'", 4000);
        } catch (IOException ignored) { }
    }

    private static void writeJavaStop(File folder, boolean stop) {
        try (FileOutputStream output = new FileOutputStream(new File(folder, "java-stop.txt"))) {
            output.write(stop ? '1' : '0');
        } catch (IOException ignored) { }
    }

    /** 显示/隐藏悬浮窗图层。 */
    /** 清空时把上一轮解答留下的日志一并删掉。 */
    static void clearLogs(Context context) {
        File folder = dir(context);
        for (String name : new String[]{"daemon.log", "fifo.log", "touch.log"}) {
            File log = new File(folder, name);
            if (log.exists()) {
                //noinspection ResultOfMethodCallIgnored
                log.delete();
            }
        }
    }

    static void setVisible(Context context, boolean visible) {
        rememberVisibility(context, visible);
        sendNative(visible ? "{\"command\":\"show\"}" : "{\"command\":\"hide\"}");
    }

    static void rememberVisibility(Context context, boolean visible) {
        File target = new File(dir(context), "visible.txt");
        try (FileOutputStream output = new FileOutputStream(target)) {
            output.write((visible ? "1" : "0").getBytes("UTF-8"));
        } catch (IOException ignored) { }
    }

    static void setLearning(boolean learning) {
        sendNative(learning ? "{\"command\":\"learnKey\"}" : "{\"command\":\"endLearning\"}");
    }

    /** 保存初始位置，坐标文件通过原子替换通知当前后端。 */
    static void move(Context context, int x, int y) {
        File folder = dir(context);
        File target = new File(folder, "move.txt");
        File temp = new File(folder, "move.txt.tmp");
        try (FileOutputStream output = new FileOutputStream(temp)) {
            output.write((x + " " + y + "\n").getBytes("UTF-8"));
        } catch (IOException ignored) {
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        temp.renameTo(target);
    }

    /** 返回面板宽高和实际页码，供透明触摸层同步。 */
    static synchronized Panel update(Context context, int sent, int pending, String status,
                                     String answer, String roundCost, boolean aiMode, boolean single,
                                     boolean solving, boolean expanded, int page) {
        NativeOverlay connected = nativeDaemon;
        if (connected == null || !connected.isAlive()) {
            return writePanel(dir(context), sent, pending, status, answer, roundCost, aiMode, single,
                    solving, expanded, page);
        }
        try {
            connected.send(new JSONObject().put("cmd", "content").put("status", status)
                    .put("pending", pending).put("sent", sent).put("answer", answer)
                    .put("cost", roundCost).put("ai", aiMode).put("single", single)
                    .put("solving", solving).toString());
        } catch (JSONException error) {
            android.util.Log.w("SideKeyShotNative", "无法编码面板内容", error);
        }
        return null;
    }

    private static void sendNative(String command) {
        NativeOverlay connected = nativeDaemon;
        if (connected != null) connected.send(command);
    }

    private static void writeGeometry(Context context, File folder) {
        android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
        WindowManager windows = context.getSystemService(WindowManager.class);
        windows.getDefaultDisplay().getRealMetrics(metrics);
        screenWidth = metrics.widthPixels;
        screenHeight = metrics.heightPixels;
        Insets insets = windows.getMaximumWindowMetrics().getWindowInsets().getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        screenLeft = insets.left;
        screenTop = insets.top;
        screenRight = screenWidth - insets.right;
        screenBottom = screenHeight - insets.bottom;
        try (FileOutputStream output = new FileOutputStream(new File(folder, "screen.txt"))) {
            output.write(("w=" + screenWidth + "\nh=" + screenHeight
                    + "\nleft=" + screenLeft + "\ntop=" + screenTop
                    + "\nright=" + screenRight + "\nbottom=" + screenBottom + "\n").getBytes("UTF-8"));
        } catch (IOException ignored) { }
    }

    static int clampX(int x, int panelWidth) {
        return Math.round(OverlayDaemon.clampPosition(x, screenLeft, screenRight - panelWidth));
    }

    static int clampY(int y, int panelHeight) {
        return Math.round(OverlayDaemon.clampPosition(y, screenTop, screenBottom - panelHeight));
    }

    static int footerHeight(boolean aiMode) {
        return ACTION_ROW_HEIGHT + (aiMode ? MODE_ROW_HEIGHT + PAGE_ROW_GAP + PAGE_ROW_HEIGHT : 0);
    }

    /** 模式行的命中结果：单图为 1，多图为 -1，两侧与间距为 0。 */
    static int modeButtonAt(int width, int x, int y) {
        if (y < 0 || y >= MODE_BUTTON_HEIGHT || x < 14 || x >= width - 14) return 0;
        if (x < width / 2 - 5) return 1;
        if (x >= width / 2 + 5) return -1;
        return 0;
    }

    private static Panel writePanel(File folder, int sent, int pending, String status,
                                    String answer, String roundCost, boolean aiMode, boolean single,
                                    boolean solving, boolean expanded, int requestedPage) {
        int[] result = new int[4];
        Bitmap bitmap = render(sent, pending, status, answer, roundCost, aiMode, single, solving,
                expanded, requestedPage, result);
        // Java 兜底也按一页容量输出透明画布，避免每多一行就重建图层。
        int capacityHeight = expanded ? Math.round(expandHeight())
                : Math.min(screenHeight, COMPACT_LAYER_HEIGHT);
        if (capacityHeight > bitmap.getHeight()) {
            Bitmap padded = Bitmap.createBitmap(bitmap.getWidth(), capacityHeight, Bitmap.Config.ARGB_8888);
            Canvas paddedCanvas = new Canvas(padded);
            paddedCanvas.drawBitmap(bitmap, 0, 0, null);
            bitmap.recycle();
            bitmap = padded;
        }
        File target = new File(folder, "panel.png");
        File temp = new File(folder, "panel.png.tmp");
        try (FileOutputStream output = new FileOutputStream(temp)) {
            if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) temp.renameTo(target);
        } catch (IOException ignored) {
        } finally {
            bitmap.recycle();
        }
        return new Panel(result[0], result[1], result[2], result[3]);
    }

    static Bitmap preview(boolean expanded) {
        String sample = "01  选择题\n答案：C\n\n02  计算题\n设 f(x) = x² + 2x。\n则 f′(x) = 2x + 2。\n当 x = 1 时，f′(1) = 4。";
        return render(0, 2, "就绪", sample, "本轮约 ¥0.0123", true, false, false, expanded, 0, null);
    }

    private static Bitmap render(int sent, int pending, String status, String answer, String roundCost,
                                 boolean aiMode, boolean single, boolean solving, boolean expanded,
                                 int requestedPage, int[] result) {
        boolean hasAnswer = aiMode && answer != null && !answer.trim().isEmpty();
        int width = expanded ? Math.round(expandWidth()) : PANEL_WIDTH;
        int fontSize = expanded ? 34 : ANSWER_FONT;
        int lineHeight = expanded ? 44 : 34;
        int firstAnswerBaseline = 148;
        int answerBottomPadding = 20;
        List<String> lines = hasAnswer ? wrap(answer.trim(), width - 56, fontSize) : null;
        boolean showCounts = hasAnswer || (aiMode ? pending > 0 : sent > 0);
        int footerHeight = footerHeight(aiMode);
        int footerTop;
        if (expanded) {
            footerTop = Math.round(expandHeight()) - footerHeight;
        } else if (hasAnswer) {
            footerTop = 160 + Math.min(lines.size(), 22) * lineHeight;
        } else {
            footerTop = showCounts ? 170 : 138;
        }
        int lastAnswerBaseline = footerTop - answerBottomPadding;
        int linesPerPage = Math.max(1, 1 + Math.floorDiv(lastAnswerBaseline - firstAnswerBaseline, lineHeight));
        int pageCount = hasAnswer ? (lines.size() + linesPerPage - 1) / linesPerPage : 0;
        int page = Math.max(0, Math.min(requestedPage, pageCount - 1));
        int height = footerTop + footerHeight;

        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        RectF box = new RectF(2, 2, width - 2, height - 2);
        float radius = 34;

        // 白色雾面玻璃底
        paint.setShader(new LinearGradient(0, 0, 0, height,
                Color.argb(246, 255, 255, 255), Color.argb(246, 246, 249, 253),
                Shader.TileMode.CLAMP));
        canvas.drawRoundRect(box, radius, radius, paint);
        paint.setShader(null);

        // 状态点 + 状态文字
        int dot = dotColor(status);
        paint.setColor(Color.argb(56, Color.red(dot), Color.green(dot), Color.blue(dot)));
        canvas.drawCircle(52, 52, 17, paint);
        paint.setColor(dot);
        canvas.drawCircle(52, 52, 9, paint);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextSize(26);
        paint.setColor(Color.rgb(71, 85, 105));
        canvas.drawText(shortStatus(status), 80, 61, paint);

        drawTrafficLights(canvas, paint, width);

        // 计数行
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(22);
        paint.setColor(Color.rgb(120, 138, 158));
        if (showCounts) {
            canvas.drawText(aiMode
                    ? "待解答 " + pending + " 张"
                    : "已发送 " + sent + " 张", 28, 104, paint);
        }
        if (aiMode) {
            paint.setColor(Color.rgb(71, 85, 105));
            canvas.drawText(roundCost, width - 28 - paint.measureText(roundCost), 104, paint);
        }

        // 答案正文
        if (hasAnswer) {
            paint.setTextSize(fontSize);
            paint.setColor(Color.rgb(15, 23, 42));
            float y = firstAnswerBaseline;
            int firstLine = page * linesPerPage;
            int end = Math.min(firstLine + linesPerPage, lines.size());
            for (int i = firstLine; i < end; i++) {
                canvas.drawText(lines.get(i), 28, y, paint);
                y += lineHeight;
            }
        }

        // 操作按钮
        float gap = 10;
        float buttonWidth = (width - 28 - gap * 2) / 3f;
        int buttonsTop = footerTop + (aiMode ? MODE_ROW_HEIGHT : 0);
        int buttonsBottom = buttonsTop + ACTION_BUTTON_HEIGHT;
        if (aiMode) {
            int mid = width / 2;
            int selected = Color.rgb(219, 234, 254), selectedText = Color.rgb(29, 78, 216);
            int unselected = Color.rgb(241, 245, 249), unselectedText = Color.rgb(71, 85, 105);
            drawButton(canvas, paint, 14, footerTop, mid - 5, footerTop + MODE_BUTTON_HEIGHT,
                    "单图答题", single ? selected : unselected, single ? selectedText : unselectedText);
            drawButton(canvas, paint, mid + 5, footerTop, width - 14, footerTop + MODE_BUTTON_HEIGHT,
                    "多图答题", single ? unselected : selected, single ? unselectedText : selectedText);
            drawButton(canvas, paint, 14, buttonsTop, 14 + buttonWidth, buttonsBottom,
                    "截图", Color.rgb(241, 245, 249), Color.rgb(15, 23, 42));
            drawButton(canvas, paint, 14 + buttonWidth + gap, buttonsTop,
                    14 + buttonWidth * 2 + gap, buttonsBottom,
                    solving ? "取消" : (pending > 0 ? "解答 " + pending : "解答"),
                    Color.rgb(37, 99, 235), Color.WHITE);
            drawButton(canvas, paint, 14 + buttonWidth * 2 + gap * 2, buttonsTop,
                    width - 14, buttonsBottom,
                    "清空", Color.rgb(241, 245, 249), Color.rgb(120, 138, 158));
            drawPagination(canvas, paint, width, height - PAGE_ROW_HEIGHT, page, pageCount);
        } else {
            drawButton(canvas, paint, 14, buttonsTop, width - 14, buttonsBottom,
                    "截图", Color.rgb(37, 99, 235), Color.WHITE);
        }

        // 边缘光
        float stroke = 1.7f;
        RectF rim = new RectF(box);
        rim.inset(stroke / 2f, stroke / 2f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setShader(new LinearGradient(0, box.top, 0, box.bottom,
                new int[]{Color.argb(210, 255, 255, 255), Color.argb(60, 255, 255, 255),
                        Color.argb(0, 255, 255, 255), Color.argb(46, 15, 23, 42)},
                new float[]{0f, 0.30f, 0.62f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rim, radius - stroke / 2f, radius - stroke / 2f, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);

        if (result != null) {
            result[0] = width;
            result[1] = height;
            result[2] = page;
            result[3] = pageCount;
        }
        return bitmap;
    }

    /** 展开后的尺寸：屏宽 2/3、屏高 4/5。 */
    static float expandWidth() {
        return screenWidth * 2f / 3f;
    }

    static float expandHeight() {
        return screenHeight * 4f / 5f;
    }

    /** 右上角 macOS 风格三个点；视觉上分散，点击视为同一个放大按钮。 */
    private static void drawTrafficLights(Canvas canvas, Paint paint, int width) {
        float y = 40;
        float radius = 7.5f;
        float startX = width - 96;
        int[] colors = {Color.rgb(255, 95, 87), Color.rgb(254, 188, 46), Color.rgb(40, 200, 64)};
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < colors.length; i++) {
            paint.setColor(colors[i]);
            canvas.drawCircle(startX + i * 24, y, radius, paint);
        }
    }

    private static void drawPagination(Canvas canvas, Paint paint, int width, int top,
                                       int page, int pageCount) {
        float bottom = top + PAGE_ROW_HEIGHT - 12;
        int background = Color.rgb(241, 245, 249);
        int enabled = Color.rgb(37, 99, 235);
        int disabled = Color.rgb(148, 163, 184);
        float quarter = width / 4f;
        drawButton(canvas, paint, 14, top, quarter - 5, bottom, "<", background,
                page > 0 ? enabled : disabled);
        drawButton(canvas, paint, quarter + 5, top, 2 * quarter - 7, bottom, ">", background,
                page + 1 < pageCount ? enabled : disabled);

        String label = (pageCount == 0 ? 0 : page + 1) + "/" + pageCount + " 页";
        paint.setTextSize(24);
        paint.setColor(Color.rgb(71, 85, 105));
        float baseline = (top + bottom - paint.ascent() - paint.descent()) / 2f;
        canvas.drawText(label, 3 * quarter - paint.measureText(label) / 2f, baseline, paint);
    }

    private static void drawButton(Canvas canvas, Paint paint, float left, float top,
                                   float right, float bottom, String label,
                                   int background, int foreground) {
        RectF rect = new RectF(left, top, right, bottom);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(background);
        canvas.drawRoundRect(rect, 20, 20, paint);
        paint.setColor(foreground);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextSize(26);
        float textWidth = paint.measureText(label);
        float baseline = rect.centerY() - (paint.descent() + paint.ascent()) / 2f;
        canvas.drawText(label, rect.centerX() - textWidth / 2f, baseline, paint);
        paint.setTypeface(Typeface.DEFAULT);
    }
    private static void drawStat(Canvas canvas, Paint paint, float x, int value, String label) {
        String number = String.valueOf(value);
        float size = 78;
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextSize(size);
        while (paint.measureText(number) > 190 && size > 40) {
            size -= 2;
            paint.setTextSize(size);
        }
        paint.setColor(Color.rgb(15, 23, 42));
        canvas.drawText(number, x, 152, paint);

        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(24);
        paint.setColor(Color.rgb(100, 116, 139));
        canvas.drawText(label, x + 2, 188, paint);
    }

    /** 按像素宽度折行（中英文都按字符累加）。 */
    private static List<String> wrap(String text, float maxWidth, float fontSize) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(fontSize);
        List<String> lines = new ArrayList<>();
        for (String paragraph : text.split("\n")) {
            if (paragraph.isEmpty()) {
                lines.add("");
                continue;
            }
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < paragraph.length(); i++) {
                char c = paragraph.charAt(i);
                line.append(c);
                if (paint.measureText(line.toString()) > maxWidth) {
                    line.setLength(line.length() - 1);
                    lines.add(line.toString());
                    line.setLength(0);
                    line.append(c);
                }
            }
            if (line.length() > 0) lines.add(line.toString());
        }
        return lines;
    }

    private static String shortStatus(String status) {
        if (status == null || status.isEmpty()) return "就绪";
        if (status.startsWith("正在截图")) return "截图中";
        if (status.startsWith("AI")) return status.length() > 14 ? status.substring(0, 14) : status;
        if (status.startsWith("截图已存入") || status.startsWith("截图已拍下")
                || status.startsWith("截图已保存") || status.startsWith("已截图")) return "已保存";
        if (status.startsWith("截图失败")) return "失败";
        if (status.startsWith("未获取 root") || status.startsWith("无法")) return "无权限";
        if (status.startsWith("正在检查")) return "检查中";
        if (status.startsWith("已停止")) return "已停止";
        return "就绪";
    }

    private static int dotColor(String status) {
        if (status == null) return Color.rgb(16, 185, 129);
        if (status.startsWith("正在截图") || status.startsWith("AI")) return Color.rgb(37, 99, 235);
        if (status.startsWith("截图失败") || status.startsWith("未获取 root")
                || status.startsWith("无法")) return Color.rgb(225, 29, 72);
        if (status.startsWith("已停止")) return Color.rgb(148, 163, 184);
        return Color.rgb(16, 185, 129);
    }

}










