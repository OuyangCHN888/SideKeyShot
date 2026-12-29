package local.sidekeyshot;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * 把截图直接发到 DeepSeek（OpenAI 兼容接口）拿解答。
 * 默认：model=deepseek-flash，prompt=帮我解答一下，图片用 base64 data URL 内联。
 */
final class AiSolver {
    static final class Result {
        final String answer;
        final String error;
        final BigDecimal cost;

        Result(String answer, String error, BigDecimal cost) {
            this.answer = answer;
            this.error = error;
            this.cost = cost;
        }
    }

    static final String DEFAULT_MODEL = "deepseek-flash";
    static final String DEFAULT_ENDPOINT = "https://api.deepseek.com/chat/completions";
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

    static Result solve(Context context, java.util.List<byte[]> shots) {
        SharedPreferences settings = prefs(context);
        String key = settings.getString("ai_key", "");
        if (key.isEmpty()) {
            return new Result(null, "未填写 API Key", BigDecimal.ZERO);
        }
        String model = settings.getString("ai_model", DEFAULT_MODEL);
        String endpoint = settings.getString("ai_endpoint", DEFAULT_ENDPOINT);
        String prompt = settings.getString("ai_prompt", DEFAULT_PROMPT);
        if (LEGACY_PROMPT.equals(prompt)) prompt = DEFAULT_PROMPT;

        BigDecimal cost = BigDecimal.ZERO;
        try {
            String body = requestBody(model, prompt, shots);
            Instant requestTime = Instant.now();
            cost = null;
            JSONObject response = new JSONObject(post(endpoint, key, body));
            cost = DeepSeekCost.estimate(endpoint, model, response, requestTime);
            String content = parseAnswer(response);
            if (content == null || content.isEmpty()) {
                return new Result(null, "接口没有返回内容", cost);
            }
            return new Result(content, null, cost);
        } catch (Exception error) {
            String message = error.getMessage();
            return new Result(null, message == null ? error.getClass().getSimpleName() : message, cost);
        }
    }

    private static String requestBody(String model, String prompt, java.util.List<byte[]> shots)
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
        return new JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("stream", false)
                .put("max_tokens", 1500)
                // 关掉思考：否则 reasoning 会吃光 token，content 返回空
                .put("thinking", new JSONObject().put("type", "disabled"))
                .toString();
    }

    private static String post(String endpoint, String key, String body) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(90000);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Authorization", "Bearer " + key);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = connection.getResponseCode();
            InputStream stream = code >= 200 && code < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            String text = read(stream);
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + "：" + brief(text));
            }
            return text;
        } finally {
            connection.disconnect();
        }
    }

    private static String parseAnswer(JSONObject json) throws Exception {
        JSONArray choices = json.optJSONArray("choices");
        if (choices == null || choices.length() == 0) {
            String error = json.optString("error");
            throw new IOException(error.isEmpty() ? "返回格式异常" : error);
        }
        JSONObject message = choices.getJSONObject(0).optJSONObject("message");
        if (message == null) return null;
        Object content = message.opt("content");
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
        return null;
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



