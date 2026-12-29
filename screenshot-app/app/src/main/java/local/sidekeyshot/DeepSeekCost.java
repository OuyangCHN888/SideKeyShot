package local.sidekeyshot;

import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Locale;

/** 按 DeepSeek 官方人民币价格，从单次 Chat Completions 用量估算费用。 */
final class DeepSeekCost {
    // 空闲时段价格，单位为分 / 百万 tokens，依次为缓存命中、未命中、输出。
    // https://api-docs.deepseek.com/zh-cn/quick_start/pricing/ （2026-12-07 查阅）
    private static final int[] FLASH = {2, 100, 400};
    private static final int[] PRO = {15, 450, 1350};
    private static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    private static final BigDecimal DISPLAY_MINIMUM = new BigDecimal("0.0001");

    // 国办发明电〔2025〕7 号、〔2026〕10 号所列放假日期（MMDD，含首尾）。
    private static final int[][] HOLIDAYS_2026 = {
        {101, 103}, {215, 223}, {404, 406}, {501, 505}, {619, 621}, {925, 927}, {1001, 1007}
    };
    private static final int[][] HOLIDAYS_2027 = {
        {101, 103}, {205, 213}, {403, 405}, {501, 505}, {609, 609}, {915, 915}, {1001, 1007}
    };

    private DeepSeekCost() { }

    static BigDecimal estimate(String endpoint, String requestedModel, JSONObject response, Instant requestTime) {
        URI uri;
        try {
            uri = URI.create(endpoint);
        } catch (IllegalArgumentException error) {
            return null;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !"api.deepseek.com".equalsIgnoreCase(uri.getHost())) {
            return null;
        }
        int[] rates = ratesFor(response.optString("model", requestedModel));
        JSONObject usage = response.optJSONObject("usage");
        if (rates == null || usage == null) return null;

        long input = usage.optLong("prompt_tokens", -1);
        long hit = usage.optLong("prompt_cache_hit_tokens", -1);
        long miss = usage.optLong("prompt_cache_miss_tokens", -1);
        long output = usage.optLong("completion_tokens", -1);
        if (hit < 0) {
            JSONObject details = usage.optJSONObject("prompt_tokens_details");
            if (details != null) hit = details.optLong("cached_tokens", -1);
        }
        if (input >= 0) {
            if (hit < 0 && miss >= 0) hit = input - miss;
            if (miss < 0 && hit >= 0) miss = input - hit;
        }
        if (hit < 0 || miss < 0 || output < 0) return null;
        if (input >= 0 && (hit > input || miss != input - hit)) return null;

        long created = response.optLong("created", 0);
        BigDecimal centsPerMillion = weightedTokens(hit, rates[0]).add(weightedTokens(miss, rates[1]))
                .add(weightedTokens(output, rates[2]));
        if (isPeak(created, requestTime)) centsPerMillion = centsPerMillion.multiply(BigDecimal.valueOf(2));
        return centsPerMillion.movePointLeft(8);
    }

    private static BigDecimal weightedTokens(long tokens, int cents) {
        return BigDecimal.valueOf(tokens).multiply(BigDecimal.valueOf(cents));
    }

    private static int[] ratesFor(String model) {
        switch (model.toLowerCase(Locale.ROOT)) {
            case "deepseek-flash":
            case "deepseek-v4-flash":
            case "deepseek-v4-flash-vision-exp":
            case "deepseek-v4.1-flash":
            case "deepseek-v4.1-flash-1017":
                return FLASH;
            case "deepseek-v4-pro":
            case "deepseek-v4-pro-0813":
                return PRO;
            default:
                return null;
        }
    }

    private static boolean isPeak(long created, Instant requestTime) {
        ZonedDateTime local;
        try {
            local = (created > 0 ? Instant.ofEpochSecond(created) : requestTime).atZone(BEIJING);
        } catch (DateTimeException error) {
            local = requestTime.atZone(BEIJING);
        }
        int hour = local.getHour();
        if (local.getDayOfWeek().getValue() > 5 || !((hour >= 9 && hour < 12) || (hour >= 14 && hour < 18))) {
            return false;
        }
        int[][] holidays;
        if (local.getYear() == 2026) holidays = HOLIDAYS_2026;
        else if (local.getYear() == 2027) holidays = HOLIDAYS_2027;
        else return true;
        int monthDay = local.getMonthValue() * 100 + local.getDayOfMonth();
        for (int[] range : holidays) {
            if (monthDay >= range[0] && monthDay <= range[1]) return false;
        }
        return true;
    }

    static final class Round {
        private BigDecimal total = BigDecimal.ZERO;
        private boolean hasUnknown;

        void record(BigDecimal amount) {
            if (amount == null) hasUnknown = true;
            else total = total.add(amount);
        }

        String label() {
            if (hasUnknown && total.signum() == 0) return "本轮费用未知";
            String amount = total.signum() > 0 && total.compareTo(DISPLAY_MINIMUM) < 0
                    ? "本轮 < ¥0.0001"
                    : "本轮约 ¥" + total.setScale(4, RoundingMode.HALF_UP).toPlainString();
            return hasUnknown ? amount + " · 部分未计" : amount;
        }
    }
}
