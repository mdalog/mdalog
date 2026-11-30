package com.mdalog.core.query.named;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mdalog.core.query.IndexFiles;
import com.mdalog.core.query.IndexStore;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads an index file into an {@link IndexView}. Object keys keep document order, as
 * {@code jq -c} echoes them, and floats stay {@code BigDecimal} so they print as jq 1.7 prints an
 * untouched literal. Bytes come through {@link IndexFiles}, decoded as jq does (UTF-8, U+FFFD for
 * malformed input). Parsed trees are cached by file stat, like {@link IndexStore}.
 */
public final class IndexLoader {

    /** Floats as exact {@code BigDecimal}s: the default node factory would strip trailing zeros ({@code 1.0} to {@code 1}). */
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .setNodeFactory(JsonNodeFactory.withExactBigDecimals(true));

    /** A parsed file: its tree (JSON null for an empty file), jq's line counter, whether it held a value at all. */
    private record Parsed(JsonNode root, int line, boolean empty) {
    }

    private static final Map<IndexFiles.Stat, Parsed> CACHE = new ConcurrentHashMap<>();

    private IndexLoader() {
    }

    /** Drops every cached document (tests that rewrite a fixture between runs call this). */
    public static void reset() {
        CACHE.clear();
    }

    /**
     * @param file        the file to read
     * @param displayPath how the caller named it (jq prints this, not the resolved path)
     * @throws JqError when the file does not parse (jq's parse error, already located)
     */
    public static IndexView load(Path file, String displayPath) {
        IndexFiles.Stat key = IndexStore.stat(file);
        Parsed p = CACHE.get(key);
        if (p == null) {
            p = read(IndexStore.read(key.path()));
            CACHE.put(key, p);
        }
        return p.empty() ? IndexView.empty(displayPath) : new IndexView(p.root(), displayPath, p.line());
    }

    /** Jackson's tree over JSON text, floats as {@code BigDecimal} (the named queries' reading of an index). */
    public static JsonNode parse(String text) {
        return read(text).root();
    }

    private static Parsed read(String text) {
        if (text.isBlank()) {
            // An empty file: jq reads no value and runs the program zero times.
            return new Parsed(JqValues.F.nullNode(), 0, true);
        }
        try {
            JsonNode root = MAPPER.readTree(text);
            if (root == null || root.isMissingNode()) {
                return new Parsed(JqValues.F.nullNode(), 0, true);
            }
            return new Parsed(root, IndexStore.jqLine(text), false);
        } catch (JsonProcessingException e) {
            throw new JqError("jq: parse error: " + e.getOriginalMessage(), true);
        }
    }

    /**
     * The cross-graph union for {@code entries.retractions}: one {@code {entries: [...]}} document
     * holding every part's {@code .entries}, in order. A non-array {@code .entries} contributes
     * nothing; an empty file contributes no value at all.
     */
    public static IndexView merged(List<IndexView> parts) {
        ArrayNode entries = JqValues.F.arrayNode();
        for (IndexView part : parts) {
            JsonNode b = JqValues.field(part.root(), "entries");
            if (b.isArray()) {
                entries.addAll((ArrayNode) b);
            }
        }
        ObjectNode root = JqValues.F.objectNode();
        root.set("entries", entries);
        return new IndexView(root, "<merged>", 0);
    }
}
