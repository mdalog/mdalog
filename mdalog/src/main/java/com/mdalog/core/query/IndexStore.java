package com.mdalog.core.query;

import com.mdalog.core.io.Json;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Caches one parsed index per file per process, loaded lazily. Keyed by the file's
 * {@link IndexFiles.Stat} (path, mtime, size), so a rebuilt index is re-read; a union graph is
 * keyed by its parts' stats in order. Every read goes through {@link IndexFiles#current()}.
 */
public final class IndexStore {

    private static final Map<IndexFiles.Stat, EntryGraph> GRAPHS = new ConcurrentHashMap<>();
    private static final Map<List<IndexFiles.Stat>, EntryGraph> UNIONS = new ConcurrentHashMap<>();

    private IndexStore() {
    }

    /** Drops every cached document (tests that rewrite a fixture between runs call this). */
    public static void reset() {
        GRAPHS.clear();
        UNIONS.clear();
    }

    /**
     * The graph over the index at {@code file}. The caller has checked the file exists; a file that
     * is not JSON is jq's parse failure (exit 5, {@code jq: parse error ...}); an empty one is
     * {@link EntryGraph#empty()}.
     */
    public static EntryGraph load(Path file) {
        IndexFiles.Stat key = stat(file);
        EntryGraph g = GRAPHS.get(key);
        if (g == null) {
            String text = read(key.path());
            g = text.isBlank() ? EntryGraph.empty() : EntryGraph.of(parseText(key.path(), text), jqLine(text));
            GRAPHS.put(key, g);
        }
        return g;
    }

    public static EntryGraph union(List<Path> files) {
        List<IndexFiles.Stat> key = files.stream().map(IndexStore::stat).toList();
        EntryGraph g = UNIONS.get(key);
        if (g == null) {
            List<EntryGraph> parts = new ArrayList<>();
            for (IndexFiles.Stat p : key) {
                parts.add(load(p.path()));
            }
            g = EntryGraph.union(parts);
            UNIONS.put(key, g);
        }
        return g;
    }

    /** The parsed document (jq's reading: UTF-8 with U+FFFD for malformed bytes), uncached; a parse failure is jq's exit 5. */
    public static Object parse(Path file) {
        return parseText(file, read(file));
    }

    /** The file's stat, or jq's "Could not open" (exit 2) when it is not a readable regular file. */
    public static IndexFiles.Stat stat(Path file) {
        Path key = file.toAbsolutePath().normalize();
        return IndexFiles.current().stat(key)
                .orElseThrow(() -> new QueryException(2, "jq: error: Could not open " + key + ": No such file or directory"));
    }

    /** The file's text as jq reads it: UTF-8, malformed bytes as U+FFFD. */
    public static String read(Path file) {
        try {
            return decode(IndexFiles.current().read(file));
        } catch (IOException e) {
            throw new QueryException(2, "jq: error: Could not open " + file + ": " + e.getMessage());
        }
    }

    private static Object parseText(Path file, String text) {
        try {
            return Json.parseExact(text);
        } catch (IllegalArgumentException e) {
            throw new QueryException(5, "jq: parse error: " + e.getMessage().replaceFirst("^invalid JSON: ", "") + " (" + file + ")");
        }
    }

    /**
     * The line jq names in a runtime error over this document: the newlines before the closing
     * token, plus one when a newline follows it (jq consumes that delimiter before emitting the
     * value). For a pretty-printed index with a trailing newline this equals {@code wc -l}.
     */
    public static int jqLine(String text) {
        int end = text.length();
        while (end > 0 && Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        int lines = 0;
        for (int i = 0; i < end; i++) {
            if (text.charAt(i) == '\n') {
                lines++;
            }
        }
        return lines + (text.indexOf('\n', end) >= 0 ? 1 : 0);
    }

    static String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new IllegalStateException("REPLACE decoder cannot fail", e);
        }
    }
}
