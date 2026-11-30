package com.mdalog.core.grammar.programme;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Display slug for prefixed graphs: first clause, lowercased, non-alphanumeric runs collapsed to
 * one hyphen, capped at 10 words and 60 characters on a word boundary.
 *
 * <p>Separate from the sdlc {@code Slug}, which lowercases ASCII only; this one lowercases by
 * Unicode. Both agree on ASCII input.
 */
public final class LenientSlug {

    /** JS {@code /[.,;:](?= |$)/}, with {@code \z} because Java's {@code $} also matches before a final line terminator. */
    private static final Pattern CUT = Pattern.compile("[.,;:](?= |\\z)");
    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");

    private LenientSlug() {
    }

    public static String derive(String content) {
        String s = content.replaceAll("[`*_]", "");
        Matcher cut = CUT.matcher(s);
        if (cut.find()) {
            s = s.substring(0, cut.start());
        }
        s = NON_ALNUM.matcher(s.toLowerCase(Locale.ROOT)).replaceAll("-");
        s = s.replaceAll("^-+", "").replaceAll("-+\\z", "");
        List<String> words = new ArrayList<>();
        for (String w : s.split("-", -1)) {
            if (!w.isEmpty() && words.size() < 10) {
                words.add(w);
            }
        }
        String out = String.join("-", words);
        while (out.length() > 60 && out.contains("-")) {
            out = out.substring(0, out.lastIndexOf('-'));
        }
        return out.length() > 60 ? out.substring(0, 60) : out;
    }
}
