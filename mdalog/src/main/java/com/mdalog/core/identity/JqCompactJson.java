package com.mdalog.core.identity;

/**
 * jq's compact JSON encoding ({@code jq -c}) of the record the identity hash is taken over. Written
 * by hand because Jackson's escaping differs from jq's.
 *
 * <p>As jq 1.7 prints strings: {@code "} and {@code \} are backslash-escaped, {@code \b \f \n \r \t}
 * use their short forms, other code points below U+0020 and U+007F become backslash-{@code u00xx}
 * with lower-case hex, and everything else (including {@code /} and all non-ASCII) passes through
 * as raw UTF-8. Keys are in insertion order with no whitespace.
 */
public final class JqCompactJson {

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private JqCompactJson() {
    }

    /**
     * The identity record {@code {"w":<w>,"s":<s>,"c":<c>}}. All three are JSON strings, the
     * sequence included: {@code "s":"7"} is hashed, not {@code "s":7}.
     */
    public static String identityRecord(String w, String s, String c) {
        StringBuilder sb = new StringBuilder(c.length() + w.length() + 32);
        sb.append("{\"w\":");
        appendString(sb, w);
        sb.append(",\"s\":");
        appendString(sb, s);
        sb.append(",\"c\":");
        appendString(sb, c);
        sb.append('}');
        return sb.toString();
    }

    /** A JSON string literal with jq's escaping, quotes included. */
    public static String string(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2);
        appendString(sb, s);
        return sb.toString();
    }

    private static void appendString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20 || ch == 0x7f) {
                        sb.append("\\u00").append(HEX[(ch >> 4) & 0xf]).append(HEX[ch & 0xf]);
                    } else {
                        sb.append(ch);
                    }
                }
            }
        }
        sb.append('"');
    }
}
