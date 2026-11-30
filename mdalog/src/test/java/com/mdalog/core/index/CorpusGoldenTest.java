package com.mdalog.core.index;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.Fixtures;
import com.mdalog.core.TreeDiff;
import com.mdalog.core.io.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Golden test: the {@code entries-corpus} fixture (no mdalog.config.json, so the
 * built-in sdlc fallback) in, its {@code expected.json} out.
 *
 * <p>The whole envelope is compared, {@code generated_at} aside: all 12 fixture entries (table,
 * bullet and paragraph rows), counts, forward references and near-miss definitions.
 */
class CorpusGoldenTest {

    private static final Path CORPUS = Fixtures.dir("entries-corpus");

    @Test
    void entriesMatchExpectedJson() throws Exception {
        IndexBuilder.Result result = IndexBuilder.build(CORPUS, Optional.empty(), Instant.parse("2026-01-01T00:00:00Z"));
        Map<String, Object> actual = IndexWriter.toTree(result.envelope());
        Map<String, Object> expected = Json.asObject(Json.parse(CORPUS.resolve("expected.json")), "expected.json");

        assertEquals(expected.get("source_files"), actual.get("source_files"));
        assertTrue(result.warnings().isEmpty(), "no missing sources expected: " + result.warnings());

        List<Object> expectedEntries = Json.asArray(expected.get("entries"), "entries");
        List<Object> actualEntries = Json.asArray(actual.get("entries"), "entries");
        assertEquals(12, expectedEntries.size(), "fixture carries 12 entries");
        assertEquals(ids(expectedEntries), ids(actualEntries), "accepted id set");
        for (int i = 0; i < expectedEntries.size(); i++) {
            String id = (String) Json.asObject(expectedEntries.get(i), "entry").get("id");
            String diff = TreeDiff.firstDiff(expectedEntries.get(i), actualEntries.get(i), "entries[" + id + "]");
            assertNull(diff, () -> "golden mismatch at " + diff + "\nexpected: " + Json.compact(expectedEntries)
                    + "\nactual:   " + Json.compact(actualEntries));
        }
        expected.remove("generated_at");
        actual.remove("generated_at");
        String envelopeDiff = TreeDiff.firstDiff(expected, actual, "");
        assertNull(envelopeDiff, () -> "envelope mismatch at " + envelopeDiff);
    }

    @Test
    void envelopeCarriesTheFrozenFieldSet() throws Exception {
        IndexBuilder.Result result = IndexBuilder.build(CORPUS, Optional.of("sdlc"), Instant.parse("2026-01-01T00:00:00Z"));
        Map<String, Object> tree = IndexWriter.toTree(result.envelope());
        assertEquals(List.of("generated_at", "source_files", "counts", "entries", "forward_references", "near_miss_definitions"),
                new ArrayList<>(tree.keySet()), "sdlc is unprefixed: no `graph` key");
        assertEquals("2026-01-01T00:00:00Z", tree.get("generated_at"));
        assertEquals(List.of(), tree.get("forward_references"));
        assertEquals(List.of(), tree.get("near_miss_definitions"));
        Map<String, Object> counts = Json.asObject(tree.get("counts"), "counts");
        assertEquals(List.of("decision", "finding", "observation", "principle", "question", "thesis", "total"),
                new ArrayList<>(counts.keySet()));
        int sum = 0;
        for (Map.Entry<String, Object> e : counts.entrySet()) {
            if (!e.getKey().equals("total")) {
                sum += (Integer) e.getValue();
            }
        }
        assertEquals(sum, counts.get("total"));
        assertEquals(counts.get("total"), Json.asArray(tree.get("entries"), "entries").size());
    }

    @Test
    void writerEmitsNoNulls(@TempDir Path tmp) throws Exception {
        IndexBuilder.Result result = IndexBuilder.build(CORPUS, Optional.empty(), Instant.now());
        Path out = tmp.resolve("entries.json");
        IndexWriter.write(result.envelope(), out);
        String text = Files.readString(out);
        assertTrue(text.endsWith("\n"));
        assertNoNulls(Json.parse(text), "");
    }

    /** Optional entry fields are omitted, never null; the only nullable fields are author's (schema). */
    private static void assertNoNulls(Object v, String path) {
        if (v instanceof Map<?, ?> m) {
            m.forEach((k, val) -> {
                assertTrue(val != null, "null at " + path + "." + k);
                assertNoNulls(val, path + "." + k);
            });
        } else if (v instanceof List<?> l) {
            for (int i = 0; i < l.size(); i++) {
                assertNoNulls(l.get(i), path + "[" + i + "]");
            }
        }
    }

    /**
     * The written file, compared byte for byte against a fixture produced by {@code jq .}.
     *
     * <p>Jackson's pretty printer differs from jq ({@code "key" : value}, {@code [ ]} for an empty
     * array). Index files are rewritten in place, so a format change would turn every index diff
     * into noise; the byte format is pinned here, the content in {@link #entriesMatchExpectedJson}.
     */
    @Test
    void theWrittenIndexIsJqsBytes(@TempDir Path tmp) throws Exception {
        IndexBuilder.Result result = IndexBuilder.build(CORPUS, Optional.empty(), Instant.parse("2026-01-01T00:00:00Z"));
        Path out = tmp.resolve("index/entries.json");
        IndexWriter.write(result.envelope(), out);
        String expected = Files.readString(CORPUS.resolve("expected-index.jq.json"));
        assertEquals(expected, Files.readString(out), "byte-identical to `jq .`");
        assertEquals(expected, IndexWriter.toJson(result.envelope()), "and the in-memory form agrees");
        assertTrue(expected.endsWith("}\n") && !expected.endsWith("}\n\n"), "exactly one trailing newline");
        assertTrue(expected.contains("\"forward_references\": [],"), "jq writes an empty array inline as []");
        assertTrue(expected.contains("\"file\": \"docs/log.md\","), "and no space before the colon");
    }

    @Test
    void idsStayAsciiUnderAnArabicDefaultLocale() {
        java.util.Locale before = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.of("ar", "EG"));
            IndexBuilder.Result result = IndexBuilder.build(CORPUS, Optional.empty(), Instant.EPOCH);
            for (var b : result.envelope().entries()) {
                assertTrue(b.id().matches("^[A-Z]-[0-9]{2,}$"), "non-ASCII id: " + b.id());
                for (var e : b.relationships()) {
                    assertTrue(e.target().matches("^[A-Z0-9-]+$"), "non-ASCII target: " + e.target());
                }
            }
            assertEquals(12, result.envelope().entries().size());
        } finally {
            java.util.Locale.setDefault(before);
        }
    }

    private static List<String> ids(List<Object> entries) {
        List<String> ids = new ArrayList<>();
        for (Object b : entries) {
            ids.add((String) Json.asObject(b, "entry").get("id"));
        }
        return ids;
    }
}
