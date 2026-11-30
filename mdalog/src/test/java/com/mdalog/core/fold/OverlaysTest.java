package com.mdalog.core.fold;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.Fixtures;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.index.IndexBuilder;
import com.mdalog.core.index.IndexWriter;
import com.mdalog.core.inputs.Annotations;
import com.mdalog.core.io.Json;
import com.mdalog.core.model.Author;
import com.mdalog.core.model.Entry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Author, identity, occurrences and forward references over an in-memory corpus. */
class OverlaysTest {

    private static Fixtures.MemoryCorpus corpus() {
        return new Fixtures.MemoryCorpus()
                .put("docs/log.md", "| D-01 | canonical decision | s |\n")
                .put("docs/log/wf-A1B2C3.md",
                        "| D-02 | shard decision | s |\n"
                        + "| entry_9f2c1ab40e75 | hash keyed row resolving Q-03 | s | @resolves(Q-03) |\n"
                        + "| Q-03 | shard question | s |\n")
                .put("docs/log/old-shard.md", "| D-04 | no events, no meta | s |\n")
                .put("docs/entry-identity/_legacy.jsonl",
                        "{\"hash\":\"entry_5b63a5a65cc7\",\"id\":\"D-01\",\"workflow_id\":\"\",\"seq\":1,\"backfilled\":true}\n")
                .put("docs/entry-identity/wf-A1B2C3.jsonl",
                        "{\"hash\":\"entry_c5b57272315d\",\"id\":\"D-02\",\"workflow_id\":\"wf-A1B2C3\",\"seq\":2}\n"
                        + "{\"hash\":\"entry_9f2c1ab40e75\",\"id\":\"\",\"workflow_id\":\"wf-A1B2C3\",\"seq\":3,\"type\":\"question\"}\n"
                        + "not json\n")
                .put(".workflow/wf-A1B2C3/meta.json", "{\"workstream_id\":\"WS-7\",\"agent_role\":\"driver\"}")
                .put(".workflow/wf-A1B2C3/workflow-events.jsonl",
                        "{\"type\":\"decision.recorded\",\"entry_ref\":\"D-02\",\"ts\":\"2026-07-06T21:08:58.000Z\"}\n"
                        + "\n"
                        + "{\"type\":\"decision.recorded\",\"entry_ref\":\"D-02\",\"ts\":\"2026-07-07T00:00:00.000Z\"}\n"
                        + "{\"type\":\"decision.recorded\",\"entry_ref\":\"D-77\",\"ts\":\"2026-07-08T00:00:00.000Z\"}\n"
                        + "{\"type\":\"decision.recorded\",\"entry_ref\":\"D-7\"}\n")
                .put("tests/fixtures/replay/other/workflow-events.jsonl",
                        "{\"entry_ref\":\"D-77\"}\n{\"entry_ref\":\"PD-D-06\"}\n");
    }

    @Test
    void authorIdentityAndForwardReferences() {
        IndexBuilder.Result r = IndexBuilder.build(GraphRegistry.sdlcFallback(), corpus(), Instant.EPOCH);
        Map<String, Entry> byId = new java.util.HashMap<>();
        r.envelope().entries().forEach(b -> byId.put(b.id(), b));

        assertEquals(Optional.empty(), byId.get("D-01").author());
        assertEquals(Optional.of("entry_5b63a5a65cc7"), byId.get("D-01").identity());

        Author a = byId.get("D-02").author().orElseThrow();
        assertEquals(new Author("wf-A1B2C3", Optional.of("WS-7"), Optional.of("driver"),
                Optional.of("2026-07-06T21:08:58.000Z")), a);
        assertEquals(Optional.of("entry_c5b57272315d"), byId.get("D-02").identity());

        // hash-keyed row: typed from the sidecar, author present, no identity (the alias is empty)
        Entry hashed = byId.get("entry_9f2c1ab40e75");
        assertEquals("question", hashed.type());
        assertEquals("wf-A1B2C3", hashed.author().orElseThrow().workflowId());
        assertEquals(Optional.empty(), hashed.author().orElseThrow().ts());
        assertEquals(Optional.empty(), hashed.identity());
        assertEquals(Optional.of("entry_9f2c1ab40e75"), byId.get("Q-03").resolvedBy());

        // ts missing on the only matching event: the author carries no ts
        assertEquals(new Author("old-shard", Optional.empty(), Optional.empty(), Optional.empty()),
                byId.get("D-04").author().orElseThrow());

        Map<String, Object> tree = IndexWriter.toTree(r.envelope());
        List<Object> fwd = Json.asArray(tree.get("forward_references"), "forward_references");
        assertEquals(2, fwd.size(), Json.compact(fwd));
        Map<String, Object> d7 = Json.asObject(fwd.get(0), "fr");
        assertEquals("D-7", d7.get("id"));
        assertEquals(List.of(Map.of("file", ".workflow/wf-A1B2C3/workflow-events.jsonl", "line", 5)), d7.get("sources"));
        Map<String, Object> d77 = Json.asObject(fwd.get(1), "fr");
        assertEquals(2, Json.asArray(d77.get("sources"), "s").size());
        Map<String, Object> expectedAuthor = new java.util.LinkedHashMap<>();
        expectedAuthor.put("workflow_id", "old-shard");
        expectedAuthor.put("workstream_id", null);
        expectedAuthor.put("agent_role", null);
        expectedAuthor.put("ts", null);
        assertEquals(expectedAuthor, Json.asObject(IndexWriter.entryTree(byId.get("D-04")).get("author"), "author"));
        assertTrue(Json.asObject(IndexWriter.entryTree(byId.get("D-04")).get("author"), "author").containsValue(null),
                "author nulls are emitted as null");
    }

    @Test
    void occurrencesMergeAndStaleAnnotationsFail(@TempDir Path tmp) throws Exception {
        Path ann = tmp.resolve("annotations.json");
        {
            Files.writeString(ann, "{\"annotations\":[{\"tag\":\"decision\",\"entry_id\":\"D-02\",\"path\":\"b.ts\",\"line\":9},"
                    + "{\"tag\":\"decision\",\"entry_id\":\"D-02\",\"path\":\"a.ts\",\"line\":3}]}");
            IndexBuilder.Result r = IndexBuilder.build(GraphRegistry.sdlcFallback(), corpus(), Instant.EPOCH, Optional.of(ann));
            Entry d02 = r.envelope().entries().stream().filter(b -> b.id().equals("D-02")).findFirst().orElseThrow();
            assertEquals(List.of(Map.of("type", "code", "path", "a.ts", "line", 3), Map.of("type", "code", "path", "b.ts", "line", 9)),
                    IndexWriter.entryTree(d02).get("occurrences"));
            assertTrue(r.envelope().entries().stream().filter(b -> !b.id().equals("D-02")).allMatch(b -> b.occurrences().isEmpty()));

            Files.writeString(ann, "{\"annotations\":[{\"tag\":\"decision\",\"entry_id\":\"D-999\",\"path\":\"x.ts\",\"line\":1}]}");
            FileCorpus fs = new FileCorpus(tmp);
            assertThrows(FoldException.class, () -> Annotations.load(fs, ann, Set.of("D-02")));
            assertEquals(Map.of(), Annotations.load(fs, tmp.resolve("nonexistent.json"), Set.of()));
        }
    }

    /**
     * The author overlay's shard test is the literal {@code docs/log/}, not the graph's resolved
     * {@code shardDir}: a shard under any other directory gets no author block.
     */
    @Test
    void authorOverlayIgnoresANonDefaultShardDir() {
        Map<String, String> types = new java.util.LinkedHashMap<>();
        types.put("decision", "D");
        types.put("question", "Q");
        // Unprefixed, so the overlays are not skipped wholesale.
        GraphDef alt = new GraphDef("alt", "", types, List.of("docs/alt.md"), "docs/alt-log",
                "index/entries.alt.json", Optional.empty());
        Fixtures.MemoryCorpus corpus = new Fixtures.MemoryCorpus()
                .put("docs/alt.md", "| D-01 | a canonical decision | s |\n")
                .put("docs/alt-log/shard-b.md", "| D-02 | a shard decision under the alt shard dir | s |\n")
                .put(".workflow/shard-b/meta.json", "{\"workstream_id\":\"WS-9\",\"agent_role\":\"driver\"}")
                .put(".workflow/shard-b/workflow-events.jsonl",
                        "{\"type\":\"decision.recorded\",\"entry_ref\":\"D-02\",\"ts\":\"2026-07-06T21:08:58.000Z\"}\n");

        IndexBuilder.Result r = IndexBuilder.build(alt, corpus, Instant.EPOCH);
        assertEquals(List.of("docs/alt.md", "docs/alt-log/shard-b.md"), r.envelope().sourceFiles());
        assertTrue(r.envelope().entries().stream().allMatch(b -> b.author().isEmpty()),
                "no author block under a shard dir that is not docs/log");
        assertEquals(Optional.empty(), Overlays.workflowIdOf("docs/alt-log/shard-b.md"));
        // The same file under the literal prefix does get one, so the gate is the prefix and nothing else.
        assertEquals(Optional.of("shard-b"), Overlays.workflowIdOf("docs/log/shard-b.md"));
        assertEquals(Optional.empty(), Overlays.workflowIdOf("docs/log.md"));
    }

    @Test
    void prefixedGraphsSkipAuthorIdentityOccurrencesAndForwardRefs(@TempDir Path tmp) throws Exception {
        // A real index/annotations.json beside --out cites sdlc ids; a pdlc build must not trip on it.
        Path ann = tmp.resolve("annotations.json");
        Files.writeString(ann, "{\"annotations\":[{\"tag\":\"decision\",\"entry_id\":\"D-162\",\"path\":\"x.ts\",\"line\":3}]}");
        Map<String, String> types = new java.util.LinkedHashMap<>();
        types.put("decision", "D");
        GraphDef pdlc = new GraphDef("pdlc", "PD-", types, List.of("docs/pdlc.md"), "docs/product/log",
                "index/entries.pdlc.json", Optional.empty());
        Fixtures.MemoryCorpus corpus = new Fixtures.MemoryCorpus()
                .put("docs/pdlc.md", "| PD-D-01 | a pdlc decision | s |\n")
                .put("docs/product/log/wf-1.md", "| PD-D-02 | a shard decision | s |\n")
                .put("docs/entry-identity/wf-1.jsonl", "{\"hash\":\"entry_c5b57272315d\",\"id\":\"PD-D-02\",\"workflow_id\":\"wf-1\",\"seq\":2}\n")
                .put(".workflow/wf-1/workflow-events.jsonl", "{\"entry_ref\":\"D-77\"}\n");
        IndexBuilder.Result r = IndexBuilder.build(pdlc, corpus, Instant.EPOCH, Optional.of(ann));
        assertEquals(Optional.of("pdlc"), r.envelope().graph());
        assertTrue(r.envelope().entries().stream().allMatch(b ->
                b.author().isEmpty() && b.identity().isEmpty() && b.occurrences().isEmpty()));
        assertEquals(List.of(), r.envelope().forwardReferences());
    }
}
