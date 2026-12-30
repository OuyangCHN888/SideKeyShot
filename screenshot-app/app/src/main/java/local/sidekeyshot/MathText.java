package local.sidekeyshot;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把模型爱用的 LaTeX 记号换成可以直接显示的 Unicode，
 * 否则面板里会出现 \frac{1}{2}、x^{2}、\sqrt{3} 这种"编码错乱"的样子。
 */
final class MathText {
    private static final String[][] SYMBOLS = {
            // 必须排在最前：否则 "\left" 会被 "\le" 截成 "≤ft"
            {"\\left.", ""}, {"\\right.", ""}, {"\\left", ""}, {"\\right", ""},
            {"\\displaystyle", ""}, {"\\textstyle", ""}, {"\\scriptstyle", ""},
            {"\\scriptscriptstyle", ""}, {"\\limits", ""}, {"\\nolimits", ""},
            {"\\Biggl", ""}, {"\\Biggr", ""}, {"\\biggl", ""}, {"\\biggr", ""},
            {"\\Bigl", ""}, {"\\Bigr", ""}, {"\\bigl", ""}, {"\\bigr", ""},
            {"\\Bigg", ""}, {"\\bigg", ""}, {"\\Big", ""}, {"\\big", ""},
            {"\\lim", "lim"}, {"\\log", "log"}, {"\\ln", "ln"}, {"\\sin", "sin"},
            {"\\cos", "cos"}, {"\\tan", "tan"}, {"\\max", "max"}, {"\\min", "min"},
            {"\\exp", "exp"}, {"\\det", "det"},
            {"\\times", "×"}, {"\\div", "÷"}, {"\\cdot", "·"}, {"\\pm", "±"}, {"\\mp", "∓"},
            {"\\leq", "≤"}, {"\\le", "≤"}, {"\\geq", "≥"}, {"\\ge", "≥"}, {"\\neq", "≠"},
            {"\\ne", "≠"}, {"\\approx", "≈"}, {"\\equiv", "≡"}, {"\\infty", "∞"},
            {"\\pi", "π"}, {"\\alpha", "α"}, {"\\beta", "β"}, {"\\gamma", "γ"},
            {"\\theta", "θ"}, {"\\lambda", "λ"}, {"\\mu", "μ"}, {"\\sigma", "σ"},
            {"\\varphi", "φ"}, {"\\phi", "φ"}, {"\\omega", "ω"}, {"\\Delta", "Δ"},
            {"\\implies", "⇒"}, {"\\impliedby", "⇐"}, {"\\iff", "⇔"},
            {"\\Longleftarrow", "⇐"}, {"\\Longleftrightarrow", "⇔"}, {"\\Longrightarrow", "⇒"},
            {"\\land", "∧"}, {"\\lor", "∨"}, {"\\wedge", "∧"}, {"\\vee", "∨"},
            {"\\setminus", "＼"}, {"\\smallsetminus", "＼"}, {"\\varnothing", "∅"},
            {"\\lbrace", "\uE000"}, {"\\rbrace", "\uE001"},
            {"\\mathbb", ""}, {"\\leqslant", "≤"}, {"\\geqslant", "≥"},
            {"\\lt", "<"}, {"\\gt", ">"},
            {"\\angle", "∠"}, {"\\triangle", "△"}, {"\\perp", "⊥"}, {"\\parallel", "∥"},
            {"\\circ", "°"}, {"\\degree", "°"}, {"\\rightarrow", "→"}, {"\\to", "→"},
            {"\\leftarrow", "←"}, {"\\leftrightarrow", "↔"}, {"\\Leftarrow", "⇐"},
            {"\\Leftrightarrow", "⇔"}, {"\\uparrow", "↑"}, {"\\downarrow", "↓"},
            {"\\Rightarrow", "⇒"}, {"\\because", "∵"}, {"\\therefore", "∴"},
            {"\\forall", "∀"}, {"\\exists", "∃"}, {"\\notin", "∉"},
            {"\\subseteq", "⊆"}, {"\\supseteq", "⊇"}, {"\\supset", "⊃"},
            {"\\cdots", "⋯"}, {"\\ldots", "…"}, {"\\dots", "…"}, {"\\prime", "′"},
            {"\\partial", "∂"}, {"\\nabla", "∇"}, {"\\oint", "∮"},
            {"\\sum", "∑"}, {"\\int", "∫"}, {"\\prod", "∏"}, {"\\in", "∈"},
            {"\\cup", "∪"}, {"\\cap", "∩"}, {"\\subset", "⊂"}, {"\\emptyset", "∅"},
            {"\\%", "%"}, {"\\&", "&"}, {"\\_", "_"}, {"\\#", "#"},
            {"\\{", "\uE000"}, {"\\}", "\uE001"},
            {"\\mid", "|"}, {"\\vert", "|"}, {"\\lvert", "|"}, {"\\rvert", "|"},
            {"\\quad", "  "}, {"\\,", " "}, {"\\;", " "}, {"\\!", ""}, {"\\\\", "\n"},
    };

    private static final String SUP_CHARS = "0123456789+-=()abcdefghijklmnoprstuvwxyz";
    private static final String SUP_TEXT = "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ᵃᵇᶜᵈᵉᶠᵍʰⁱʲᵏˡᵐⁿᵒᵖʳˢᵗᵘᵛʷˣʸᶻ";
    private static final String SUB_CHARS = "0123456789+-=()aehijklmnoprstuvx";
    private static final String SUB_TEXT = "₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₐₑₕᵢⱼₖₗₘₙₒₚᵣₛₜᵤᵥₓ";

    private static final String GROUP = "\\{([^{}]*(?:\\{[^{}]*\\}[^{}]*)*)\\}";
    private static final String TOKEN = "([0-9A-Za-z]|\\\\[A-Za-z]+)";
    private static final Pattern FRAC = Pattern.compile(
            "\\\\[dt]?frac\\s*(?:" + GROUP + "|" + TOKEN + ")\\s*(?:" + GROUP + "|" + TOKEN + ")");
    private static final Pattern SQRT = Pattern.compile(
            "\\\\sqrt\\s*(?:\\[([^\\]]*)\\])?\\s*" + GROUP);
    private static final Pattern BINOM = Pattern.compile(
            "\\\\[dt]?binom\\s*" + GROUP + "\\s*" + GROUP);
    private static final Pattern ACCENT = Pattern.compile(
            "\\\\(overline|bar|vec|widehat|hat|widetilde|tilde|dot)\\s*" + GROUP);
    private static final Pattern WRAPPER =
            Pattern.compile("\\\\(?:text|mathrm|mathbf|mathit|operatorname|mbox|boxed)\\s*\\{([^{}]*)\\}");
    private static final Pattern SUP_PATTERN = Pattern.compile("\\^(?:\\{([^{}]*)\\}|([0-9A-Za-z+\\-()=]))");
    private static final Pattern SUB_PATTERN = Pattern.compile("_(?:\\{([^{}]*)\\}|([0-9A-Za-z+\\-()=]))");
    private static final Pattern ATOM =
            Pattern.compile("[+-]?(?:[0-9]+(?:\\.[0-9]+)?|[A-Za-zπθ])|\\([^()]*\\)");
    private static final Pattern COMMAND = Pattern.compile("\\\\[a-zA-Z]+");
    private static final Pattern WEB_URL = Pattern.compile("https?://[^\\s<>]+");
    private static final Pattern SPEC_ENVIRONMENT = Pattern.compile(
            "\\\\begin\\{(array|tabular)\\}\\{[^{}]*\\}([\\s\\S]*?)\\\\end\\{\\1\\}");
    private static final Pattern ENVIRONMENT = Pattern.compile(
            "\\\\begin\\{([a-zA-Z*]+)\\}([\\s\\S]*?)\\\\end\\{\\1\\}");
    private static final Pattern BEGIN_END = Pattern.compile(
            "\\\\(?:begin|end)\\{[^{}]+\\}(?:\\{[^{}]*\\})?");
    private static final Pattern SYMBOL_COMMAND;
    private static final Map<String, String> SYMBOL_REPLACEMENTS = new HashMap<>();

    static {
        // 长命令优先，避免 \left 抢在 \leftarrow 前面；字母命令后面不能再跟字母，
        // 否则 \le 仍会把 \left 改成“≤ft”。
        String[][] sorted = SYMBOLS.clone();
        Arrays.sort(sorted, (left, right) ->
                Integer.compare(right[0].length(), left[0].length()));
        StringBuilder regex = new StringBuilder();
        for (String[] pair : sorted) {
            if (regex.length() > 0) regex.append('|');
            regex.append(Pattern.quote(pair[0]));
            if (Character.isLetter(pair[0].charAt(pair[0].length() - 1))) {
                regex.append("(?![A-Za-z])");
            }
            SYMBOL_REPLACEMENTS.put(pair[0], pair[1]);
        }
        SYMBOL_COMMAND = Pattern.compile(regex.toString());
    }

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
        // 矩阵/对齐/cases 环境先转成多行文本，避免 \begin 被删后留下 bmatrix 字样。
        text = replaceEnvironments(text);
        text = replaceEnvironments(text);
        text = BEGIN_END.matcher(text).replaceAll("");

        // 先展开文本包装，再处理分数/根式/组合数，重复两遍支持一层嵌套。
        text = replaceAll(WRAPPER, text, "$1");
        text = replaceFractions(text);
        text = replaceFractions(text);
        text = replaceRoots(text);
        text = replaceRoots(text);
        text = replaceBinomials(text);
        text = replaceAll(WRAPPER, text, "$1");

        // ^{\circ} 是度数符号，不是上标字母。
        text = text.replace("^{\\circ}", "°").replace("^\\circ", "°");

        text = replaceSymbols(text);
        text = replaceAccents(text);

        text = replaceScripts(SUP_PATTERN, SUP_CHARS, SUP_TEXT, text);
        text = replaceScripts(SUB_PATTERN, SUB_CHARS, SUB_TEXT, text);

        // 保留不认识的命令名，避免参数还在、运算符却被静默删掉。
        text = protectUnknownCommands(text);

        // 去掉 TeX 的行内/行间公式定界符，同时保留 \left\{ ... \right\} 这类集合花括号。
        text = text.replace("\\(", "").replace("\\)", "")
                .replace("\\[", "\n").replace("\\]", "\n");
        text = text.replace("\\", "")
                .replace("$", "")
                .replace("{", "")
                .replace("}", "")
                .replace("**", "")
                .replace("`", "")
                .replace('\uE000', '{')
                .replace('\uE001', '}')
                .replace('\uE002', '\\');

        // 收一下多余空格，但保留换行
        text = text.replaceAll("[ \\t]{2,}", " ");
        text = text.replaceAll("(?m)^ +", "");
        text = text.replaceAll("(?m)^#{1,6}[ \\t]+", "");
        // 去掉 Markdown 的分隔线
        text = text.replaceAll("(?m)^[ \\t]*-{3,}[ \\t]*$", "");
        text = text.replaceAll("\n{3,}", "\n\n");
        return text;
    }

    private static String replaceEnvironments(String text) {
        text = replaceEnvironment(SPEC_ENVIRONMENT, text);
        return replaceEnvironment(ENVIRONMENT, text);
    }

    private static String replaceEnvironment(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            matcher.appendReplacement(out,
                    Matcher.quoteReplacement(formatEnvironment(matcher.group(1), matcher.group(2))));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String formatEnvironment(String name, String body) {
        // 矩阵必须压成一行用分号分行，否则 2x2 矩阵会被拆成“每行一个数字”的
        // 竖条，悬浮窗分页后几乎无法阅读。
        boolean compact = name.equals("matrix") || name.equals("smallmatrix")
                || name.equals("bmatrix") || name.equals("pmatrix")
                || name.equals("vmatrix") || name.equals("Vmatrix")
                || name.equals("Bmatrix") || name.equals("array")
                || name.equals("tabular") || name.equals("cases");
        String columnSeparator = name.equals("cases") ? ", " : "  ";
        if (name.equals("cases")) {
            // 标准写法 "x, & x>0" 已经在 & 前自带逗号，先去掉，避免生成 "x,, x>0"。
            body = body.replaceAll(",\\s*&", " &");
        }
        String rows = environmentRows(body, columnSeparator);
        if (compact) rows = rows.replace("\n", "; ");
        switch (name) {
            case "bmatrix":
                return "[" + rows + "]";
            case "pmatrix":
                return "(" + rows + ")";
            case "vmatrix":
                return "|" + rows + "|";
            case "Vmatrix":
                return "∥" + rows + "∥";
            case "Bmatrix":
                return "\uE000" + rows + "\uE001";
            case "cases":
                return "\uE000" + rows + "\uE001";
            default:
                return rows;
        }
    }

    private static String environmentRows(String body, String columnSeparator) {
        String rows = body.replace("\\\\", "\n");
        rows = rows.replaceAll("\\s*(?<!\\\\)&\\s*", columnSeparator);
        rows = rows.replaceAll("\\\\hline\\b", "");
        rows = rows.replaceAll("\\\\hdashline\\b", "");
        rows = rows.replaceAll("\\\\cline\\{[^{}]*\\}", "");
        rows = rows.replaceAll("(?m)^[ \\t]+|[ \\t]+$", "");
        return rows.replaceAll("\\n{2,}", "\n").trim();
    }

    private static String replaceSymbols(String text) {
        Matcher matcher = SYMBOL_COMMAND.matcher(text);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            matcher.appendReplacement(out,
                    Matcher.quoteReplacement(SYMBOL_REPLACEMENTS.get(matcher.group())));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String replaceFractions(String text) {
        Matcher matcher = FRAC.matcher(text);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String numerator = atom(argument(matcher, 1, 2));
            String denominator = atom(argument(matcher, 3, 4));
            matcher.appendReplacement(out,
                    Matcher.quoteReplacement(numerator + "/" + denominator));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String argument(Matcher matcher, int group, int fallback) {
        String value = matcher.group(group);
        return (value != null ? value : matcher.group(fallback)).trim();
    }

    /** \sqrt[3]{8} -> ³√(8)，\sqrt{x} -> √(x)。 */
    private static String replaceRoots(String text) {
        Matcher matcher = SQRT.matcher(text);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String index = matcher.group(1) == null ? "" : matcher.group(1).trim();
            String radicand = matcher.group(2).trim();
            String replacement = index.isEmpty() ? "√(" + radicand + ")" : rootIndex(index) + "√(" + radicand + ")";
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String rootIndex(String index) {
        String superscript = mapScript(index, SUP_CHARS, SUP_TEXT);
        return superscript != null ? superscript : "^(" + index + ")";
    }

    /** 单行文本里用 C(n, k) 表示组合数，保留两个参数。 */
    private static String replaceBinomials(String text) {
        Matcher matcher = BINOM.matcher(text);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String replacement = "C(" + matcher.group(1).trim() + ", " + matcher.group(2).trim() + ")";
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** 上划线、向量、帽符号等以文本方式保留，不依赖缺失的组合字形。 */
    private static String replaceAccents(String text) {
        Matcher matcher = ACCENT.matcher(text);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String command = matcher.group(1);
            String body = matcher.group(2);
            String replacement;
            switch (command) {
                case "overline":
                case "bar":
                    replacement = overline(body);
                    break;
                case "vec":
                    replacement = body + "→";
                    break;
                case "widehat":
                case "hat":
                    replacement = body + "\u02C6";
                    break;
                case "widetilde":
                case "tilde":
                    replacement = body + "\u02DC";
                    break;
                case "dot":
                    replacement = body + "\u02D9";
                    break;
                default:
                    replacement = body;
                    break;
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String overline(String body) {
        StringBuilder out = new StringBuilder(body.length() * 2);
        for (int i = 0; i < body.length(); i++) {
            char character = body.charAt(i);
            if (character == '\\') {
                // 不把组合上划线插进未知命令名字里。
                out.append(character);
                int next = i + 1;
                while (next < body.length() && Character.isLetter(body.charAt(next))) {
                    out.append(body.charAt(next));
                    next++;
                }
                i = next - 1;
                continue;
            }
            out.append(character);
            if (Character.isLetterOrDigit(character)) out.append('\u0304');
        }
        return out.toString();
    }

    private static String protectUnknownCommands(String text) {
        Matcher matcher = COMMAND.matcher(text);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String name = matcher.group().substring(1);
            boolean braces = matcher.end() < text.length() && text.charAt(matcher.end()) == '{';
            String replacement = "\uE002" + name + (braces ? " " : "");
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String atom(String value) {
        return ATOM.matcher(value).matches() ? value : "(" + value + ")";
    }

    private static String replaceAll(Pattern pattern, String text, String replacement) {
        return pattern.matcher(text).replaceAll(replacement);
    }

    /**
     * 把 ^{...} / _... 换成 Unicode 上下标。Unicode 没有对应的字母或符号时，
     * 退成 ^(原内容) / _(原内容)，不再把括号和 ^ 丢掉。
     */
    private static String replaceScripts(Pattern pattern, String source, String target, String text) {
        Matcher matcher = pattern.matcher(text);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String body = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            String converted = mapScript(body, source, target);
            String replacement = converted != null
                    ? converted : (pattern == SUP_PATTERN ? "^(" : "_(") + body + ")";
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static String mapScript(String body, String source, String target) {
        StringBuilder converted = new StringBuilder(body.length());
        for (int i = 0; i < body.length(); i++) {
            int mapped = source.indexOf(body.charAt(i));
            if (mapped < 0) return null;
            converted.append(target.charAt(mapped));
        }
        return converted.toString();
    }
}




