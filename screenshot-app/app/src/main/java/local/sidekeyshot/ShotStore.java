package local.sidekeyshot;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * 截图存放：只写应用私有目录（Android/data/<pkg>/files/shots）。
 * 不写相册、不插 MediaStore —— 否则微信这类监听相册的 App 会立刻弹出“截图分享”浮层。
 */
final class ShotStore {
    private static final String FOLDER = "shots";

    private ShotStore() { }

    static File dir(Context context) {
        File base = context.getExternalFilesDir(null);
        if (base == null) base = context.getFilesDir();
        File folder = new File(base, FOLDER);
        //noinspection ResultOfMethodCallIgnored
        folder.mkdirs();
        return folder;
    }

    static File save(Context context, byte[] png) throws IOException {
        File target = new File(dir(context), "shot-" + System.currentTimeMillis() + ".png");
        try (FileOutputStream output = new FileOutputStream(target)) {
            output.write(png);
        }
        return target;
    }

    /** 最新的在前。 */
    static List<File> list(Context context) {
        File[] files = dir(context).listFiles((folder, name) -> name.endsWith(".png"));
        List<File> result = new ArrayList<>();
        if (files != null) {
            Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
            result.addAll(Arrays.asList(files));
        }
        return result;
    }

    static File find(Context context, String name) {
        if (name == null || name.contains("/") || name.contains("..") || !name.endsWith(".png")) {
            return null;
        }
        File file = new File(dir(context), name);
        return file.isFile() ? file : null;
    }

    static int clear(Context context) {
        int removed = 0;
        for (File file : list(context)) {
            if (file.delete()) removed++;
        }
        return removed;
    }
}
