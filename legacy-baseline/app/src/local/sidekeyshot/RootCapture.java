package local.sidekeyshot;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/** root 层截屏：让 su 以 uid 0 运行 screencap，把 PNG 落到应用私有目录后读走。 */
final class RootCapture {
    private static final byte[] PNG_HEADER = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};

    private RootCapture() { }

    static byte[] grab(Context context) throws IOException {
        File cache = new File(context.getCacheDir(), "capture");
        if (!cache.isDirectory() && !cache.mkdirs()) {
            throw new IOException("无法创建截图暂存目录");
        }
        String name = "shot-" + System.nanoTime() + ".png";
        IOException first = null;
        File[] candidates = {new File(cache, name), new File("/data/local/tmp", name)};
        for (File target : candidates) {
            try {
                return capture(target);
            } catch (IOException error) {
                first = error;
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
        }
        throw first == null ? new IOException("root 截屏失败") : first;
    }

    private static byte[] capture(File target) throws IOException {
        String path = target.getAbsolutePath();
        String output = RootShell.exec(
                "screencap -p " + path + " ; chmod 644 " + path + " 2>/dev/null", 12_000);
        if (!target.isFile()) {
            throw new IOException(detail(output, "screencap 没有生成截图文件"));
        }
        byte[] png;
        long size = target.length();
        try (FileInputStream input = new FileInputStream(target)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream(size > 0 ? (int) size : 8192);
            byte[] chunk = new byte[16384];
            int read;
            while ((read = input.read(chunk)) > 0) buffer.write(chunk, 0, read);
            png = buffer.toByteArray();
        } finally {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
        }
        if (png.length < 45) throw new IOException("截图为空，屏幕可能已锁定");
        for (int i = 0; i < PNG_HEADER.length; i++) {
            if (png[i] != PNG_HEADER[i]) throw new IOException("截图数据不是有效的 PNG");
        }
        return png;
    }

    private static String detail(String output, String fallback) {
        if (output == null) return fallback;
        StringBuilder builder = new StringBuilder();
        for (String line : output.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (builder.length() > 0) builder.append(' ');
            builder.append(trimmed);
            if (builder.length() > 90) break;
        }
        return builder.length() == 0 ? fallback : builder.toString();
    }
}
