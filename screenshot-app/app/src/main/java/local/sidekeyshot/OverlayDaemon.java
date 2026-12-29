package local.sidekeyshot;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.os.Looper;
import android.view.Surface;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * 悬浮窗图层：root 身份跑在 app_process 里，SurfaceControl 顶层。
 * 使用 setSkipScreenshot 排除兼容的系统画面捕获路径。
 * 位置由 move.txt 下发，显示/隐藏由 visible.txt 下发；
 * 面板 PNG 尺寸变化时自动重建图层（答案面板比状态面板大）。
 */
public final class OverlayDaemon {
    static final String DIR = "/data/local/tmp/sks-ovl-java";
    static final int WIDTH = 520;
    static final int HEIGHT = 210;

    private static Object control;
    private static Surface surface;
    private static int layerWidth;
    private static int layerHeight;
    private static Class<?> controlClass;
    private static Class<?> transactionClass;
    private static volatile float posX = 700f;
    private static volatile float posY = 240f;
    private static int screenLeft;
    private static int screenTop;
    private static int screenRight = 1272;
    private static int screenBottom = 2800;
    private static boolean shown = true;
    private static volatile boolean parentAlive = true;

    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        String base = args.length > 0 ? args[0] : DIR;
        File dir = new File(base);
        if (!dir.isDirectory() && !dir.mkdirs()) return;
        try {
            Runtime.getRuntime().exec(new String[]{"chmod", "777", base}).waitFor();
        } catch (Exception ignored) { }

        File geometry = new File(dir, "screen.txt");
        if (geometry.exists()) {
            String screen = read(geometry);
            screenLeft = (int) number(screen, "left", 0);
            screenTop = (int) number(screen, "top", 0);
            screenRight = (int) number(screen, "right", number(screen, "w", screenRight));
            screenBottom = (int) number(screen, "bottom", number(screen, "h", screenBottom));
        }
        File move = new File(dir, "move.txt");
        if (move.exists()) {
            float[] start = position(read(move));
            if (start != null) {
                posX = start[0];
                posY = start[1];
            }
        }

        Class<?> sessionClass = Class.forName("android.view.SurfaceSession");
        Object session = sessionClass.getConstructor().newInstance();
        controlClass = Class.forName("android.view.SurfaceControl");
        transactionClass = Class.forName("android.view.SurfaceControl$Transaction");

        ensureLayer(sessionClass, session, WIDTH, HEIGHT);
        write(new File(dir, "daemon.log"), "overlay " + (int) posX + "," + (int) posY);

        File png = new File(dir, "panel.png");
        File visibleFile = new File(dir, "visible.txt");
        File stopFile = new File(dir, "java-stop.txt");
        Thread lifeline = new Thread(() -> {
            try { while (System.in.read() != -1) { } }
            catch (java.io.IOException ignored) { }
            parentAlive = false;
        }, "sks-java-lifeline");
        lifeline.setDaemon(true);
        lifeline.start();
        long lastPng = 0;
        long lastMove = move.exists() ? move.lastModified() : 0;
        long lastVisible = 0;

        while (parentAlive && !read(stopFile).trim().equals("1")) {
            if (move.exists() && move.lastModified() != lastMove) {
                lastMove = move.lastModified();
                float[] target = position(read(move));
                if (target != null) moveTo(target[0], target[1]);
            }
            if (visibleFile.exists() && visibleFile.lastModified() != lastVisible) {
                lastVisible = visibleFile.lastModified();
                boolean want = !read(visibleFile).trim().equals("0");
                if (want != shown) {
                    shown = want;
                    apply(want ? "show" : "hide");
                    write(new File(dir, "daemon.log"), want ? "overlay shown" : "overlay hidden");
                }
            }
            if (png.exists() && png.lastModified() != lastPng) {
                lastPng = png.lastModified();
                Bitmap bitmap = BitmapFactory.decodeFile(png.getAbsolutePath());
                if (bitmap != null) {
                    ensureLayer(sessionClass, session, bitmap.getWidth(), bitmap.getHeight());
                    if (surface != null) {
                        Canvas canvas = surface.lockCanvas(null);
                        canvas.drawColor(0, PorterDuff.Mode.CLEAR);
                        canvas.drawBitmap(bitmap, 0, 0, null);
                        surface.unlockCanvasAndPost(canvas);
                    }
                    bitmap.recycle();
                }
            }
            Thread.sleep(16);
        }
        apply("hide");
    }

    /** 尺寸变化时重建图层（答案面板比状态面板大很多）。 */
    private static void ensureLayer(Class<?> sessionClass, Object session, int w, int h)
            throws Exception {
        if (control != null && layerWidth == w && layerHeight == h) return;
        if (control != null) {
            Object tx = transactionClass.getConstructor().newInstance();
            transactionClass.getMethod("remove", controlClass).invoke(tx, control);
            transactionClass.getMethod("apply").invoke(tx);
            control = null;
            surface = null;
        }
        layerWidth = w;
        layerHeight = h;
        //noinspection unchecked
        java.lang.reflect.Constructor<?> constructor =
                (java.lang.reflect.Constructor<?>) sessionClass.getConstructor();
        Object builder = Class.forName("android.view.SurfaceControl$Builder")
                .getConstructor(sessionClass).newInstance(session);
        Class<?> builderClass = builder.getClass();
        builderClass.getMethod("setName", String.class).invoke(builder, "ovl-java-panel");
        builderClass.getMethod("setBufferSize", int.class, int.class).invoke(builder, w, h);
        builderClass.getMethod("setFormat", int.class).invoke(builder, PixelFormat.RGBA_8888);
        control = builderClass.getMethod("build").invoke(builder);

        Object tx = transactionClass.getConstructor().newInstance();
        transactionClass.getMethod("setLayer", controlClass, int.class).invoke(tx, control, 0x7FFFFFF);
        setPosition(tx);
        transactionClass.getMethod("setTrustedOverlay", controlClass, boolean.class)
                .invoke(tx, control, true);
        transactionClass.getMethod("setSkipScreenshot", controlClass, boolean.class)
                .invoke(tx, control, true);
        transactionClass.getMethod(shown ? "show" : "hide", controlClass).invoke(tx, control);
        transactionClass.getMethod("apply").invoke(tx);
        surface = (Surface) Surface.class.getConstructor(controlClass)
                .newInstance(control);
    }

    private static void apply(String method) {
        try {
            Object tx = transactionClass.getConstructor().newInstance();
            transactionClass.getMethod(method, controlClass).invoke(tx, control);
            transactionClass.getMethod("apply").invoke(tx);
        } catch (Exception ignored) { }
    }

    static float clampPosition(float position, int min, int max) {
        return Math.min(Math.max(position, min), Math.max(min, max));
    }

    /** 保留拖动位置，每次提交时按当前图层尺寸约束坐标。 */
    private static void setPosition(Object tx) throws Exception {
        transactionClass.getMethod("setPosition", controlClass, float.class, float.class)
                .invoke(tx, control, clampPosition(posX, screenLeft, screenRight - layerWidth),
                        clampPosition(posY, screenTop, screenBottom - layerHeight));
    }

    private static void moveTo(float x, float y) {
        posX = x;
        posY = y;
        try {
            Object tx = transactionClass.getConstructor().newInstance();
            setPosition(tx);
            transactionClass.getMethod("apply").invoke(tx);
        } catch (Exception ignored) { }
    }

    private static void write(File file, String line) {
        try {
            if (file.length() > 32 * 1024) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
            try (FileOutputStream output = new FileOutputStream(file, true)) {
                output.write((System.currentTimeMillis() + " " + line + "\n").getBytes("UTF-8"));
            }
        } catch (Exception ignored) { }
    }

    private static String read(File file) {
        try (FileInputStream input = new FileInputStream(file)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = input.read(chunk)) > 0) buffer.write(chunk, 0, n);
            return buffer.toString("UTF-8");
        } catch (Exception error) {
            return "";
        }
    }

    /** 兼容 "x=1\ny=2" 与 "x y" 两种格式。 */
    private static float[] position(String text) {
        if (text == null) return null;
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return null;
        if (trimmed.contains("=")) {
            float x = number(trimmed, "x", Float.NaN);
            float y = number(trimmed, "y", Float.NaN);
            return Float.isNaN(x) || Float.isNaN(y) ? null : new float[]{x, y};
        }
        String[] parts = trimmed.split("\\s+");
        if (parts.length < 2) return null;
        try {
            return new float[]{Float.parseFloat(parts[0]), Float.parseFloat(parts[1])};
        } catch (NumberFormatException error) {
            return null;
        }
    }

    private static float number(String text, String key, float fallback) {
        for (String line : text.split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0 && line.substring(0, eq).trim().equals(key)) {
                try {
                    return Float.parseFloat(line.substring(eq + 1).trim());
                } catch (NumberFormatException ignored) {
                    return fallback;
                }
            }
        }
        return fallback;
    }
}
