package com.mdalog.core.grammar.programme;

/**
 * ECMAScript whitespace: the set JS {@code \s} and {@code String.prototype.trim} agree on
 * (WhiteSpace and LineTerminator, ES2023 sections 12.2 and 12.3). Java's {@code \s} is ASCII-only
 * and {@code String.strip()} excludes U+00A0, U+2007 and U+202F, so a no-break space in a
 * hand-authored register would be missed by either.
 */
public final class LenientText {

    /** The class body (no brackets) for composing into larger classes such as {@code [\s*]}. */
    public static final String WS_CHARS =
            "\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF";

    /** JS {@code \s} as a Java character class. */
    public static final String S = "[" + WS_CHARS + "]";

    private LenientText() {
    }

    /** Code points are spelled as integers to keep raw control characters out of the source. */
    public static boolean isWs(char c) {
        return c == 0x09 || c == 0x0A || c == 0x0B || c == 0x0C || c == 0x0D || c == 0x20
                || c == 0xA0 || c == 0x1680 || (c >= 0x2000 && c <= 0x200A)
                || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F
                || c == 0x3000 || c == 0xFEFF;
    }

    /** {@code String.prototype.trim}. */
    public static String trim(String s) {
        return trimEnd(trimStart(s));
    }

    public static String trimStart(String s) {
        int i = 0;
        while (i < s.length() && isWs(s.charAt(i))) {
            i++;
        }
        return s.substring(i);
    }

    public static String trimEnd(String s) {
        int end = s.length();
        while (end > 0 && isWs(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(0, end);
    }
}
