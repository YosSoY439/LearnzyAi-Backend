package th.ac.mju.itsci.learnzy.service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts accidental LaTeX math ($...$, \times, \mu_s, \sum, _{...}, \frac{a}{b}, etc.)
 * from LLM output into clean, readable plain Unicode math before saving or returning to users.
 */
public final class MathTextSanitizer {

    private static final Map<Character, Character> SUBSCRIPT_MAP = Map.ofEntries(
            Map.entry('0', '₀'), Map.entry('1', '₁'), Map.entry('2', '₂'), Map.entry('3', '₃'), Map.entry('4', '₄'),
            Map.entry('5', '₅'), Map.entry('6', '₆'), Map.entry('7', '₇'), Map.entry('8', '₈'), Map.entry('9', '₉'),
            Map.entry('a', 'ₐ'), Map.entry('e', 'ₑ'), Map.entry('h', 'ₕ'), Map.entry('i', 'ᵢ'), Map.entry('j', 'ⱼ'),
            Map.entry('k', 'ₖ'), Map.entry('l', 'ₗ'), Map.entry('m', 'ₘ'), Map.entry('n', 'ₙ'), Map.entry('o', 'ₒ'),
            Map.entry('p', 'ₚ'), Map.entry('r', 'ᵣ'), Map.entry('s', 'ₛ'), Map.entry('t', 'ₜ'), Map.entry('u', 'ᵤ'),
            Map.entry('v', 'ᵥ'), Map.entry('x', 'ₓ'), Map.entry('+', '₊'), Map.entry('-', '₋')
    );

    private static final Map<Character, Character> SUPERSCRIPT_MAP = Map.ofEntries(
            Map.entry('0', '⁰'), Map.entry('1', '¹'), Map.entry('2', '²'), Map.entry('3', '³'), Map.entry('4', '⁴'),
            Map.entry('5', '⁵'), Map.entry('6', '⁶'), Map.entry('7', '⁷'), Map.entry('8', '⁸'), Map.entry('9', '⁹'),
            Map.entry('n', 'ⁿ'), Map.entry('i', 'ⁱ'), Map.entry('+', '⁺'), Map.entry('-', '⁻')
    );

    private static final Map<String, String> LATEX_SYMBOLS = new LinkedHashMap<>();
    static {
        LATEX_SYMBOLS.put("\\sum", "Σ");
        LATEX_SYMBOLS.put("\\Sigma", "Σ");
        LATEX_SYMBOLS.put("\\Delta", "Δ");
        LATEX_SYMBOLS.put("\\Lambda", "Λ");
        LATEX_SYMBOLS.put("\\Phi", "Φ");
        LATEX_SYMBOLS.put("\\Pi", "Π");
        LATEX_SYMBOLS.put("\\Gamma", "Γ");
        LATEX_SYMBOLS.put("\\Theta", "Θ");
        LATEX_SYMBOLS.put("\\delta", "δ");
        LATEX_SYMBOLS.put("\\mu", "μ");
        LATEX_SYMBOLS.put("\\theta", "θ");
        LATEX_SYMBOLS.put("\\alpha", "α");
        LATEX_SYMBOLS.put("\\beta", "β");
        LATEX_SYMBOLS.put("\\gamma", "γ");
        LATEX_SYMBOLS.put("\\lambda", "λ");
        LATEX_SYMBOLS.put("\\omega", "ω");
        LATEX_SYMBOLS.put("\\Omega", "Ω");
        LATEX_SYMBOLS.put("\\rho", "ρ");
        LATEX_SYMBOLS.put("\\sigma", "σ");
        LATEX_SYMBOLS.put("\\tau", "τ");
        LATEX_SYMBOLS.put("\\phi", "φ");
        LATEX_SYMBOLS.put("\\pi", "π");
        LATEX_SYMBOLS.put("\\infty", "∞");
        LATEX_SYMBOLS.put("\\int", "∫");
        LATEX_SYMBOLS.put("\\angle", "∠");
        LATEX_SYMBOLS.put("\\circ", "°");
        LATEX_SYMBOLS.put("\\times", "×");
        LATEX_SYMBOLS.put("\\cdot", "·");
        LATEX_SYMBOLS.put("\\div", "÷");
        LATEX_SYMBOLS.put("\\pm", "±");
        LATEX_SYMBOLS.put("\\mp", "∓");
        LATEX_SYMBOLS.put("\\leq", "≤");
        LATEX_SYMBOLS.put("\\le", "≤");
        LATEX_SYMBOLS.put("\\geq", "≥");
        LATEX_SYMBOLS.put("\\ge", "≥");
        LATEX_SYMBOLS.put("\\neq", "≠");
        LATEX_SYMBOLS.put("\\ne", "≠");
        LATEX_SYMBOLS.put("\\approx", "≈");
        LATEX_SYMBOLS.put("\\equiv", "≡");
        LATEX_SYMBOLS.put("\\propto", "∝");
        LATEX_SYMBOLS.put("\\Rightarrow", "⇒");
        LATEX_SYMBOLS.put("\\Leftrightarrow", "⇔");
        LATEX_SYMBOLS.put("\\rightarrow", "→");
        LATEX_SYMBOLS.put("\\leftarrow", "←");
        LATEX_SYMBOLS.put("\\to", "→");
    }

    private static final Pattern CODE_SPAN_PATTERN = Pattern.compile("(```[\\s\\S]*?```|`[^`\\n]+`)");
    private static final Pattern HTML_BR_PATTERN = Pattern.compile("(?i)<br\\s*/?>");
    private static final Pattern HTML_STRONG_PATTERN = Pattern.compile("(?is)<(?:strong|b)(?:\\s[^>]*)?>(.*?)</(?:strong|b)>");
    private static final Pattern HTML_EM_PATTERN = Pattern.compile("(?is)<(?:em|i)(?:\\s[^>]*)?>(.*?)</(?:em|i)>");
    private static final Pattern HTML_CODE_PATTERN = Pattern.compile("(?is)<code(?:\\s[^>]*)?>(.*?)</code>");
    private static final Pattern HTML_LI_OPEN_PATTERN = Pattern.compile("(?i)<li(?:\\s[^>]*)?>");
    private static final Pattern HTML_LI_CLOSE_PATTERN = Pattern.compile("(?i)</li>");
    private static final Pattern HTML_BLOCK_TAG_PATTERN = Pattern.compile(
            "(?i)</?(?:div|p|section|article|blockquote|aside|header|footer|ul|ol|h[1-6]|hr)(?:\\s[^>]*)?/?>");
    private static final Pattern HTML_INLINE_TAG_PATTERN = Pattern.compile(
            "(?i)</?(?:span|u|mark|small|font|sub|sup|center|a|strong|b|em|i)(?:\\s[^>]*)?>");
    private static final Pattern EXCESS_NEWLINES_PATTERN = Pattern.compile("\\n{3,}");
    private static final Pattern BLOCK_DOLLAR_PATTERN = Pattern.compile("\\$\\$([^$]+)\\$\\$");
    private static final Pattern INLINE_DOLLAR_PATTERN = Pattern.compile("\\$(?!\\s*\\d+(?:[.,]\\d+)?(?:[\\s,.;:!?)]|บาท|$))([^$\\n]+)\\$");
    private static final Pattern LATEX_DELIM_PATTERN = Pattern.compile("\\\\[()\\[\\]]");
    private static final Pattern LATEX_SIZING_PATTERN = Pattern.compile("\\\\(?:left|right|big|Big|quad|qquad)(?![A-Za-z])");
    private static final Pattern TEXT_CMD_PATTERN = Pattern.compile("\\\\(?:text|mathrm|mathbf|mathit|operatorname)\\s*\\{([^{}]*)\\}");
    private static final Pattern VEC_CMD_PATTERN = Pattern.compile("\\\\vec\\s*\\{?([A-Za-z])\\}?");
    private static final Pattern SQRT_NTH_PATTERN = Pattern.compile("\\\\sqrt\\s*\\[([^\\]]+)\\]\\s*\\{([^{}]+)\\}");
    private static final Pattern SQRT_BRACE_PATTERN = Pattern.compile("\\\\sqrt\\s*\\{([^{}]+)\\}");
    private static final Pattern SQRT_BARE_PATTERN = Pattern.compile("\\\\sqrt\\s*");
    private static final Pattern FRAC_PATTERN = Pattern.compile("\\\\(?:d|t)?frac\\s*\\{([^{}]+)\\}\\s*\\{([^{}]+)\\}");
    private static final Pattern FUNC_CMD_PATTERN = Pattern.compile("\\\\(sin|cos|tan|cot|sec|csc|log|ln)\\b");
    private static final Pattern DEGREE_SUP_PATTERN = Pattern.compile("\\^\\s*°");
    private static final Pattern SUB_BRACE_PATTERN = Pattern.compile("(?<![A-Za-z0-9_])([A-Za-zμΣΔθωλραβτφσε])\\s*_\\{([^{}]+)\\}");
    private static final Pattern SUB_SINGLE_PATTERN = Pattern.compile("(?<![A-Za-z0-9_])([A-Za-zμΣΔθωλραβτφσε])_([0-9a-zA-Z])(?![A-Za-z0-9_])");
    private static final Pattern SUP_BRACE_PATTERN = Pattern.compile("\\^\\{([^{}]+)\\}");
    private static final Pattern SUP_MULTI_PATTERN = Pattern.compile("\\^(-?[0-9]+|n)(?![A-Za-z0-9])");
    private static final Pattern SIGMA_F_PATTERN = Pattern.compile("(?:\\bSigma|Σ)\\s*F\\b");
    private static final Pattern STRAY_BACKSLASH_GREEK_PATTERN = Pattern.compile("\\\\([ΣΔ])");
    private static final Pattern SIGMA_VAR_PATTERN = Pattern.compile("\\bSigma\\s+(?=[A-Za-zτΔθ](?![A-Za-z]))");
    private static final Pattern DELTA_VAR_PATTERN = Pattern.compile("\\bDelta\\s*([tvxpsEVTP])\\b");
    private static final Pattern MU_S_PATTERN = Pattern.compile("\\bmu_?s\\b");
    private static final Pattern MU_K_PATTERN = Pattern.compile("\\bmu_?k\\b");

    private static final Map<Pattern, String> COMPILED_SYMBOLS = new LinkedHashMap<>();
    static {
        for (Map.Entry<String, String> entry : LATEX_SYMBOLS.entrySet()) {
            COMPILED_SYMBOLS.put(
                    Pattern.compile(Pattern.quote(entry.getKey()) + "(?![A-Za-z])"),
                    Matcher.quoteReplacement(entry.getValue()));
        }
    }

    private MathTextSanitizer() {
    }

    public static String sanitize(String input) {
        if (input == null || input.isBlank()) {
            return input == null ? "" : input;
        }
        // Preserve fenced and inline code blocks verbatim so JSON/code braces and snake_case stay intact.
        Matcher codeMatcher = CODE_SPAN_PATTERN.matcher(input);
        StringBuilder result = new StringBuilder();
        int lastEnd = 0;
        while (codeMatcher.find()) {
            if (codeMatcher.start() > lastEnd) {
                result.append(sanitizeProse(input.substring(lastEnd, codeMatcher.start())));
            }
            result.append(codeMatcher.group());
            lastEnd = codeMatcher.end();
        }
        if (lastEnd < input.length()) {
            result.append(sanitizeProse(input.substring(lastEnd)));
        }
        return result.toString();
    }

    private static String sanitizeProse(String segment) {
        String out = stripHtmlTags(segment);
        out = BLOCK_DOLLAR_PATTERN.matcher(out).replaceAll("$1");
        out = INLINE_DOLLAR_PATTERN.matcher(out).replaceAll("$1");
        out = LATEX_DELIM_PATTERN.matcher(out).replaceAll("");
        out = LATEX_SIZING_PATTERN.matcher(out).replaceAll("");
        out = TEXT_CMD_PATTERN.matcher(out).replaceAll("$1");
        out = VEC_CMD_PATTERN.matcher(out).replaceAll("$1\u20D7");

        // Run sqrt before frac (up to 3 passes) so nested forms like \frac{\sqrt{2}}{2} convert cleanly.
        for (int pass = 0; pass < 3; pass++) {
            String next = replaceNthRoots(out);
            next = SQRT_BRACE_PATTERN.matcher(next).replaceAll("√($1)");
            next = replaceFractions(next);
            if (next.equals(out)) break;
            out = next;
        }
        out = SQRT_BARE_PATTERN.matcher(out).replaceAll("√");
        out = FUNC_CMD_PATTERN.matcher(out).replaceAll("$1");

        for (Map.Entry<Pattern, String> entry : COMPILED_SYMBOLS.entrySet()) {
            out = entry.getKey().matcher(out).replaceAll(entry.getValue());
        }

        out = MU_S_PATTERN.matcher(out).replaceAll("μₛ");
        out = MU_K_PATTERN.matcher(out).replaceAll("μₖ");
        out = DEGREE_SUP_PATTERN.matcher(out).replaceAll("°");
        out = replaceGroup(out, SUB_BRACE_PATTERN, true, true);
        out = replaceGroup(out, SUB_SINGLE_PATTERN, true, true);
        out = replaceGroup(out, SUP_BRACE_PATTERN, false, false);
        out = replaceGroup(out, SUP_MULTI_PATTERN, false, false);

        out = STRAY_BACKSLASH_GREEK_PATTERN.matcher(out).replaceAll("$1");
        out = SIGMA_F_PATTERN.matcher(out).replaceAll("ΣF");
        out = SIGMA_VAR_PATTERN.matcher(out).replaceAll("Σ");
        out = DELTA_VAR_PATTERN.matcher(out).replaceAll("Δ$1");
        return out;
    }

    private static String stripHtmlTags(String text) {
        if (text == null || !text.contains("<")) {
            return text == null ? "" : text;
        }
        String out = HTML_BR_PATTERN.matcher(text).replaceAll("\n");
        out = HTML_STRONG_PATTERN.matcher(out).replaceAll("**$1**");
        out = HTML_EM_PATTERN.matcher(out).replaceAll("$1");
        out = HTML_CODE_PATTERN.matcher(out).replaceAll("`$1`");
        out = HTML_LI_OPEN_PATTERN.matcher(out).replaceAll("\n- ");
        out = HTML_LI_CLOSE_PATTERN.matcher(out).replaceAll("");
        out = HTML_BLOCK_TAG_PATTERN.matcher(out).replaceAll("\n");
        out = HTML_INLINE_TAG_PATTERN.matcher(out).replaceAll("");
        return EXCESS_NEWLINES_PATTERN.matcher(out).replaceAll("\n\n");
    }

    private static String replaceNthRoots(String text) {
        Matcher m = SQRT_NTH_PATTERN.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String degree = toSuperscript(m.group(1).trim());
            String inner = m.group(2).trim();
            m.appendReplacement(sb, Matcher.quoteReplacement(degree + "√(" + inner + ")"));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String replaceFractions(String text) {
        Matcher m = FRAC_PATTERN.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String num = m.group(1).trim();
            String den = m.group(2).trim();
            String fmtNum = needsParens(num, false) ? "(" + num + ")" : num;
            String fmtDen = needsParens(den, true) ? "(" + den + ")" : den;
            m.appendReplacement(sb, Matcher.quoteReplacement(fmtNum + "/" + fmtDen));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static boolean isSingleBalancedOuterParens(String expr) {
        if (expr.length() < 2 || expr.charAt(0) != '(' || expr.charAt(expr.length() - 1) != ')') {
            return false;
        }
        int depth = 0;
        for (int i = 0; i < expr.length(); i++) {
            char ch = expr.charAt(i);
            if (ch == '(') {
                depth++;
            } else if (ch == ')') {
                depth--;
                if (depth == 0 && i < expr.length() - 1) {
                    return false;
                }
                if (depth < 0) {
                    return false;
                }
            }
        }
        return depth == 0;
    }

    private static boolean needsParens(String expr, boolean isDenominator) {
        if (expr.length() <= 1) return false;
        if (isSingleBalancedOuterParens(expr)) return false;
        if (expr.contains("+") || expr.contains("-") || expr.contains("−")
                || expr.contains("*") || expr.contains("×") || expr.contains("·")
                || expr.contains("/") || expr.contains("÷") || expr.contains(" ")) {
            return true;
        }
        return isDenominator && (expr.contains(")(") || expr.matches("^\\d+[A-Za-zπμθωλρ].*$"));
    }

    private static String replaceGroup(String text, Pattern pattern, boolean hasBaseGroup, boolean isSubscript) {
        Matcher matcher = pattern.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String base = hasBaseGroup ? matcher.group(1) : "";
            String raw = hasBaseGroup ? matcher.group(2) : matcher.group(1);
            String converted = isSubscript ? toSubscript(raw) : toSuperscript(raw);
            matcher.appendReplacement(sb, Matcher.quoteReplacement(base + converted));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String toSubscript(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (SUBSCRIPT_MAP.containsKey(ch)) {
                sb.append(SUBSCRIPT_MAP.get(ch));
            } else if (ch == ',' || ch == ' ') {
                sb.append(ch);
            } else {
                return "_" + trimmed;
            }
        }
        return sb.toString();
    }

    private static String toSuperscript(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (SUPERSCRIPT_MAP.containsKey(ch)) {
                sb.append(SUPERSCRIPT_MAP.get(ch));
            } else {
                return "^" + trimmed;
            }
        }
        return sb.toString();
    }
}
