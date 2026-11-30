package com.mdalog.core.grammar.programme;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.Fixtures;
import com.mdalog.core.TreeDiff;
import com.mdalog.core.index.IndexBuilder;
import com.mdalog.core.index.IndexWriter;
import com.mdalog.core.io.Json;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Golden test over the {@code entries-programme} fixture: one row per head form, one cited stub,
 * one cross-graph mention. {@code expected-ids.json} is the authored contract;
 * {@code expected.json} is the expected envelope for graph {@code research-fx}
 * ({@code generated_at} dropped), so whole records are compared, not only the id set.
 */
class ProgrammeFixtureTest {

    private static final Path SCOPE = Fixtures.dir("entries-programme");
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void idSetMatchesTheAuthoredContract() {
        IndexBuilder.Result r = IndexBuilder.build(SCOPE, Optional.of("research-fx"), NOW);
        List<String> ids = new ArrayList<>();
        r.envelope().entries().forEach(b -> ids.add(b.id()));
        assertEquals(Json.parse(SCOPE.resolve("expected-ids.json")), ids);
        assertTrue(r.warnings().isEmpty(), "no missing sources expected: " + r.warnings());
    }

    @Test
    void wholeEnvelopeMatchesTheGolden() {
        IndexBuilder.Result r = IndexBuilder.build(SCOPE, Optional.of("research-fx"), NOW);
        Map<String, Object> actual = IndexWriter.toTree(r.envelope());
        Map<String, Object> expected = Json.asObject(Json.parse(SCOPE.resolve("expected.json")), "expected.json");

        assertEquals("research-fx", actual.get("graph"), "prefixed graphs carry the top-level graph key");
        assertEquals(expected.get("source_files"), actual.get("source_files"));
        // Map equality is order-insensitive, so the key order of counts in the fixture does not matter.
        assertEquals(expected.get("counts"), actual.get("counts"));
        assertEquals(expected.get("forward_references"), actual.get("forward_references"));
        assertEquals(expected.get("near_miss_definitions"), actual.get("near_miss_definitions"));

        String diff = TreeDiff.firstDiff(expected.get("entries"), actual.get("entries"), "entries");
        assertNull(diff, () -> "golden mismatch at " + diff + "\nactual: " + Json.compact(actual.get("entries")));
    }

    @Test
    void provenancePerHeadForm() {
        IndexBuilder.Result r = IndexBuilder.build(SCOPE, Optional.of("research-fx"), NOW);
        Map<String, String> provenance = new java.util.LinkedHashMap<>();
        r.envelope().entries().forEach(b -> provenance.put(b.id(), b.provenance().orElseThrow().wire()));
        assertEquals("defined", provenance.get("FX-D-01"), "table form");
        assertEquals("defined", provenance.get("FX-D-02"), "heading form");
        assertEquals("defined", provenance.get("FX-D-03"), "bullet form");
        assertEquals("defined", provenance.get("FX-Q-01"), "paragraph form");
        assertEquals("cited", provenance.get("FX-Q-02"), "pass-2 fallback");
    }
}
