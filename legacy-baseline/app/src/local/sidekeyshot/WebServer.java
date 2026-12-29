package local.sidekeyshot;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 网页看图：热点 + 浏览器。
 * 页面用 JS 轮询 /list 增量更新，不整页刷新（不闪）；缩略图走磁盘缓存。
 */
final class WebServer implements AutoCloseable {
    static final int PORT = 8899;

    private final Context context;
    private final Set<String> counted = Collections.synchronizedSet(new HashSet<>());
    private volatile boolean closed;
    private ServerSocket server;
    private Thread thread;

    WebServer(Context context) {
        this.context = context.getApplicationContext();
    }

    void start() throws IOException {
        ServerSocket socket = new ServerSocket();
        socket.setReuseAddress(true);
        socket.bind(new java.net.InetSocketAddress(PORT), 8);
        server = socket;
        thread = new Thread(this::accept, "SideKeyShot-web");
        thread.setDaemon(true);
        thread.start();
    }

    private void accept() {
        while (!closed) {
            try (Socket client = server.accept()) {
                client.setSoTimeout(8000);
                handle(client);
            } catch (IOException error) {
                if (!closed) {
                    try {
                        Thread.sleep(200);
                    } catch (InterruptedException interrupted) {
                        return;
                    }
                }
            }
        }
    }

    private void handle(Socket client) throws IOException {
        InputStream input = client.getInputStream();
        StringBuilder head = new StringBuilder();
        int b;
        while ((b = input.read()) != -1) {
            head.append((char) b);
            int n = head.length();
            if (n >= 4 && head.charAt(n - 4) == '\r' && head.charAt(n - 3) == '\n'
                    && head.charAt(n - 2) == '\r' && head.charAt(n - 1) == '\n') break;
            if (n > 8192) break;
        }
        String request = head.toString();
        String path = "/";
        String[] parts = request.split("\r\n", 2)[0].split(" ");
        if (parts.length >= 2) path = parts[1];

        OutputStream output = new java.io.BufferedOutputStream(client.getOutputStream());
        try {
            if (path.startsWith("/list")) {
                listing(output);
            } else if (path.equals("/") || path.startsWith("/?")) {
                text(output, "200 OK", "text/html; charset=utf-8", PAGE);
            } else if (path.startsWith("/thumb/")) {
                image(output, decode(path.substring(7).split("\\?")[0]), true, false);
            } else if (path.startsWith("/shot/")) {
                String rest = path.substring(6);
                boolean download = rest.contains("dl=1");
                image(output, decode(rest.split("\\?")[0]), false, download);
            } else {
                text(output, "404 Not Found", "text/plain; charset=utf-8", "not found");
            }
        } finally {
            output.flush();
        }
    }

    private static String decode(String value) {
        try {
            return java.net.URLDecoder.decode(value.trim(), "UTF-8");
        } catch (Exception error) {
            return value;
        }
    }

    private void listing(OutputStream output) throws IOException {
        List<File> files = ShotStore.list(context);
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < files.size() && i < 200; i++) {
            File file = files.get(i);
            if (i > 0) json.append(',');
            json.append("{\"n\":\"").append(file.getName())
                    .append("\",\"t\":").append(file.lastModified() / 1000L).append('}');
        }
        json.append(']');
        text(output, "200 OK", "application/json; charset=utf-8", json.toString());
    }

    private void image(OutputStream output, String name, boolean thumbnail, boolean download)
            throws IOException {
        File file = ShotStore.find(context, name);
        if (file == null) {
            text(output, "404 Not Found", "text/plain; charset=utf-8", "gone");
            return;
        }
        if (thumbnail) {
            byte[] bytes = thumbnail(file);
            output.write(header("200 OK", "image/jpeg", bytes.length, false, null));
            output.write(bytes);
            return;
        }
        byte[] bytes = readAll(file);
        output.write(header("200 OK", "image/png", bytes.length, download, name));
        output.write(bytes);
        if (counted.add(name)) {
            SharedPreferences preferences =
                    context.getSharedPreferences(ShotService.PREFS, Context.MODE_PRIVATE);
            preferences.edit().putInt("sent", preferences.getInt("sent", 0) + 1).apply();
            ShotService service = ShotService.instance;
            if (service != null) service.refreshCounters();
        }
    }

    /** 缩略图磁盘缓存，避免每次都解码整张 PNG。 */
    private byte[] thumbnail(File source) throws IOException {
        File cacheDir = new File(context.getCacheDir(), "thumbs");
        //noinspection ResultOfMethodCallIgnored
        cacheDir.mkdirs();
        File cache = new File(cacheDir, source.getName() + ".jpg");
        if (cache.isFile() && cache.lastModified() >= source.lastModified()) {
            return readAll(cache);
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 4;
        Bitmap bitmap = BitmapFactory.decodeFile(source.getAbsolutePath(), options);
        if (bitmap == null) throw new IOException("decode failed");
        int width = 360;
        int height = Math.max(1, bitmap.getHeight() * width / bitmap.getWidth());
        Bitmap scaled = Bitmap.createScaledBitmap(bitmap, width, height, true);
        bitmap.recycle();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        scaled.compress(Bitmap.CompressFormat.JPEG, 78, buffer);
        scaled.recycle();
        byte[] bytes = buffer.toByteArray();
        try (FileOutputStream out = new FileOutputStream(cache)) {
            out.write(bytes);
        }
        return bytes;
    }

    private static byte[] readAll(File file) throws IOException {
        try (InputStream input = new FileInputStream(file)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream((int) file.length());
            byte[] chunk = new byte[16 * 1024];
            int n;
            while ((n = input.read(chunk)) > 0) buffer.write(chunk, 0, n);
            return buffer.toByteArray();
        }
    }

    private static byte[] header(String status, String type, int length,
                                 boolean attachment, String name) {
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(status).append("\r\n")
                .append("Content-Type: ").append(type).append("\r\n")
                .append("Content-Length: ").append(length).append("\r\n")
                .append("Cache-Control: no-store\r\n");
        if (attachment && name != null) {
            head.append("Content-Disposition: attachment; filename=\"").append(name).append("\"\r\n");
        }
        head.append("Connection: close\r\n\r\n");
        return head.toString().getBytes(StandardCharsets.US_ASCII);
    }

    private static void text(OutputStream output, String status, String type, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        output.write(header(status, type, bytes.length, false, null));
        output.write(bytes);
    }

    static int clearFolder(Context context) {
        int removed = ShotStore.clear(context);
        removed += clearLegacyGallery(context);
        SharedPreferences preferences =
                context.getSharedPreferences(ShotService.PREFS, Context.MODE_PRIVATE);
        preferences.edit().putInt("sent", 0).apply();
        return removed;
    }

    private static int clearLegacyGallery(Context context) {
        int removed = 0;
        android.content.ContentResolver resolver = context.getContentResolver();
        List<Long> ids = new ArrayList<>();
        try (android.database.Cursor cursor = resolver.query(
                android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                new String[]{android.provider.MediaStore.Images.Media._ID},
                android.provider.MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?",
                new String[]{"Pictures/SideKeyShot%"}, null)) {
            if (cursor != null) {
                while (cursor.moveToNext()) ids.add(cursor.getLong(0));
            }
        } catch (RuntimeException ignored) {
            return 0;
        }
        for (long id : ids) {
            android.net.Uri uri = android.content.ContentUris.withAppendedId(
                    android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
            try {
                if (resolver.delete(uri, null, null) > 0) removed++;
            } catch (RuntimeException ignored) {
                // 不是本应用写入的条目删不掉
            }
        }
        return removed;
    }

    static List<String[]> endpoints() {
        List<String[]> result = new ArrayList<>();
        try {
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!network.isUp() || network.isLoopback()) continue;
                String name = network.getName();
                if (isCellular(name)) continue;
                for (InetAddress address : Collections.list(network.getInetAddresses())) {
                    if (address instanceof Inet4Address && address.isSiteLocalAddress()) {
                        result.add(new String[]{name, address.getHostAddress()});
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    private static boolean isCellular(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.startsWith("rmnet") || lower.startsWith("ccmni") || lower.startsWith("p2p")
                || lower.startsWith("vgate") || lower.startsWith("dummy") || lower.startsWith("ip6tnl")
                || lower.startsWith("tun") || lower.startsWith("clat");
    }

    static boolean isHotspot(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.startsWith("ap") || lower.startsWith("swlan") || lower.startsWith("softap")
                || lower.startsWith("wlan") || lower.startsWith("eth");
    }

    static List<String> addresses() {
        List<String> result = new ArrayList<>();
        for (String[] endpoint : endpoints()) {
            if (!result.contains(endpoint[1])) result.add(endpoint[1]);
        }
        return result;
    }

    static String describe(String address) {
        return String.format(Locale.ROOT, "http://%s:%d/", address, PORT);
    }

    @Override public void close() {
        closed = true;
        if (server != null) {
            try {
                server.close();
            } catch (IOException ignored) { }
            server = null;
        }
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
    }

    /** 网页端页面（源码见 web/index.html，这里是转义后的字符串常量；改页面请改 HTML 后重新生成）。 */
    private static final String PAGE = ""
            + "<!doctype html>\n"
            + "<html lang=\"zh\"><head><meta charset=\"utf-8\">\n"
            + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,viewport-fit=cover\">\n"
            + "<meta name=\"color-scheme\" content=\"dark light\">\n"
            + "<meta name=\"theme-color\" content=\"#0a0a0c\">\n"
            + "<title>侧键截图</title>\n"
            + "<style>\n"
            + ":root{--bg:#0a0a0c;--s1:#17171b;--s2:#222228;--tx:#f5f5f7;--mu:#8e8e93;--ln:rgba(255,255,255,.09);--ac:#0a84ff;--ok:#30d158;--bad:#ff453a;--glass:rgba(16,16,20,.74)}\n"
            + "@media(prefers-color-scheme:light){:root{--bg:#f2f2f7;--s1:#fff;--s2:#e6e6ec;--tx:#1c1c1e;--mu:#6e6e73;--ln:rgba(0,0,0,.08);--ac:#007aff;--ok:#1fa84a;--bad:#ff3b30;--glass:rgba(250,250,252,.76)}}\n"
            + "*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}\n"
            + "html,body{margin:0}\n"
            + "body{background:var(--bg);color:var(--tx);font:15px/1.45 -apple-system,BlinkMacSystemFont,'SF Pro Text','PingFang SC','Noto Sans SC',system-ui,sans-serif;-webkit-font-smoothing:antialiased;padding-bottom:calc(96px + env(safe-area-inset-bottom))}\n"
            + "button{font:inherit;color:inherit;border:0;background:none;cursor:pointer;padding:0}\n"
            + "header{position:sticky;top:0;z-index:20;display:flex;align-items:center;justify-content:space-between;gap:12px;padding:calc(10px + env(safe-area-inset-top)) 16px 10px;background:var(--glass);-webkit-backdrop-filter:saturate(180%) blur(22px);backdrop-filter:saturate(180%) blur(22px);border-bottom:1px solid var(--ln)}\n"
            + ".brand{min-width:0}\n"
            + ".brand h1{margin:0;font-size:20px;font-weight:700;letter-spacing:.2px;line-height:1.2}\n"
            + ".brand p{margin:1px 0 0;font-size:12px;color:var(--mu)}\n"
            + ".h-l,.h-r{display:flex;align-items:center;gap:10px}\n"
            + ".txt{color:var(--ac);font-size:16px;padding:6px 2px;display:none}\n"
            + ".pill{height:32px;padding:0 16px;border-radius:99px;background:var(--s2);font-size:14px;font-weight:600;transition:transform .15s}\n"
            + ".pill:active{transform:scale(.95)}\n"
            + ".live{display:flex;align-items:center;gap:6px;font-size:12px;color:var(--mu)}\n"
            + ".live i{width:7px;height:7px;border-radius:50%;background:var(--ok);box-shadow:0 0 0 3px rgba(48,209,88,.18);animation:pulse 2.4s infinite}\n"
            + ".live.off i{background:var(--bad);box-shadow:0 0 0 3px rgba(255,69,58,.2);animation:none}\n"
            + "@keyframes pulse{50%{box-shadow:0 0 0 6px rgba(48,209,88,0)}}\n"
            + ".offline{display:none;margin:10px 12px 0;padding:10px 14px;border-radius:14px;background:rgba(255,69,58,.14);color:var(--bad);font-size:13px;text-align:center}\n"
            + "body.off .offline{display:block}\n"
            + "#grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(112px,1fr));gap:6px;padding:12px}\n"
            + ".tile{position:relative;aspect-ratio:9/19;border-radius:14px;overflow:hidden;background:var(--s1);cursor:pointer;-webkit-touch-callout:none;-webkit-user-select:none;user-select:none;transition:transform .18s cubic-bezier(.2,.8,.2,1),box-shadow .18s;box-shadow:0 0 0 1px var(--ln) inset}\n"
            + ".tile img{width:100%;height:100%;object-fit:cover;display:block;pointer-events:none;opacity:0;transition:opacity .35s}\n"
            + ".tile img.ok{opacity:1}\n"
            + ".tile::after{content:'';position:absolute;inset:auto 0 0 0;height:46%;background:linear-gradient(transparent,rgba(0,0,0,.55));pointer-events:none}\n"
            + ".time{position:absolute;left:9px;bottom:7px;z-index:2;font-size:11px;font-weight:600;color:#fff;text-shadow:0 1px 3px rgba(0,0,0,.5)}\n"
            + ".chk{position:absolute;right:7px;top:7px;z-index:2;width:24px;height:24px;border-radius:50%;border:2px solid rgba(255,255,255,.92);background:rgba(0,0,0,.28);display:none;align-items:center;justify-content:center}\n"
            + ".chk svg{width:14px;height:14px;opacity:0;stroke:#fff;stroke-width:3.2;fill:none;stroke-linecap:round;stroke-linejoin:round}\n"
            + "body.selecting .chk{display:flex}\n"
            + ".tile.sel{transform:scale(.93);box-shadow:0 0 0 3px var(--ac)}\n"
            + ".tile.sel .chk{background:var(--ac);border-color:var(--ac)}\n"
            + ".tile.sel .chk svg{opacity:1}\n"
            + ".tile.pop{animation:pop .45s cubic-bezier(.2,.9,.3,1.2)}\n"
            + "@keyframes pop{from{opacity:0;transform:scale(.8)}}\n"
            + ".empty{display:none;flex-direction:column;align-items:center;text-align:center;color:var(--mu);padding:14vh 32px 0}\n"
            + ".empty.show{display:flex}\n"
            + ".empty svg{width:96px;height:auto;margin-bottom:22px;color:var(--mu)}\n"
            + ".empty h2{margin:0 0 6px;font-size:18px;color:var(--tx);font-weight:650}\n"
            + ".empty p{margin:0;font-size:14px}\n"
            + "@keyframes blink{50%{opacity:.25}}\n"
            + ".dock{position:fixed;left:50%;bottom:calc(18px + env(safe-area-inset-bottom));z-index:30;display:flex;align-items:center;gap:14px;padding:8px 8px 8px 20px;border-radius:99px;background:var(--glass);-webkit-backdrop-filter:saturate(180%) blur(24px);backdrop-filter:saturate(180%) blur(24px);box-shadow:0 10px 40px rgba(0,0,0,.35),0 0 0 1px var(--ln);transform:translate(-50%,220%);opacity:0;pointer-events:none;transition:transform .35s cubic-bezier(.2,.9,.3,1),opacity .25s;white-space:nowrap}\n"
            + "body.selecting .dock{transform:translate(-50%,0);opacity:1;pointer-events:auto}\n"
            + ".dock span{font-size:14px;color:var(--mu)}\n"
            + ".dock b{color:var(--tx)}\n"
            + ".cta{height:42px;padding:0 24px;border-radius:99px;background:var(--ac);color:#fff;font-weight:650;font-size:15px;transition:transform .15s,opacity .2s}\n"
            + ".cta:active{transform:scale(.95)}\n"
            + ".cta:disabled{opacity:.4}\n"
            + ".toast{position:fixed;left:50%;top:calc(66px + env(safe-area-inset-top));z-index:60;padding:9px 18px;border-radius:99px;background:var(--glass);-webkit-backdrop-filter:blur(20px);backdrop-filter:blur(20px);box-shadow:0 6px 24px rgba(0,0,0,.3),0 0 0 1px var(--ln);font-size:14px;font-weight:600;opacity:0;transform:translate(-50%,-14px);transition:.3s;pointer-events:none}\n"
            + ".toast.show{opacity:1;transform:translate(-50%,0)}\n"
            + ".viewer{position:fixed;inset:0;z-index:50;background:rgba(0,0,0,.94);-webkit-backdrop-filter:blur(30px);backdrop-filter:blur(30px);display:none;overflow:hidden;touch-action:none}\n"
            + ".viewer.show{display:block;animation:fade .22s}\n"
            + "@keyframes fade{from{opacity:0}}\n"
            + ".track{display:flex;width:300%;height:100%;transform:translateX(-33.3333%)}\n"
            + ".track.anim{transition:transform .26s cubic-bezier(.2,.8,.2,1)}\n"
            + ".slide{flex:0 0 33.3333%;height:100%;display:flex;align-items:center;justify-content:center;padding:calc(64px + env(safe-area-inset-top)) 0 calc(92px + env(safe-area-inset-bottom))}\n"
            + ".slide img{max-width:100%;max-height:100%;object-fit:contain;border-radius:10px;-webkit-user-select:none;user-select:none;-webkit-touch-callout:none}\n"
            + ".vtop,.vbot{position:absolute;left:0;right:0;display:flex;align-items:center;justify-content:space-between;padding:0 16px;color:#fff;z-index:3}\n"
            + ".vtop{top:0;height:calc(60px + env(safe-area-inset-top));padding-top:env(safe-area-inset-top);background:linear-gradient(rgba(0,0,0,.6),transparent)}\n"
            + ".vbot{bottom:0;justify-content:center;gap:12px;height:calc(88px + env(safe-area-inset-bottom));padding-bottom:env(safe-area-inset-bottom);background:linear-gradient(transparent,rgba(0,0,0,.6))}\n"
            + ".round{width:38px;height:38px;border-radius:50%;background:rgba(255,255,255,.16);display:flex;align-items:center;justify-content:center;-webkit-backdrop-filter:blur(12px);backdrop-filter:blur(12px)}\n"
            + ".round svg{width:18px;height:18px;stroke:#fff;stroke-width:2.4;fill:none;stroke-linecap:round;stroke-linejoin:round}\n"
            + ".vtitle{text-align:center;font-size:14px;font-weight:600;line-height:1.3}\n"
            + ".vtitle small{display:block;font-weight:400;opacity:.65;font-size:12px}\n"
            + ".vbot .cta{min-width:160px}\n"
            + ".nav{position:absolute;top:50%;z-index:3;width:46px;height:46px;margin-top:-23px;border-radius:50%;background:rgba(255,255,255,.14);display:none;align-items:center;justify-content:center}\n"
            + ".nav svg{width:20px;height:20px;stroke:#fff;stroke-width:2.4;fill:none;stroke-linecap:round;stroke-linejoin:round}\n"
            + ".nav.l{left:18px}.nav.r{right:18px}\n"
            + "@media(hover:hover) and (min-width:760px){.nav.on{display:flex}#grid{grid-template-columns:repeat(auto-fill,minmax(150px,1fr));gap:10px;padding:18px max(18px,calc((100vw - 1280px)/2))}header{padding-left:max(18px,calc((100vw - 1280px)/2 + 18px));padding-right:max(18px,calc((100vw - 1280px)/2 + 18px))}}\n"
            + "</style></head><body>\n"
            + "<header>\n"
            + "<div class=\"h-l\"><button class=\"txt\" id=\"cancel\">取消</button><div class=\"brand\"><h1 id=\"title\">侧键截图</h1><p id=\"sub\">0 张截图</p></div></div>\n"
            + "<div class=\"h-r\"><span class=\"live\" id=\"live\"><i></i><b>实时</b></span><button class=\"pill\" id=\"selbtn\">选择</button></div>\n"
            + "</header>\n"
            + "<div class=\"offline\">与手机的连接断开了，正在重连…</div>\n"
            + "<div id=\"grid\"></div>\n"
            + "<div class=\"empty\" id=\"empty\">\n"
            + "<svg viewBox=\"0 0 96 150\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"3\"><rect x=\"14\" y=\"6\" width=\"68\" height=\"138\" rx=\"16\"/><path d=\"M38 17h20\" stroke-linecap=\"round\"/><rect x=\"85\" y=\"48\" width=\"6\" height=\"30\" rx=\"3\" stroke=\"none\" style=\"fill:var(--ac);animation:blink 1.8s infinite\"/></svg>\n"
            + "<h2>还没有截图</h2><p>按一下手机侧键，截图会立刻出现在这里</p>\n"
            + "</div>\n"
            + "<div class=\"dock\" id=\"dock\"><span>已选 <b id=\"n\">0</b> 张</span><button class=\"cta\" id=\"dl\" disabled>下载</button></div>\n"
            + "<div class=\"toast\" id=\"toast\"></div>\n"
            + "<div class=\"viewer\" id=\"viewer\">\n"
            + "<div class=\"vtop\"><button class=\"round\" id=\"vclose\" aria-label=\"关闭\"><svg viewBox=\"0 0 24 24\"><path d=\"M6 6l12 12M18 6L6 18\"/></svg></button><div class=\"vtitle\" id=\"vtitle\"></div><span style=\"width:38px\"></span></div>\n"
            + "<div class=\"track\" id=\"track\"><div class=\"slide\"><img id=\"ip\" alt=\"\"></div><div class=\"slide\"><img id=\"ic\" alt=\"\"></div><div class=\"slide\"><img id=\"in\" alt=\"\"></div></div>\n"
            + "<button class=\"nav l\" id=\"prev\"><svg viewBox=\"0 0 24 24\"><path d=\"M15 5l-7 7 7 7\"/></svg></button>\n"
            + "<button class=\"nav r\" id=\"next\"><svg viewBox=\"0 0 24 24\"><path d=\"M9 5l7 7-7 7\"/></svg></button>\n"
            + "<div class=\"vbot\"><button class=\"cta\" id=\"save\">保存这张</button></div>\n"
            + "</div>\n"
            + "<script>\n"
            + "const $=s=>document.getElementById(s),grid=$('grid');\n"
            + "let items=[],nodes=new Map(),sel=new Set(),selecting=false,first=true,fails=0,vi=-1,lp=false,tt;\n"
            + "const CHECK='<svg viewBox=\"0 0 24 24\"><path d=\"M5 12.5l4.5 4.5L19 7.5\"/></svg>';\n"
            + "function p2(x){return String(x).padStart(2,'0')}\n"
            + "function fmt(t){const d=new Date(t*1000),n=new Date(),s=(n-d)/1000,hm=p2(d.getHours())+':'+p2(d.getMinutes());\n"
            + "if(s<60)return'刚刚';if(d.toDateString()===n.toDateString())return hm;return(d.getMonth()+1)+'月'+d.getDate()+'日 '+hm}\n"
            + "function toast(m){const e=$('toast');e.textContent=m;e.classList.add('show');clearTimeout(tt);tt=setTimeout(()=>e.classList.remove('show'),1900)}\n"
            + "function ui(){document.body.classList.toggle('selecting',selecting);\n"
            + "$('title').textContent=selecting?(sel.size?'已选 '+sel.size+' 项':'选择项目'):'侧键截图';\n"
            + "$('sub').style.display=selecting?'none':'';$('sub').textContent=items.length+' 张截图';\n"
            + "$('cancel').style.display=selecting?'block':'none';$('live').style.display=selecting?'none':'';\n"
            + "$('selbtn').textContent=selecting?(sel.size&&sel.size===items.length?'全不选':'全选'):'选择';\n"
            + "$('selbtn').style.display=items.length||selecting?'':'none';\n"
            + "$('n').textContent=sel.size;$('dl').disabled=!sel.size;$('dl').textContent=sel.size>1?'下载 '+sel.size+' 张':'下载';\n"
            + "$('empty').classList.toggle('show',!items.length)}\n"
            + "function mark(el,on){el.classList.toggle('sel',on)}\n"
            + "function toggle(n){const on=!sel.has(n);on?sel.add(n):sel.delete(n);mark(nodes.get(n),on);ui()}\n"
            + "function mk(it){const d=document.createElement('div');d.className='tile';d.dataset.n=it.n;\n"
            + "d.innerHTML='<img alt=\"\" draggable=\"false\" decoding=\"async\"><span class=\"time\"></span><span class=\"chk\">'+CHECK+'</span>';\n"
            + "const im=d.firstChild;im.onload=()=>im.classList.add('ok');im.src='/thumb/'+it.n;\n"
            + "let timer;const stop=()=>clearTimeout(timer);\n"
            + "d.addEventListener('pointerdown',()=>{lp=false;timer=setTimeout(()=>{lp=true;if(navigator.vibrate)navigator.vibrate(12);\n"
            + "if(!selecting){selecting=true;}if(!sel.has(it.n))toggle(it.n);else ui()},480)});\n"
            + "['pointerup','pointerleave','pointercancel'].forEach(e=>d.addEventListener(e,stop));\n"
            + "d.addEventListener('contextmenu',e=>e.preventDefault());\n"
            + "d.addEventListener('click',()=>{if(lp){lp=false;return}\n"
            + "if(selecting)toggle(it.n);else openV(items.findIndex(x=>x.n===it.n))});\n"
            + "return d}\n"
            + "function render(list){const inc=new Set(list.map(x=>x.n));\n"
            + "for(const[n,el]of nodes)if(!inc.has(n)){el.remove();nodes.delete(n);sel.delete(n)}\n"
            + "let fresh=0;items=list;\n"
            + "list.forEach((it,i)=>{let el=nodes.get(it.n);\n"
            + "if(!el){el=mk(it);nodes.set(it.n,el);if(!first){el.classList.add('pop');fresh++}}\n"
            + "el.querySelector('.time').textContent=fmt(it.t);\n"
            + "if(grid.children[i]!==el)grid.insertBefore(el,grid.children[i]||null)});\n"
            + "if(fresh)toast('收到 '+fresh+' 张新截图');\n"
            + "first=false;if(vi>=items.length)closeV();ui()}\n"
            + "async function poll(){try{const r=await fetch('/list',{cache:'no-store'});render(await r.json());\n"
            + "fails=0;$('live').classList.remove('off');$('live').lastChild.textContent='实时';document.body.classList.remove('off')}\n"
            + "catch(e){if(++fails>=2){$('live').classList.add('off');$('live').lastChild.textContent='离线';document.body.classList.add('off')}}}\n"
            + "$('selbtn').onclick=()=>{if(!selecting){selecting=true;ui();return}\n"
            + "if(sel.size===items.length)sel.clear();else items.forEach(x=>sel.add(x.n));\n"
            + "nodes.forEach((el,n)=>mark(el,sel.has(n)));ui()};\n"
            + "$('cancel').onclick=()=>{selecting=false;sel.clear();nodes.forEach(el=>mark(el,false));ui()};\n"
            + "function download(list){list.forEach((n,i)=>setTimeout(()=>{const f=document.createElement('iframe');\n"
            + "f.style.display='none';f.src='/shot/'+n+'?dl=1';document.body.appendChild(f);setTimeout(()=>f.remove(),60000)},i*450));\n"
            + "toast('开始下载 '+list.length+' 张')}\n"
            + "$('dl').onclick=()=>{if(sel.size)download([...sel])};\n"
            + "$('save').onclick=()=>{if(items[vi])download([items[vi].n])};\n"
            + "const V=$('viewer'),T=$('track'),ip=$('ip'),ic=$('ic'),inn=$('in');let ft;\n"
            + "function th(i){return items[i]?'/thumb/'+items[i].n:''}\n"
            + "function lay(){const it=items[vi];if(!it)return;T.classList.remove('anim');T.style.transform='';\n"
            + "ip.src=th(vi-1);inn.src=th(vi+1);ip.style.visibility=items[vi-1]?'':'hidden';inn.style.visibility=items[vi+1]?'':'hidden';\n"
            + "ic.src=th(vi);$('vtitle').innerHTML=(vi+1)+' / '+items.length+'<small>'+fmt(it.t)+'</small>';\n"
            + "$('prev').classList.toggle('on',vi>0);$('next').classList.toggle('on',vi<items.length-1);\n"
            + "clearTimeout(ft);const n=it.n,at=vi;ft=setTimeout(()=>{const g=new Image();g.onload=()=>{if(vi===at&&items[at]&&items[at].n===n)ic.src=g.src};g.src='/shot/'+n},220)}\n"
            + "function openV(i){if(i<0)return;vi=i;V.classList.add('show');document.body.style.overflow='hidden';lay()}\n"
            + "function closeV(){vi=-1;clearTimeout(ft);V.classList.remove('show');document.body.style.overflow='';ic.src=''}\n"
            + "function go(d){const j=vi+d;if(!items[j]){T.classList.add('anim');T.style.transform='';return}T.classList.add('anim');T.style.transform='translateX('+(d>0?-66.6667:0)+'%)';\n"
            + "setTimeout(()=>{vi=j;lay()},250)}\n"
            + "$('vclose').onclick=closeV;$('prev').onclick=()=>go(-1);$('next').onclick=()=>go(1);\n"
            + "addEventListener('keydown',e=>{if(vi<0)return;if(e.key==='Escape')closeV();else if(e.key==='ArrowLeft')go(-1);else if(e.key==='ArrowRight')go(1)});\n"
            + "let x0=0,y0=0,dx=0,dy=0,drag=false;\n"
            + "V.addEventListener('touchstart',e=>{if(e.target.closest('button'))return;drag=true;x0=e.touches[0].clientX;y0=e.touches[0].clientY;dx=dy=0;T.classList.remove('anim')},{passive:true});\n"
            + "V.addEventListener('touchmove',e=>{if(!drag)return;dx=e.touches[0].clientX-x0;dy=e.touches[0].clientY-y0;\n"
            + "if(Math.abs(dx)>=Math.abs(dy)){const edge=(dx>0&&!items[vi-1])||(dx<0&&!items[vi+1]);T.style.transform='translateX(calc(-33.3333% + '+(edge?dx/4:dx)+'px))'}\n"
            + "else if(dy>0)T.style.transform='translateY('+dy+'px)'},{passive:true});\n"
            + "V.addEventListener('touchend',()=>{if(!drag)return;drag=false;\n"
            + "if(Math.abs(dx)>=Math.abs(dy)&&Math.abs(dx)>60){go(dx<0?1:-1)}\n"
            + "else if(dy>110&&Math.abs(dx)<60)closeV();\n"
            + "else{T.classList.add('anim');T.style.transform=''}});\n"
            + "ui();poll();setInterval(poll,2000);setInterval(()=>items.forEach(it=>{const el=nodes.get(it.n);if(el)el.querySelector('.time').textContent=fmt(it.t)}),30000);\n"
            + "</script></body></html>";
}
