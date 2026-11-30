package com.mdalog.core.query;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The summary shape of a list result: {@code id, type, status, slug, name, source, superseded_by,
 * resolved_by} in that order, nulls dropped, {@code source} flattened to {@code <file>:<line>} when
 * it is an object, then {@code links} when present. A whitelist, so new schema fields do not
 * appear in list results.
 */
public final class Summary {

    private static final List<String> KEYS = List.of("id", "type", "status", "slug", "name");

    private Summary() {
    }

    public static Map<String, Object> project(Map<String, Object> entry, boolean withLinks) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : KEYS) {
            put(out, k, entry.get(k));
        }
        Object source = entry.get("source");
        if (source instanceof Map<?, ?> m) {
            source = EntryGraph.tostring(m.get("file")) + ":" + EntryGraph.tostring(m.get("line"));
        }
        put(out, "source", source);
        put(out, "superseded_by", entry.get("superseded_by"));
        put(out, "resolved_by", entry.get("resolved_by"));
        if (withLinks) {
            put(out, "links", entry.get("links"));
        }
        return out;
    }

    private static void put(Map<String, Object> out, String key, Object value) {
        if (value != null) {
            out.put(key, value);
        }
    }
}
