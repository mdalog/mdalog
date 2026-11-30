package com.mdalog.core.grammar.programme;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Blanks fenced code blocks: a line matching {@code /^\s*```/} toggles the fence and becomes
 * empty, as do lines inside a fence. Line numbers are preserved, so {@code source.line} can be
 * reported over this view.
 */
public final class FencedBlocks {

    private static final Pattern FENCE = Pattern.compile("^" + LenientText.S + "*```");

    private FencedBlocks() {
    }

    public static List<String> strip(List<String> lines) {
        List<String> out = new ArrayList<>(lines.size());
        boolean inFence = false;
        for (String line : lines) {
            if (FENCE.matcher(line).find()) {
                inFence = !inFence;
                out.add("");
            } else {
                out.add(inFence ? "" : line);
            }
        }
        return out;
    }
}
