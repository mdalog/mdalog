package com.mdalog.core.ingest;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Splits a document into candidate segments for {@code ingest}: a Markdown heading or a blank line
 * ends the current paragraph. Deterministic, no model call. A heading is only a boundary; its text
 * is not carried into the segment that follows.
 */
public final class Segmenter {

    private static final Pattern HEADING = Pattern.compile("^#{1,6}\\s+\\S.*$");

    private Segmenter() {
    }

    /** @param text the segment's own text, trimmed; @param startLine 1-based line where it begins */
    public record Segment(String text, int startLine) {
    }

    public static List<Segment> segment(String document) {
        List<Segment> segments = new ArrayList<>();
        String[] lines = document.split("\n", -1);
        StringBuilder current = new StringBuilder();
        int currentStart = -1;

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int lineNo = i + 1;
            if (HEADING.matcher(line).matches() || line.isBlank()) {
                flush(segments, current, currentStart);
                current.setLength(0);
                currentStart = -1;
                continue;
            }
            if (currentStart < 0) {
                currentStart = lineNo;
            } else {
                current.append('\n');
            }
            current.append(line);
        }
        flush(segments, current, currentStart);
        return segments;
    }

    private static void flush(List<Segment> segments, StringBuilder current, int startLine) {
        String text = current.toString().strip();
        if (!text.isEmpty() && startLine > 0) {
            segments.add(new Segment(text, startLine));
        }
    }
}
