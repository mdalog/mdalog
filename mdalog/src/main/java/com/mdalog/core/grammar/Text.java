package com.mdalog.core.grammar;

/** String helpers. Whitespace means space and tab only. */
final class Text {

    /** SOH, the sentinel escaped pipes are swapped for (cannot occur in markdown sources). */
    static final char SENTINEL = '\u0001';

    private Text() {
    }

    static boolean isBlank(char c) {
        return c == ' ' || c == '\t';
    }

    static String trim(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isBlank(s.charAt(start))) {
            start++;
        }
        while (end > start && isBlank(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    /** GFM escaped pipe {@code \|} to the sentinel byte, before any cell split. */
    static String protectPipes(String s) {
        return s.replace("\\|", String.valueOf(SENTINEL));
    }

    static String restorePipes(String s) {
        return s.replace(SENTINEL, '|');
    }

    /** ASCII-only lowercasing; every other character passes through unchanged. */
    static String asciiLower(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            b.append(c >= 'A' && c <= 'Z' ? (char) (c + 32) : c);
        }
        return b.toString();
    }

    static boolean isAsciiAlnum(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }
}
