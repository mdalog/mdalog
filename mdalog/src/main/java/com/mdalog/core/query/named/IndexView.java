package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import java.util.List;

/**
 * One loaded index document as a named query sees it: the parsed tree plus the path as the caller
 * wrote it and jq's line counter, which jq's {@code (at <path>:<line>)} errors need. The tree can
 * be any index shape; a missing field reads as null, as in jq.
 *
 * <p>A file with no JSON value is {@link #isEmpty() empty}: jq runs the program zero times. Its
 * {@link #root()} is JSON null so the {@code .entries[]?} address lookup finds nothing.
 *
 * @param root        the parsed value, or {@link NullNode} for an empty file
 * @param displayPath the file as given on the command line ({@code index/entries.json}, not absolute)
 * @param line        jq's line counter at the end of the document (newlines inside the value, plus
 *                    the one that follows it when there is one)
 * @param empty       true when the file held no value at all
 */
public record IndexView(JsonNode root, String displayPath, int line, boolean empty) {

    public IndexView(JsonNode root, String displayPath, int line) {
        this(root, displayPath, line, false);
    }

    /** No input: the program never runs. */
    public static IndexView empty(String displayPath) {
        return new IndexView(NullNode.getInstance(), displayPath, 0, true);
    }

    public boolean isEmpty() {
        return empty;
    }

    /** {@code .entries[]}: the rows, with jq's error when {@code .entries} is null or a scalar. */
    public List<JsonNode> entries() {
        return JqValues.iterate(JqValues.field(root, "entries"));
    }

    public JsonNode field(String name) {
        return JqValues.field(root, name);
    }
}
