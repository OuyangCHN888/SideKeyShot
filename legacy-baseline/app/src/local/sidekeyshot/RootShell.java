package local.sidekeyshot;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** 通过 su 执行 root 命令。首次调用会探测可用的 su 方言。 */
final class RootShell {
    private static final String[][] BINARIES = {
            {"su"}, {"/system/bin/su"}, {"/system/xbin/su"}, {"/sbin/su"},
            {"/su/bin/su"}, {"/debug_ramdisk/su"}
    };
    private static final String[][] ARG_FORMS = {{"-c"}, {"0", "-c"}, {"root", "-c"}};

    private static String[] prefix;
    private static Boolean rooted;

    private RootShell() { }

    static synchronized boolean available() {
        if (rooted == null) {
            rooted = probe();
        }
        return rooted;
    }

    static synchronized void invalidate() {
        rooted = null;
        prefix = null;
    }

    static synchronized String dialect() {
        if (prefix == null) return "未授权";
        StringBuilder builder = new StringBuilder();
        for (String token : prefix) {
            if (builder.length() > 0) builder.append(' ');
            builder.append(token);
        }
        return builder.toString();
    }

    private static boolean probe() {
        for (String[] binary : BINARIES) {
            for (String[] form : ARG_FORMS) {
                String[] candidate = new String[binary.length + form.length];
                System.arraycopy(binary, 0, candidate, 0, binary.length);
                System.arraycopy(form, 0, candidate, binary.length, form.length);
                try {
                    String uid = exec(candidate, "id -u", 20_000).trim();
                    if (uid.matches("[0-9]{1,2}") && Integer.parseInt(uid) == 0) {
                        prefix = candidate;
                        return true;
                    }
                } catch (IOException | RuntimeException ignored) {
                    // 这个 su 方言不可用，换下一个
                }
            }
        }
        return false;
    }

    /** 执行一条 root 命令，返回合并后的 stdout/stderr。 */
    static String exec(String command, int timeoutMs) throws IOException {
        return exec(prefix(), command, timeoutMs);
    }

    /** 启动一条长驻 root 命令（如 getevent），调用方负责销毁进程。 */
    static Process stream(String command) throws IOException {
        return builder(command).start();
    }

    private static synchronized String[] prefix() throws IOException {
        if (!available()) throw new IOException("未获取 root 权限");
        return prefix;
    }

    private static ProcessBuilder builder(String command) throws IOException {
        List<String> tokens = new ArrayList<>();
        for (String token : prefix()) tokens.add(token);
        tokens.add(command);
        ProcessBuilder builder = new ProcessBuilder(tokens);
        builder.redirectErrorStream(true);
        return builder;
    }

    private static String exec(String[] pre, String command, int timeoutMs) throws IOException {
        List<String> tokens = new ArrayList<>();
        for (String token : pre) tokens.add(token);
        tokens.add(command);
        ProcessBuilder builder = new ProcessBuilder(tokens);
        builder.redirectErrorStream(true);
        Process process = builder.start();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        long deadline = System.currentTimeMillis() + timeoutMs;
        try (InputStream input = process.getInputStream()) {
            byte[] chunk = new byte[8192];
            while (true) {
                if (input.available() > 0 || !process.isAlive()) {
                    int read = input.read(chunk);
                    if (read < 0) break;
                    buffer.write(chunk, 0, read);
                } else if (System.currentTimeMillis() > deadline) {
                    process.destroy();
                    throw new IOException("root 命令超时");
                } else {
                    try {
                        Thread.sleep(15);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IOException("root 命令被中断");
                    }
                }
            }
        }
        try {
            process.waitFor(1, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return buffer.toString("UTF-8");
    }
}
