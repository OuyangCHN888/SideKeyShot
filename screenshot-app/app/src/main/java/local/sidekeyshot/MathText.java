package local.sidekeyshot;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把模型爱用的 LaTeX 记号换成可以直接显示的 Unicode，
 * 否则面板里会出现 \frac{1}{2}、x^{2}、\sqrt{3} 这种"编码错乱"的样子。
 */
final class MathText {
    private static final String[][] SYMBOLS = {
            // 必须排在最前：否则 "\left" 会被 "\le" 截成 "≤ft"
            {"\\left", ""}, {"\\right", ""},
            {"\\lim", "lim"}, {"\\log", "log"}, {"\\ln", "ln"}, {"\\sin", "sin"},
            {"\\cos", "cos"}, {"\\tan", "tan"}, {"\\max", "max"}, {"\\min", "min"},
            {"\\exp", "exp"}, {"\\det", "det"},
            {"\\times", "×"}, {"\\div", "÷"}, {"\\cdot", "·"}, {"\\pm", "±"}, {"\\mp", "∓"},
            {"\\leq", "≤"}, {"\\le", "≤"}, {"\\geq", "≥"}, {"\\ge", "≥"}, {"\\neq", "≠"},
            {"\\ne", "≠"}, {"\\approx", "≈"}, {"\\equiv", "≡"}, {"\\infty", "∞"},
            {"\\pi", "π"}, {"\\alpha", "α"}, {"\\beta", "β"}, {"\\gamma", "γ"},
            {"\\theta", "θ"}, {"\\lambda", "λ"}, {"\\mu", "μ"}, {"\\sigma", "σ"},
            {"\\varphi", "φ"}, {"\\phi", "φ"}, {"\\omega", "ω"}, {"\\Delta", "Δ"},
            {"\\angle", "∠"}, {"\\triangle", "△"}, {"\\perp", "⊥"}, {"\\parallel", "∥"},
            {"\\circ", "°"}, {"\\degree", "°"}, {"\\rightarrow", "→"}, {"\\to", "→"},
            {"\\Rightarrow", "⇒"}, {"\\because", "∵"}, {"\\therefore", "∴"},
            {"\\sum", "∑"}, {"\\int", "∫"}, {"\\prod", "∏"}, {"\\in", "∈"},
            {"\\cup", "∪"}, {"\\cap", "∩"}, {"\\subset", "⊂"}, {"\\emptyset", "∅"},
            {"\\%", "%"}, {"\\&", "&"}, {"\\_", "_"}, {"\\#", "#"},
            {"\\quad", "  "}, {"\\,", " "}, {"\\;", " "}, {"\\!", ""}, {"\\\\", "\n"},
    };

    private static final char[] SUP = {'⁰', '¹', '²', '³', '⁴', '⁵', '⁶', '⁷', '⁸', '⁹'};
    private static final char[] SUB = {'₀', '₁', '₂', '₃', '₄', '₅', '₆', '₇', '₈', '₉'};

    private static final Pattern FRAC = Pattern.compile(
            "\\\\[dt]?frac\\{([^{}]*(?:\\{[^{}]*\\}[^{}]*)*)\\}\\{([^{}]*(?:\\{[^{}]*\\}[^{}]*)*)\\}");
    private static final Pattern SQRT = Pattern.compile(
            "\\\\sqrt\\{([^{}]*(?:\\{[^{}]*\\}[^{}]*)*)\\}");
    private static final Pattern WRAPPER =
            Pattern.compile("\\\\(?:text|mathrm|mathbf|mathit|operatorname|mbox)\\s*\\{([^{}]*)\\}");
    private static final Pattern SUP_PATTERN = Pattern.compile("\\^(?:\\{([^{}]*)\\}|([0-9n+\\-]))");
    private static final Pattern SUB_PATTERN = Pattern.compile("_(?:\\{([^{}]*)\\}|([0-9]))");
    private static final Pattern COMMAND = Pattern.compile("\\\\[a-zA-Z]+");
    private static final Pattern WEB_URL = Pattern.compile("https?://[^\\s<>]+");

    private MathText() { }

    static String format(String input) {
        if (input == null || input.isEmpty()) return "";
        Matcher urls = WEB_URL.matcher(input);
        if (!urls.find()) return formatNonUrl(input).trim();
        StringBuilder result = new StringBuilder(input.length());
        int start = 0;
        do {
            result.append(formatNonUrl(input.substring(start, urls.start())));
            result.append(urls.group());
            start = urls.end();
        } while (urls.find());
        return result.append(formatNonUrl(input.substring(start))).toString().trim();
    }

    private static String formatNonUrl(String text) {
        // 跑两遍，处理 \frac{1}{2^N} 这类嵌套一层的情况
        text = replaceAll(FRAC, text, "($1)/($2)");
        text = replaceAll(FRAC, text, "($1)/($2)");
        text = replaceAll(SQRT, text, "√($1)");
        text = replaceAll(SQRT, text, "√($1)");
        text = replaceAll(WRAPPER, text, "$1");

        for (String[] pair : SYMBOLS) {
            text = text.replace(pair[0], pair[1]);
        }

        text = replacePattern(SUP_PATTERN, text, true);
        text = replacePattern(SUB_PATTERN, text, false);

        text = COMMAND.matcher(text).replaceAll("");
        text = text.replace("\\", "")
                .replace("$", "")
                .replace("{", "")
                .replace("}", "")
                .replace("**", "")
                .replace("`", "");

        // 收一下多余空格，但保留换行
        text = text.replaceAll("[ \\t]{2,}", " ");
        text = text.replaceAll("(?m)^ +", "");
        // 去掉 Markdown 的分隔线
        text = text.replaceAll("(?m)^[ \\t]*-{3,}[ \\t]*$", "");
        text = text.replaceAll("\n{3,}", "\n\n");
        return text;
    }

    private static String replaceAll(Pattern pattern, String text, String replacement) {
        return pattern.matcher(text).replaceAll(replacement);
    }

    /** 把 ^2 / ^{10} 换成上标字符，_1 / _{2} 换成下标。 */
    private static String replacePattern(Pattern pattern, String text, boolean superscript) {
        Matcher matcher = pattern.matcher(text);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String body = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            StringBuilder converted = new StringBuilder();
            boolean ok = true;
            for (int i = 0; i < body.length(); i++) {
                char c = body.charAt(i);
                if (c >= '0' && c <= '9') {
                    converted.append((superscript ? SUP : SUB)[c - '0']);
                } else if (superscript && c == '-') {
                    converted.append('⁻');
                } else if (superscript && c == '+') {
                    converted.append('⁺');
                } else if (superscript && c == 'n') {
                    converted.append('ⁿ');
                } else if (superscript && c == '(' ) {
                    converted.append('⁽');
                } else if (superscript && c == ')') {
                    converted.append('⁾');
                } else {
                    ok = false;
                    break;
                }
            }
            matcher.appendReplacement(out, ok ? Matcher.quoteReplacement(converted.toString())
                    : Matcher.quoteReplacement(matcher.group()));
        }
        matcher.appendTail(out);
        return out.toString();
    }
}




