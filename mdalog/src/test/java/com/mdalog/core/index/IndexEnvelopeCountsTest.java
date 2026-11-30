package com.mdalog.core.index;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.model.Entry;
import com.mdalog.core.model.SourceRef;
import com.mdalog.core.model.Status;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** An external grammar's undeclared type is counted, and {@code total} counts every entry. */
class IndexEnvelopeCountsTest {

    private static Entry entry(String id, String type) {
        return Entry.parsed(id, type, Optional.<Status>empty(), Optional.empty(), "", "c",
                new SourceRef("notes.txt", 1), List.of(), List.of());
    }

    @Test
    void undeclaredTypesGetTheirOwnKeyAndTotalCountsEveryEntry() {
        GraphDef graph = new GraphDef("notes", "NX-", Map.of("note", "N"), List.of("notes.txt"),
                "notes-log", "index/notes.json", Optional.of("some.Grammar"));
        Map<String, Integer> counts = IndexEnvelope.counts(graph,
                List.of(entry("NX-N-01", "note"), entry("NX-X-01", "remark"), entry("NX-X-02", "remark"), entry("NX-A-01", "aside")));
        assertEquals(List.of("note", "aside", "remark", "total"), List.copyOf(counts.keySet()));
        assertEquals(1, counts.get("note"));
        assertEquals(2, counts.get("remark"));
        assertEquals(1, counts.get("aside"));
        assertEquals(4, counts.get("total"));
    }

    @Test
    void declaredTypesOnlyIsUnchanged() {
        GraphDef graph = new GraphDef("sdlc", "", Map.of("decision", "D", "question", "Q"), List.of("docs/log.md"),
                "docs/log", "index/entries.json", Optional.empty());
        Map<String, Integer> counts = IndexEnvelope.counts(graph, List.of(entry("D-01", "decision")));
        assertEquals(Map.of("decision", 1, "question", 0, "total", 1), counts);
        assertEquals(List.of("decision", "question", "total"), List.copyOf(counts.keySet()));
    }
}
