package local.sidekeyshot;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;

/**
 * 把截图直接发到 DeepSeek（OpenAI 兼容接口）拿解答。
 * 请求使用 SSE 流式返回：正文逐段回调，最终结果仍保留完整答案和费用估算。
 */
final class AiSolver {
    static final class Result {
        final String answer;
        final String error;
        final BigDecimal cost;
        final boolean cancelled;

        Result(String answer, String error, BigDecimal cost) {
            this(answer, error, cost, false);
        }

        Result(String answer, String error, BigDecimal cost, boolean cancelled) {
            this.answer = answer;
            this.error = error;
            this.cost = cost;
            this.cancelled = cancelled;
        }
    }

    interface StreamListener {
        void onThinking();

        /** 当前已经累计的原始正文，不含最终追加的参考来源。 */
        void onContent(String content);
    }

    private static final StreamListener NO_LISTENER = new StreamListener() {
        @Override public void onThinking() { }

        @Override public void onContent(String content) { }
    };

    /** 可跨线程调用 cancel() 的请求句柄；disconnect() 会打断正在等待的网络读取。 */
    static final class CancelToken {
        private volatile boolean cancelled;
        private volatile HttpURLConnection connection;
        private volatile InputStream responseStream;
        private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();

        boolean isCancelled() {
            return cancelled;
        }

        void cancel() {
            if (cancelled) return;
            cancelled = true;
            // close()/disconnect() 在部分 TLS 实现上可能等待读锁，放到独立线程，
            // 保证悬浮窗和 Activity 的取消操作立即返回。
            Thread closer = new Thread(this::closeResources, "sks-ai-cancel");
            closer.setDaemon(true);
            closer.start();
        }

        private void closeResources() {
            InputStream input = responseStream;
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {
                    // 关闭输入流只是中断读取的辅助手段，后续仍会关闭 socket。
                }
            }
            for (Socket socket : sockets) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                    // 正在关闭中的连接无需重复处理。
                }
            }
            HttpURLConnection current = connection;
            if (current != null) current.disconnect();
        }

        void bindSocket(Socket socket) {
            sockets.add(socket);
            if (cancelled) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                    // 请求已经进入取消流程。
                }
            }
        }

        private void bind(HttpURLConnection value) {
            connection = value;
            if (cancelled) value.disconnect();
        }

        private void bindResponse(InputStream value) {
            responseStream = value;
            if (cancelled) {
                try {
                    value.close();
                } catch (IOException ignored) {
                    // 连接已经处于取消流程。
                }
            }
        }

        private void detach(HttpURLConnection value) {
            if (connection == value) connection = null;
            responseStream = null;
            sockets.clear();
        }
    }

    /**
     * HttpsURLConnection 的阻塞读不会因为 disconnect() 立刻返回。
     * 包一层 SSLSocketFactory 记录底层 socket，取消时直接 close，才能打断 readLine()。
     */
    private static final class TrackingSSLSocketFactory extends SSLSocketFactory {
        private final SSLSocketFactory delegate;
        private final CancelToken cancellation;

        TrackingSSLSocketFactory(SSLSocketFactory delegate, CancelToken cancellation) {
            this.delegate = delegate;
            this.cancellation = cancellation;
        }

        private Socket track(Socket socket) {
            cancellation.bindSocket(socket);
            return socket;
        }

        @Override public String[] getDefaultCipherSuites() {
            return delegate.getDefaultCipherSuites();
        }

        @Override public String[] getSupportedCipherSuites() {
            return delegate.getSupportedCipherSuites();
        }

        @Override public Socket createSocket() throws IOException {
            return track(delegate.createSocket());
        }

        @Override public Socket createSocket(String host, int port) throws IOException {
            return track(delegate.createSocket(host, port));
        }

        @Override public Socket createSocket(String host, int port, InetAddress localHost, int localPort)
                throws IOException {
            return track(delegate.createSocket(host, port, localHost, localPort));
        }

        @Override public Socket createSocket(InetAddress host, int port) throws IOException {
            return track(delegate.createSocket(host, port));
        }

        @Override public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort)
                throws IOException {
            return track(delegate.createSocket(address, port, localAddress, localPort));
        }

        @Override public Socket createSocket(Socket socket, String host, int port, boolean autoClose)
                throws IOException {
            return track(delegate.createSocket(socket, host, port, autoClose));
        }
    }

    static final String DEFAULT_MODEL = "deepseek-flash";
    static final String DEFAULT_ENDPOINT = "https://api.deepseek.com/chat/completions";
    static final String WEB_SEARCH_SETTING = "ai_web_search";
    static final String THINKING_SETTING = "ai_thinking";
    static final String THINKING_EFFORT_SETTING = "ai_thinking_effort";
    static final String THINKING_LOW = "low";
    static final String THINKING_HIGH = "high";
    static final String THINKING_MAX = "max";
    static final int MAX_TOKENS = 1500;
    static final String DEFAULT_PROMPT = "解答这些题目：选择题和填空题只给题号和答案；解答题给题号、解题过程和答案。";
    private static final String LEGACY_PROMPT = "解答这些题目，只需要给我题号和答案就行";

    static String apiKey(Context context) {
        return prefs(context).getString("ai_key", "");
    }

    static boolean enabled(Context context) {
        return prefs(context).getBoolean("ai_enabled", true);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(ShotService.PREFS, Context.MODE_PRIVATE);
    }

    static String normalizeThinkingEffort(String value) {
        if (THINKING_LOW.equals(value)) return THINKING_LOW;
        if (THINKING_MAX.equals(value)) return THINKING_MAX;
        // minimal / medium / xhigh / ultra 等官方别名按 API 的映射归类。
        if ("minimal".equals(value)) return THINKING_LOW;
        if ("ultra".equals(value)) return THINKING_MAX;
        return THINKING_HIGH;
    }

    static String nextThinkingEffort(String value) {
        switch (normalizeThinkingEffort(value)) {
            case THINKING_LOW: return THINKING_HIGH;
            case THINKING_MAX: return THINKING_LOW;
            default: return THINKING_MAX;
        }
    }

    private static int maxTokens(boolean thinking, String effort) {
        if (!thinking) return MAX_TOKENS;
        if (THINKING_MAX.equals(effort)) return 32768;
        if (THINKING_LOW.equals(effort)) return 8192;
        return 16384;
    }

    static boolean supportsWebSearch(SharedPreferences settings) {
        return supportsWebSearch(settings.getString("ai_model", DEFAULT_MODEL),
                settings.getString("ai_endpoint", DEFAULT_ENDPOINT));
    }

    static boolean supportsWebSearch(String model, String endpoint) {
        if (!DEFAULT_MODEL.equals(model)) return false;
        try {
            URI url = URI.create(endpoint);
            return "https".equalsIgnoreCase(url.getScheme())
                    && "api.deepseek.com".equalsIgnoreCase(url.getHost())
                    && ("/chat/completions".equals(url.getPath()) || "/v1/chat/completions".equals(url.getPath()));
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    static Result solve(Context context, java.util.List<byte[]> shots) {
        return solve(context, shots, NO_LISTENER, new CancelToken());
    }

    static Result solve(Context context, java.util.List<byte[]> shots,
                        StreamListener listener, CancelToken cancellation) {
        SharedPreferences settings = prefs(context);
        StreamListener progress = listener == null ? NO_LISTENER : listener;
        CancelToken cancel = cancellation == null ? new CancelToken() : cancellation;
        String key = settings.getString("ai_key", "");
        if (key.isEmpty()) {
            return new Result(null, "未填写 API Key", BigDecimal.ZERO);
        }
        String model = settings.getString("ai_model", DEFAULT_MODEL);
        String endpoint = settings.getString("ai_endpoint", DEFAULT_ENDPOINT);
        boolean webSearch = settings.getBoolean(WEB_SEARCH_SETTING, false);
        boolean thinking = settings.getBoolean(THINKING_SETTING, false);
        String thinkingEffort = normalizeThinkingEffort(
                settings.getString(THINKING_EFFORT_SETTING, THINKING_HIGH));
        if (webSearch && !supportsWebSearch(model, endpoint)) {
            return new Result(null, "联网搜索需要 DeepSeek 官方接口和 deepseek-flash 模型", BigDecimal.ZERO);
        }
        if (cancel.isCancelled()) {
            return new Result(null, "已取消", BigDecimal.ZERO, true);
        }
        String prompt = settings.getString("ai_prompt", DEFAULT_PROMPT);
        if (LEGACY_PROMPT.equals(prompt)) prompt = DEFAULT_PROMPT;

        BigDecimal cost = BigDecimal.ZERO;
        try {
            String body = requestBody(model, prompt, shots, webSearch, thinking, thinkingEffort);
            Instant requestTime = Instant.now();
            cost = null;
            int readTimeout = webSearch ? 180000 : thinking
                    ? (THINKING_MAX.equals(thinkingEffort) ? 300000 : 180000) : 90000;
            JSONObject usage = new JSONObject();
            StreamResult stream = postStream(endpoint, key, body, readTimeout, cancel, usage, progress);
            cost = DeepSeekCost.estimate(endpoint, model, usage, requestTime);
            if (cancel.isCancelled()) {
                return new Result(null, "已取消", cost, true);
            }
            String content = stream.content;
            if (webSearch && content.trim().length() > 0) {
                content = withSources(content, stream.annotations);
            }
            if (content.trim().isEmpty()) {
                boolean exhausted = "length".equals(stream.finishReason);
                String error = stream.refusal.isEmpty()
                        ? (thinking && exhausted ? "思考过程耗尽了 max_tokens，未生成正文" : "接口没有返回内容")
                        : stream.refusal;
                return new Result(null, error, cost);
            }
            return new Result(content, null, cost);
        } catch (SocketTimeoutException error) {
            if (cancel.isCancelled()) return new Result(null, "已取消", cost, true);
            return new Result(null, "请求超时", cost);
        } catch (Exception error) {
            if (cancel.isCancelled()) return new Result(null, "已取消", cost, true);
            String message = error.getMessage();
            return new Result(null, message == null ? error.getClass().getSimpleName() : message, cost);
        }
    }

    static String requestBody(String model, String prompt, java.util.List<byte[]> shots,
                              boolean webSearch, boolean thinking, String thinkingEffort)
            throws Exception {
        JSONArray content = new JSONArray();
        for (byte[] png : shots) {
            JSONObject image = new JSONObject();
            image.put("type", "image_url");
            image.put("image_url", new JSONObject().put("url",
                    "data:image/png;base64," + Base64.encodeToString(png, Base64.NO_WRAP)));
            content.put(image);
        }
        JSONObject text = new JSONObject();
        text.put("type", "text");
        text.put("text", prompt);
        content.put(text);
        JSONObject message = new JSONObject().put("role", "user").put("content", content);
        JSONArray messages = new JSONArray().put(message);
        String effort = normalizeThinkingEffort(thinkingEffort);
        JSONObject body = new JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("stream", true)
                .put("stream_options", new JSONObject().put("include_usage", true))
                .put("max_tokens", maxTokens(thinking, effort))
                .put("thinking", new JSONObject().put("type", thinking ? "enabled" : "disabled"));
        if (thinking) body.put("reasoning_effort", effort);
        if (webSearch) {
            body.put("tools", new JSONArray().put(new JSONObject().put("type", "deepseek_web_search")));
        }
        return body.toString();
    }

    private static final class StreamResult {
        final String content;
        final JSONArray annotations;
        final String finishReason;
        final String refusal;

        StreamResult(String content, JSONArray annotations, String finishReason, String refusal) {
            this.content = content;
            this.annotations = annotations;
            this.finishReason = finishReason;
            this.refusal = refusal;
        }
    }

    private static final class StreamState {
        final StringBuilder content = new StringBuilder();
        JSONArray annotations;
        String finishReason = "";
        String refusal = "";
        boolean done;
        boolean sawData;
    }

    /** 按时间、换行和中英文句末标点节流，避免每个 token 都触发一次 UI 重绘。 */
    private static final class StreamPump {
        private static final long INTERVAL_NANOS = 120_000_000L;
        private final StreamListener listener;
        private boolean firstContent = true;
        private boolean thinkingSent;
        private long lastContentAt;

        StreamPump(StreamListener listener) {
            this.listener = listener;
        }

        void thinking() {
            if (thinkingSent) return;
            thinkingSent = true;
            listener.onThinking();
        }

        void content(StringBuilder all, String piece) {
            long now = System.nanoTime();
            boolean flush = firstContent || hasBreak(piece) || now - lastContentAt >= INTERVAL_NANOS;
            if (!flush) return;
            firstContent = false;
            lastContentAt = now;
            listener.onContent(all.toString());
        }

        private static boolean hasBreak(String value) {
            for (int i = 0; i < value.length(); i++) {
                char character = value.charAt(i);
                if (character == '\n' || character == '。' || character == '！' || character == '？') {
                    return true;
                }
            }
            return false;
        }
    }

    private static StreamResult postStream(String endpoint, String key, String body, int readTimeout,
                                           CancelToken cancellation, JSONObject costInfo,
                                           StreamListener listener) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
        cancellation.bind(connection);
        if (connection instanceof HttpsURLConnection) {
            HttpsURLConnection https = (HttpsURLConnection) connection;
            https.setSSLSocketFactory(new TrackingSSLSocketFactory(https.getSSLSocketFactory(), cancellation));
        }
        try {
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(readTimeout);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", "text/event-stream");
            connection.setRequestProperty("Authorization", "Bearer " + key);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + "：" + brief(read(connection.getErrorStream())));
            }

            StreamState state = new StreamState();
            StreamPump pump = new StreamPump(listener);
            InputStream input = connection.getInputStream();
            cancellation.bindResponse(input);
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(input, StandardCharsets.UTF_8))) {
                boolean firstLine = true;
                String line;
                while ((line = reader.readLine()) != null) {
                    if (cancellation.isCancelled()) throw new IOException("已取消");
                    if (firstLine) {
                        firstLine = false;
                        if (line.startsWith("\uFEFF")) line = line.substring(1);
                    }
                    if (line.isEmpty() || line.startsWith(":")) continue;
                    if (!line.startsWith("data:")) continue;
                    String data = line.substring(5).trim();
                    if (data.isEmpty()) continue;
                    if ("[DONE]".equals(data)) {
                        state.done = true;
                        break;
                    }
                    JSONObject chunk;
                    try {
                        chunk = new JSONObject(data);
                    } catch (Exception error) {
                        throw new IOException("流式响应格式异常");
                    }
                    consumeChunk(chunk, state, costInfo, pump);
                }
            }
            if (cancellation.isCancelled()) throw new IOException("已取消");
            if (!state.sawData) throw new IOException("接口没有返回流式数据");
            if (!state.done && state.finishReason.isEmpty()) {
                throw new IOException("流式响应提前结束");
            }
            return new StreamResult(state.content.toString(), state.annotations,
                    state.finishReason, state.refusal);
        } finally {
            cancellation.detach(connection);
            connection.disconnect();
        }
    }

    private static void consumeChunk(JSONObject chunk, StreamState state, JSONObject costInfo,
                                     StreamPump pump) throws IOException {
        try {
            if (chunk.has("model") && chunk.opt("model") instanceof String) {
                costInfo.put("model", chunk.opt("model"));
            }
            if (chunk.has("created") && chunk.opt("created") instanceof Number) {
                costInfo.put("created", chunk.opt("created"));
            }
            JSONObject usage = chunk.optJSONObject("usage");
            if (usage != null) costInfo.put("usage", usage);
        } catch (Exception ignored) {
            // 费用估算会按用量缺失显示“未知”，流式正文不受影响。
        }

        Object error = chunk.opt("error");
        if (error != null && error != JSONObject.NULL) {
            String message = error instanceof JSONObject
                    ? ((JSONObject) error).optString("message", error.toString()) : String.valueOf(error);
            throw new IOException(message.isEmpty() ? "接口返回错误" : message);
        }

        JSONArray choices = chunk.optJSONArray("choices");
        if (choices == null || choices.length() == 0) return;
        state.sawData = true;
        JSONObject choice = choices.optJSONObject(0);
        if (choice == null) return;

        JSONObject delta = choice.optJSONObject("delta");
        JSONObject message = choice.optJSONObject("message");
        JSONObject payload = delta != null ? delta : message;
        if (payload != null) {
            String reasoning = payload.optString("reasoning_content", "");
            if (!reasoning.isEmpty()) pump.thinking();

            String piece = contentText(payload.opt("content"));
            if (!piece.isEmpty()) {
                state.content.append(piece);
                pump.content(state.content, piece);
            }

            JSONArray annotations = payload.optJSONArray("annotations");
            if (annotations != null) {
                if (state.annotations == null) state.annotations = new JSONArray();
                for (int i = 0; i < annotations.length(); i++) {
                    try {
                        state.annotations.put(annotations.get(i));
                    } catch (Exception ignored) {
                        // 单条引用格式异常时继续保留其余正文。
                    }
                }
            }
            String refusal = payload.optString("refusal", "");
            if (!refusal.isEmpty()) state.refusal = refusal;
        }

        String finish = choice.optString("finish_reason", "");
        if (!finish.isEmpty()) state.finishReason = finish;
    }

    static String contentText(Object content) {
        if (content instanceof String) return (String) content;
        if (content instanceof JSONArray) {
            StringBuilder builder = new StringBuilder();
            JSONArray parts = (JSONArray) content;
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.optJSONObject(i);
                if (part != null) builder.append(part.optString("text"));
            }
            return builder.toString();
        }
        return "";
    }

    private static String finishReason(JSONObject json) {
        JSONArray choices = json.optJSONArray("choices");
        if (choices == null || choices.length() == 0) return "";
        JSONObject first = choices.optJSONObject(0);
        return first == null ? "" : first.optString("finish_reason");
    }

    static String parseAnswer(JSONObject json, boolean webSearch) throws Exception {
        JSONArray choices = json.optJSONArray("choices");
        if (choices == null || choices.length() == 0) {
            String error = json.optString("error");
            throw new IOException(error.isEmpty() ? "返回格式异常" : error);
        }
        JSONObject message = choices.getJSONObject(0).optJSONObject("message");
        if (message == null) return null;
        Object content = message.opt("content");
        String answer;
        if (content instanceof String) {
            answer = (String) content;
        } else if (content instanceof JSONArray) {
            StringBuilder builder = new StringBuilder();
            JSONArray parts = (JSONArray) content;
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.optJSONObject(i);
                if (part != null) builder.append(part.optString("text"));
            }
            answer = builder.toString();
        } else {
            return null;
        }
        if (!webSearch || answer.trim().isEmpty()) return answer;
        return withSources(answer, message.optJSONArray("annotations"));
    }

    private static String withSources(String answer, JSONArray annotations) {
        if (annotations == null) return answer;
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        StringBuilder result = new StringBuilder(answer);
        for (int i = 0; i < annotations.length(); i++) {
            JSONObject annotation = annotations.optJSONObject(i);
            if (annotation == null || !"url_citation".equals(annotation.optString("type"))) continue;
            JSONObject source = annotation.optJSONObject("url_citation");
            if (source == null) continue;
            String url = source.optString("url").trim();
            if ((!url.startsWith("https://") && !url.startsWith("http://")) || !urls.add(url)) continue;
            if (urls.size() == 1) result.append("\n\n参考来源");
            result.append("\n[").append(urls.size()).append("] ");
            String title = source.optString("title").trim();
            if (!title.isEmpty() && !title.equals(url)) result.append(title).append("\n");
            result.append(url);
        }
        return result.toString();
    }

    private static String read(InputStream stream) throws IOException {
        if (stream == null) return "";
        try (InputStream input = stream) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = input.read(chunk)) > 0) buffer.write(chunk, 0, n);
            return buffer.toString("UTF-8");
        }
    }

    private static String brief(String text) {
        if (text == null) return "";
        String single = text.replace('\n', ' ').trim();
        return single.length() > 160 ? single.substring(0, 160) + "…" : single;
    }
}



