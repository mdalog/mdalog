package com.mdalog.core.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.Fixtures;
import com.mdalog.core.io.Json;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The indexes over the fixture envelope (entries-corpus/expected.json: 8 decisions, 2 principles, 2 questions). */
class EntryGraphTest {

    static EntryGraph fixture() {
        return IndexStore.load(Fixtures.dir("entries-corpus").resolve("expected.json"));
    }

    static List<Object> ids(List<Map<String, Object>> entries) {
        return entries.stream().map(b -> b.get("id")).toList();
    }

    @Test
    void indexesByIdTypeAndStatus() {
        EntryGraph g = fixture();
        assertEquals(12, g.entries().size());
        assertEquals("decision", g.byId("D-01").get(0).get("type"));
        assertTrue(g.byId("D-99").isEmpty());
        assertEquals(List.of("D-01", "D-02", "D-03", "D-04", "D-05", "D-06", "D-07", "D-08"), ids(g.byType("decision")));
        assertEquals(List.of("P-01", "P-02"), ids(g.byType("principle")));
        assertEquals(List.of(), ids(g.byType("nonexistent")));
        assertEquals(List.of("Q-01"), ids(g.byStatus("open")));
        assertEquals(List.of("Q-02"), ids(g.byStatus("resolved")));
        assertEquals(List.of("D-04"), ids(g.byStatus("reversed")));
        assertEquals(9, g.byStatus("settled").size());
    }

    @Test
    void aEntryWithNoStatusKeyNeverMatchesByStatusButStillMatchesById() {
        // A grammar whose domain has no lifecycle omits "status" entirely (never null).
        EntryGraph g = EntryGraph.of(Json.parseExact(
                "{\"entries\":[{\"id\":\"N-01\",\"type\":\"note\"},{\"id\":\"Q-01\",\"status\":\"open\"}]}"));
        assertEquals("N-01", g.byId("N-01").get(0).get("id"), "by-id still finds a status-less entry");
        assertEquals(List.of("Q-01"), ids(g.byStatus("open")), "only the entry that actually carries the status");
        assertEquals(List.of(), ids(g.byStatus("settled")), "a status-less entry never matches any status value");
    }

    @Test
    void inEdgesUntypedAndTyped() {
        EntryGraph g = fixture();
        assertEquals(List.of("D-02", "D-06", "P-01"), ids(g.referencing("D-01")), "document order");
        assertEquals(List.of(), ids(g.referencing("D-99")));
        assertEquals(List.of("D-05", "P-02"), ids(g.relatingTo("D-03", Optional.empty())));
        assertEquals(List.of("D-05"), ids(g.relatingTo("D-03", Optional.of("supports"))));
        assertEquals(List.of("P-02"), ids(g.relatingTo("D-03", Optional.of("derived-from"))));
        assertEquals(List.of(), ids(g.relatingTo("D-03", Optional.of("implements"))));
        assertEquals(List.of("D-03", "D-04"), ids(g.withIdIn(List.of("D-03", "D-04"))));
    }

    @Test
    void dirOfRendersSlugAndFlattenedSource() {
        EntryGraph g = fixture();
        EntryGraph.LinkTarget t = g.target("D-03").orElseThrow();
        assertEquals("a-table-cell-decision-referencing-p-01", t.slug());
        assertEquals("docs/log.md:10", t.source());
        assertTrue(g.target("PD-D-06").isEmpty(), "a cross-graph target is unresolved, not a crash");
    }

    @Test
    void jqsNullArithmeticInTheDirectory() {
        EntryGraph g = EntryGraph.of(Json.parseExact("{\"entries\":[{\"id\":\"A\"},{\"id\":\"B\",\"source\":{\"line\":3}},{\"id\":\"C\",\"slug\":\"c\",\"source\":{\"file\":\"f.md\",\"line\":\"7\"}}]}"));
        assertEquals(":null", g.target("A").orElseThrow().source());
        assertEquals(":3", g.target("B").orElseThrow().source());
        assertEquals("f.md:7", g.target("C").orElseThrow().source());
        assertEquals(null, g.target("A").orElseThrow().slug());
    }

    @Test
    void identityLookupAndDuplicates() {
        EntryGraph g = EntryGraph.of(Json.parseExact("{\"entries\":[{\"id\":\"D-01\",\"identity\":\"entry_aaaaaaaaaaaa\"},{\"id\":\"D-02\",\"identity\":\"entry_aaaaaaaaaaaa\"},{\"id\":\"D-01\",\"status\":\"dup\"}]}"));
        assertEquals(List.of("D-01", "D-02"), g.idsForIdentity("entry_aaaaaaaaaaaa"));
        assertEquals(List.of(), g.idsForIdentity("entry_ffffffffffff"));
        assertEquals(2, g.byId("D-01").size(), "every row with the id, as .entries[] | select does");
    }

    @Test
    void aDocumentWithoutEntriesIsJqsIterateError() {
        EntryGraph g = EntryGraph.of(Json.parseExact("{\"clusters\":[]}"), 852);
        assertFalse(g.hasEntries());
        assertEquals(List.of(), g.idsForIdentity("entry_aaaaaaaaaaaa"), ".entries[]? is quiet");
        assertFalse(g.contains("D-01"), "any(.entries[]?; ...) is quiet");
        EntryGraph.NoEntriesException e = assertThrows(EntryGraph.NoEntriesException.class, () -> g.byId("D-01"));
        assertEquals(5, e.exitCode());
        assertEquals("jq: error (at index/clusters.pdlc.json:852): Cannot iterate over null (null)",
                e.at("index/clusters.pdlc.json").stderr());
    }

    @Test
    void unionKeepsPartOrder() {
        EntryGraph a = EntryGraph.of(Json.parseExact("{\"entries\":[{\"id\":\"A-01\",\"references\":[\"B-01\"]}]}"));
        EntryGraph b = EntryGraph.of(Json.parseExact("{\"entries\":[{\"id\":\"B-01\"}]}"));
        EntryGraph none = EntryGraph.of(Json.parseExact("{\"clusters\":[]}"));
        EntryGraph u = EntryGraph.union(List.of(b, none, a));
        assertEquals(List.of("B-01", "A-01"), ids(u.entries()));
        assertEquals(List.of("A-01"), ids(u.referencing("B-01")));
    }

    @Test
    void jqLineCountsNewlinesBeforeTheClosingTokenPlusTheOneAfter() {
        assertEquals(0, IndexStore.jqLine("{\"clusters\":[]}"));
        assertEquals(1, IndexStore.jqLine("{\"clusters\":[]}\n"));
        assertEquals(1, IndexStore.jqLine("{\"clusters\":[]}\n\n\n"));
        assertEquals(3, IndexStore.jqLine("{\n  \"clusters\": []\n}\n"));
        assertEquals(2, IndexStore.jqLine("{\n  \"clusters\": []\n}"));
    }
}
