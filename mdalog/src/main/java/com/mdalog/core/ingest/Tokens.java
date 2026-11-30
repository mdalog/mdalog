package com.mdalog.core.ingest;

import java.util.LinkedHashSet;
import java.util.Set;

/** Lowercase word tokens, shared by the candidate-generation scorers so they tokenize alike. */
final class Tokens {

    private Tokens() {
    }

    static Set<String> of(String text) {
        Set<String> out = new LinkedHashSet<>();
        for (String raw : text.toLowerCase(java.util.Locale.ROOT).split("[^a-z0-9]+")) {
            if (raw.length() > 2) {
                out.add(raw);
            }
        }
        return out;
    }

    /** A crude stem: the first few characters, so "decision"/"decisions"/"decisional" share one key. */
    static String stem(String token) {
        return token.substring(0, Math.min(5, token.length()));
    }
}
