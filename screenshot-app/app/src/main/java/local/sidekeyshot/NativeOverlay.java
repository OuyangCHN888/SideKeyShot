package local.sidekeyshot;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** APK 持有根进程，通过管道交换内容和交互事件。 */
final class NativeOverlay implements AutoCloseable {
    interface Events {
        void onAction(int action);
        void onLayout(boolean expanded, int page);
        void onDrop(int x, int y);
        void onKey(int code);
        void onVisibility(NativeOverlay source, boolean visible);
        void onExit(NativeOverlay process);
    }

    private static final String DIRECTORY = "/data/local/tmp/ovl";
    private static final String TAG = "SideKeyShotNative";
    private final Process process;
    private final CountDownLatch ready = new CountDownLatch(1);
    private volatile boolean started;
    private volatile boolean closed;

    private NativeOverlay(Process process, Events events) {
        this.process = process;
        Thread reader = new Thread(() -> read(events), "sks-native-events");
        reader.setDaemon(true);
        reader.start();
    }

    static NativeOverlay start(Context context, File panelDirectory, Events events) throws IOException {
        if (Build.VERSION.SDK_INT != 37 || !Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a")) {
            throw new IOException("原生守护进程暂支持已验证的 Android 17 arm64 ABI");
        }
        File executable = File.createTempFile("native-ovl-", ".bin", context.getCacheDir());
        try {
            try (InputStream input = context.getAssets().open("arm64-v8a/ovl");
                 FileOutputStream output = new FileOutputStream(executable)) {
                byte[] data = new byte[16 * 1024];
                for (int n; (n = input.read(data)) != -1;) output.write(data, 0, n);
            }
            String dir = quote(DIRECTORY);
            String install = "umask 077; if [ ! -d " + dir + " ]; then mkdir -m 700 " + dir + "; fi; "
                    + "[ ! -L " + dir + " ] && [ \"$(stat -c %u " + dir + ")\" = 0 ] && chmod 700 " + dir
                    + " && rm -f " + dir + "/ovl.new " + dir + "/ovl.sock " + dir + "/visible"
                    + " && cp " + quote(executable.getAbsolutePath()) + " " + dir + "/ovl.new"
                    + " && chmod 755 " + dir + "/ovl.new && mv -f " + dir + "/ovl.new " + dir + "/ovl && echo SKS_READY";
            if (!RootShell.exec(install, 5000).contains("SKS_READY")) throw new IOException("无法安装原生守护进程");
        } finally {
            executable.delete();
        }
        NativeOverlay overlay = new NativeOverlay(RootShell.stream("exec " + quote(DIRECTORY + "/ovl")
                + " --dir " + quote(panelDirectory.getAbsolutePath()) + " --socket " + quote(DIRECTORY + "/ovl.sock")
                + " --app-pid " + android.os.Process.myPid() + " --app-uid " + android.os.Process.myUid()), events);
        try {
            overlay.ready.await(5, TimeUnit.SECONDS);
            if (overlay.started && overlay.process.isAlive()) return overlay;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
        overlay.close();
        throw new IOException("原生图层初始化失败");
    }

    private void read(Events events) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                JSONObject message;
                try { message = new JSONObject(line); }
                catch (JSONException ignored) {
                    Log.w(TAG, line);
                    continue;
                }
                int x = message.optInt("x"), y = message.optInt("y");
                switch (message.optString("event")) {
                    case "ready": started = true; ready.countDown(); break;
                    case "action": events.onAction(x); break;
                    case "layout": events.onLayout(x != 0, y); break;
                    case "drop": events.onDrop(x, y); break;
                    case "key": events.onKey(x); break;
                    case "visibility": events.onVisibility(this, x != 0); break;
                    default: break;
                }
            }
        } catch (IOException error) {
            if (!closed) Log.w(TAG, "原生守护进程管道关闭", error);
        } finally {
            ready.countDown();
            if (started && !closed) events.onExit(this);
        }
    }

    synchronized void send(String json) {
        if (closed || !process.isAlive()) return;
        try {
            process.getOutputStream().write((json + '\n').getBytes(StandardCharsets.UTF_8));
            process.getOutputStream().flush();
        } catch (IOException ignored) { }
    }

    boolean isAlive() { return !closed && process.isAlive(); }

    @Override public synchronized void close() {
        send("{\"command\":\"stop\"}");
        closed = true;
        try { process.getOutputStream().close(); } catch (IOException ignored) { }
        process.destroy();
    }

    static String quote(String value) { return "'" + value.replace("'", "'\\''") + "'"; }
}
