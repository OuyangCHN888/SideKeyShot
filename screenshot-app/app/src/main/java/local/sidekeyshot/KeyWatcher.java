package local.sidekeyshot;

import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** root 层按键监听：su 跑 getevent -l，解析 /dev/input 的 EV_KEY 事件。 */
final class KeyWatcher implements AutoCloseable {
    private static final String TAG = "SideKeyShot";
    interface Listener {
        void onKey(String name);
    }

    private static final Pattern KEY_EVENT = Pattern.compile(
            "EV_KEY\\s+(KEY_[A-Z0-9_]+|BTN_[A-Z0-9_]+)\\s+(DOWN|UP|REPEAT)");

    private final Listener listener;
    private volatile boolean closed;
    private Process process;
    private Thread thread;

    KeyWatcher(Listener listener) {
        this.listener = listener;
    }

    void start() {
        if (thread != null) return;
        thread = new Thread(this::loop, "SideKeyShot-keys");
        thread.setDaemon(true);
        thread.start();
    }

    private void loop() {
        while (!closed) {
            Process running;
            try {
                running = RootShell.stream("getevent -l");
            } catch (IOException error) {
                Log.w(TAG, "无法启动 getevent: " + error.getMessage());
                return;
            }
            Log.i(TAG, "getevent 已启动");
            synchronized (this) {
                if (closed) {
                    running.destroy();
                    return;
                }
                process = running;
            }
            String previous = null;
            long previousAt = 0;
            int unknown = 0;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(running.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while (!closed && (line = reader.readLine()) != null) {
                    Matcher matcher = KEY_EVENT.matcher(line);
                    if (!matcher.find()) {
                        if (unknown++ < 4) Log.i(TAG, "getevent: " + line);
                        continue;
                    }
                    if (!"DOWN".equals(matcher.group(2))) continue;
                    String name = matcher.group(1);
                    long now = SystemClock.elapsedRealtime();
                    if (name.equals(previous) && now - previousAt < 400) continue;
                    previous = name;
                    previousAt = now;
                    Log.i(TAG, "按键 " + name);
                    listener.onKey(name);
                }
            } catch (IOException error) {
                Log.w(TAG, "getevent 读取中断: " + error.getMessage());
            } finally {
                synchronized (this) {
                    if (process == running) process = null;
                }
                running.destroy();
            }
            if (closed) return;
            try {
                Thread.sleep(1200);
            } catch (InterruptedException interrupted) {
                return;
            }
        }
    }

    @Override public synchronized void close() {
        closed = true;
        if (process != null) process.destroy();
        if (thread != null) thread.interrupt();
    }
}
