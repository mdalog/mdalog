package com.mdalog.core.grammar;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Display slug: the first clause of the content, lowercased, non-alphanumeric runs collapsed to
 * one hyphen, capped at 10 words and 60 bytes on a word boundary. An entry with an authored
 * {@code name} uses that name verbatim.
 */
public final class Slug {

    private static final Pattern CLAUSE_END = Pattern.compile("[.,;:]( |$)");
    private static final Pattern NON_ALNUM_RUN = Pattern.compile("[^a-z0-9]+");
    static final int MAX_WORDS = 10;
    static final int MAX_BYTES = 60;

    private Slug() {
    }

    public static String derive(String content, String authoredName) {
        if (authoredName != null && !authoredName.isEmpty()) {
            return authoredName;
        }
        String s = content.replaceAll("[`*_]", "");
        Matcher clause = CLAUSE_END.matcher(s);
        if (clause.find()) {
            s = s.substring(0, clause.start());
        }
        s = Text.asciiLower(s);
        s = NON_ALNUM_RUN.matcher(s).replaceAll("-");
        s = s.replaceAll("^-+", "").replaceAll("-+$", "");
        // An empty string has 0 words; "abc" has one.
        String[] words = s.isEmpty() ? new String[0] : s.split("-", -1);
        int n = Math.min(words.length, MAX_WORDS);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (out.length() > 0) {
                out.append('-');
            }
            out.append(words[i]);
        }
        // The slug is ASCII by now, so char length == byte length.
        while (out.length() > MAX_BYTES && out.indexOf("-") >= 0) {
            out.setLength(out.lastIndexOf("-"));
        }
        if (out.length() > MAX_BYTES) {
            out.setLength(MAX_BYTES);
        }
        return out.toString();
    }
}
