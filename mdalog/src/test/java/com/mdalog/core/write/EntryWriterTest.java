package com.mdalog.core.write;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.Fixtures;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.identity.IdentityEncoder;
import com.mdalog.core.identity.SequenceSource;
import com.mdalog.core.inputs.IdentitySidecar;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.io.MemorySink;
import com.mdalog.core.mint.NumberMinter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * The whole write over memory: every file a write leaves behind, in the shape and
 * order it leaves them, with a deterministic clock, ULID source and identity.
 */
class EntryWriterTest {

    static final GraphDef SDLC = GraphRegistry.sdlcFallback();
    static final String WF = "test-wf-ABCDEF";
    static final Instant T0 = Instant.parse("2026-09-10T12:00:00.123Z");

    /** The fixture corpus in memory, so the pre-checks have a fold to look at. */
    static Fixtures.MemoryCorpus corpus() {
        Fixtures.MemoryCorpus c = new Fixtures.MemoryCorpus();
        Path dir = Fixtures.dir("entries-corpus");
        for (String f : List.of("docs/log.md", "docs/sdlc-design.md", "docs/tech-spec.md")) {
            try {
                c.put(f, Files.readString(dir.resolve(f)));
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return c;
    }

    /** A recording encoder: the address is a function of the three inputs, and the inputs are kept. */
    static final class FakeEncoder implements IdentityEncoder {
        final List<String> calls = new ArrayList<>();

        @Override
        public String address(String workflowId, int seq, String content) {
            calls.add(workflowId + "|" + seq + "|" + content);
            return "entry_" + String.format("%012x", (long) (workflowId + seq + content).hashCode() & 0xffffffffffffL);
        }
    }

    /** A sequence source that counts what the sink's sidecar holds: SidecarSequence over the same store. */
    static SequenceSource sequenceOver(MemorySink sink) {
        return wf -> {
            String file = IdentitySidecar.dir() + "/" + wf + ".jsonl";
            String text = sink.files.getOrDefault(file, "");
            int n = 0;
            for (String line : text.split("\n", -1)) {
                if (!line.isEmpty()) {
                    n++;
                }
            }
            return n + 1;
        };
    }

    static final NumberMinter NO_MINT = (g, l) -> {
        throw new AssertionError("an address-keyed graph never mints");
    };

    static EntryWriter writer(Corpus corpus, MemorySink sink, FakeEncoder enc, NumberMinter minter) {
        return new EntryWriter(corpus, sink, enc, sequenceOver(sink), minter,
                new Ulids(Clock.fixed(T0, ZoneOffset.UTC), new Random(7)), Clock.fixed(T0, ZoneOffset.UTC), Optional.empty());
    }

    @Test
    void firstEntrySeedsTheShardTheGenesisAndEveryJournalFile() {
        MemorySink sink = new MemorySink();
        FakeEncoder enc = new FakeEncoder();
        EntryWriter.Result r = writer(corpus(), sink, enc, NO_MINT).write(SDLC, false,
                AddRequest.of("decision", "  A new decision citing D-01  ", WF).withSection("§1").withRelationships("references:D-01"));

        assertEquals(List.of(WF + "|1|A new decision citing D-01"), enc.calls, "trimmed content, seq 1");
        String id = r.id();
        assertEquals(r.identity(), id, "sdlc rows are keyed by the address");
        assertTrue(id.matches("entry_[0-9a-f]{12}"), id);

        String row = "| " + id + " | A new decision citing D-01 | §1 | @references(D-01) |";
        assertEquals(MarkdownRow.shardHeader(WF) + row + "\n", sink.files.get("docs/log/" + WF + ".md"));
        assertEquals("{\"hash\":\"" + id + "\",\"id\":\"\",\"workflow_id\":\"" + WF + "\",\"seq\":1,\"type\":\"decision\"}\n",
                sink.files.get("docs/entry-identity/" + WF + ".jsonl"));

        String[] events = sink.files.get(".workflow/" + WF + "/workflow-events.jsonl").split("\n");
        assertEquals(2, events.length);
        String genesisId = events[0].substring(7, 33);
        assertTrue(Ulids.isUlid(genesisId), genesisId);
        assertEquals("{\"id\":\"" + genesisId + "\",\"ts\":\"2026-09-10T12:00:00.123Z\",\"type\":\"workflow.started\",\"schema_version\":1,"
                + "\"caused_by\":null,\"entry_ref\":null,\"slice_ref\":null,\"payload_ref\":null}", events[0]);
        assertEquals("{\"id\":\"" + r.intentId() + "\",\"ts\":\"2026-09-10T12:00:00.123Z\",\"type\":\"decision.recorded\",\"schema_version\":1,"
                + "\"caused_by\":\"" + genesisId + "\",\"entry_ref\":\"" + id + "\",\"slice_ref\":null,\"payload_ref\":null}", events[1]);
        assertTrue(r.intentId().compareTo(genesisId) > 0, "monotonic within the fixed millisecond");
        assertEquals(r.intentId(), sink.files.get(".workflow/" + WF + "/last_ulid.txt"));

        assertFalse(sink.files.containsKey(".workflow/" + WF + "/intents/" + r.intentId() + ".intent.json"), "intent removed after commit");
        assertTrue(sink.ops.contains("write:.workflow/" + WF + "/intents/" + r.intentId() + ".intent.json"), "but it was journaled first");
        assertTrue(sink.dirs.containsAll(List.of(".workflow/" + WF + "/intents", ".workflow/" + WF + "/payloads", ".workflow/" + WF + "/phases")));
        assertFalse(sink.files.containsKey("docs/log/" + WF + ".jsonl"), "no native record without --native");

        assertEquals("{\"id\":\"" + id + "\",\"intent_id\":\"" + r.intentId() + "\",\"status\":\"committed\",\"identity\":\"" + id + "\"}",
                r.stdoutJson());
        assertEquals(List.of(), r.warnings(), "a typed edge silences the warning");

        // Order: header, (genesis) event, last_ulid, intent, row, event, intent removed, sidecar.
        List<String> ops = sink.ops.stream().filter(o -> !o.startsWith("mkdirs")).toList();
        int header = ops.indexOf("write:docs/log/" + WF + ".md");
        int intent = ops.indexOf("write:.workflow/" + WF + "/intents/" + r.intentId() + ".intent.json");
        int rowAt = ops.indexOf("appendRow:docs/log/" + WF + ".md");
        int event = ops.lastIndexOf("appendLine:.workflow/" + WF + "/workflow-events.jsonl");
        int rm = ops.indexOf("delete:.workflow/" + WF + "/intents/" + r.intentId() + ".intent.json");
        int sidecar = ops.indexOf("appendLine:docs/entry-identity/" + WF + ".jsonl");
        assertTrue(header < intent && intent < rowAt && rowAt < event && event < rm && rm < sidecar, String.valueOf(ops));
    }

    @Test
    void secondEntryChainsOffTheLastEventAndTakesSeqTwo() {
        MemorySink sink = new MemorySink();
        FakeEncoder enc = new FakeEncoder();
        EntryWriter w = writer(corpus(), sink, enc, NO_MINT);
        EntryWriter.Result first = w.write(SDLC, false, AddRequest.of("question", "Is it?", WF).withStandalone(true));
        EntryWriter.Result second = w.write(SDLC, false, AddRequest.of("finding", "It is", WF));

        assertEquals(List.of(WF + "|1|Is it?", WF + "|2|It is"), enc.calls);
        String[] events = sink.files.get(".workflow/" + WF + "/workflow-events.jsonl").split("\n");
        assertEquals(3, events.length, "one genesis, never two");
        assertTrue(events[2].contains("\"caused_by\":\"" + first.intentId() + "\""), events[2]);
        assertTrue(events[2].contains("\"entry_ref\":\"" + second.id() + "\""));
        String shard = sink.files.get("docs/log/" + WF + ".md");
        assertTrue(shard.endsWith("| " + first.id() + " | Is it? | — |\n| " + second.id() + " | It is | — |\n"), shard);
        assertEquals(2, sink.files.get("docs/entry-identity/" + WF + ".jsonl").split("\n").length);
        assertEquals(List.of(), first.warnings());
        assertEquals(List.of("mdalog add: " + second.id() + " was emitted with no typed edge and no --standalone marker — most entries cite or "
                + "build on something; consider --relationships type:target[,...] (references/derived-from/refines/supports/relates-to), "
                + "or pass --standalone if this one genuinely stands alone."), second.warnings());
    }

    @Test
    void supersedeAmendsAndRetractsGoThroughThePreChecksAndIntoTheCell() {
        MemorySink sink = new MemorySink();
        EntryWriter w = writer(corpus(), sink, new FakeEncoder(), NO_MINT);
        EntryWriter.Result r = w.write(SDLC, false, AddRequest.of("decision", "replace it", WF)
                .withSupersede("D-03", "wrong").withAmends("D-05").withRetracts("D-05,supports,D-03").withRelationships("refines:P-01"));
        String shard = sink.files.get("docs/log/" + WF + ".md");
        assertTrue(shard.endsWith("| " + r.id() + " | supersedes D-03: wrong. replace it | — | @amends(D-05) @refines(P-01) @supersedes(D-03) "
                + "@retracts(D-05,supports,D-03) |\n"), shard);

        // A refused pre-check: exit 2, the header-only shard is the only trace (it is seeded before the mutex).
        MemorySink refused = new MemorySink();
        WriteException e = assertThrows(WriteException.class, () -> writer(corpus(), refused, new FakeEncoder(), NO_MINT)
                .write(SDLC, false, AddRequest.of("decision", "again", WF).withSupersede("D-04", "twice")));
        assertEquals(2, e.exitCode());
        assertEquals("{\"error\":\"double-supersede: target already superseded\",\"details\":{\"target\":\"D-04\"}}", e.stderrLines().get(0));
        assertEquals(Map.of("docs/log/" + WF + ".md", MarkdownRow.shardHeader(WF)), refused.files);
    }

    @Test
    void nativeFlagAppendsTheRecordAndRendersTheRowFromIt() {
        MemorySink sink = new MemorySink();
        EntryWriter w = writer(corpus(), sink, new FakeEncoder(), NO_MINT);
        EntryWriter.Result r = w.write(SDLC, false, AddRequest.of("decision", "a | b", WF).withRelationships("supports:D-03").withNative(true));
        assertEquals("{\"id\":\"" + r.id() + "\",\"type\":\"decision\",\"status\":\"settled\",\"content\":\"a | b\",\"section\":\"—\","
                + "\"edges\":[{\"type\":\"supports\",\"target\":\"D-03\"}]}\n", sink.files.get("docs/log/" + WF + ".jsonl"));
        assertTrue(sink.files.get("docs/log/" + WF + ".md").endsWith("| " + r.id() + " | a \\| b | — | @supports(D-03) |\n"));
        int record = sink.ops.indexOf("appendLine:docs/log/" + WF + ".jsonl");
        int row = sink.ops.indexOf("appendRow:docs/log/" + WF + ".md");
        assertTrue(record > 0 && record < row, "the record lands first; the row is its rendering");

        GraphDef pdlc = new GraphDef("pdlc", "PD-", Map.of("decision", "D"), List.of("docs/pdlc.md"), "docs/pdlc-log", "index/pdlc.json", Optional.empty());
        WriteException e = assertThrows(WriteException.class, () -> writer(corpus(), new MemorySink(), new FakeEncoder(), (g, l) -> "PD-D-01")
                .write(pdlc, true, AddRequest.of("decision", "x", WF).withNative(true)));
        assertEquals(2, e.exitCode());
        assertTrue(e.stderrLines().get(0).startsWith("{\"error\":\"--native requires an address-keyed graph"), e.getMessage());
    }

    @Test
    void numberedGraphsStillMintAndSidecarTheAddress() {
        MemorySink sink = new MemorySink();
        FakeEncoder enc = new FakeEncoder();
        GraphDef pdlc = new GraphDef("pdlc", "PD-", Map.of("decision", "D", "hypothesis", "H"), List.of("docs/pdlc.md"),
                "docs/pdlc-log", "index/pdlc.json", Optional.empty());
        List<String> minted = new ArrayList<>();
        NumberMinter minter = (g, letter) -> {
            minted.add(g.id() + ":" + letter);
            return "PD-H-07";
        };
        EntryWriter.Result r = writer(new Fixtures.MemoryCorpus(), sink, enc, minter).write(pdlc, true,
                AddRequest.of("hypothesis", "maybe", WF).withStandalone(true));
        assertEquals(List.of("pdlc:H"), minted);
        assertEquals("PD-H-07", r.id());
        assertTrue(r.identity().startsWith("entry_"));
        assertTrue(sink.files.get("docs/pdlc-log/" + WF + ".md").endsWith("| PD-H-07 | maybe | — |\n"));
        assertEquals("{\"hash\":\"" + r.identity() + "\",\"id\":\"\",\"workflow_id\":\"" + WF + "\",\"seq\":1,\"type\":\"hypothesis\"}\n",
                sink.files.get("docs/entry-identity/" + WF + ".jsonl"));
        assertTrue(r.stdoutJson().startsWith("{\"id\":\"PD-H-07\",\"intent_id\":\""));
    }

    @Test
    void explicitWorkflowDirAndTheEventLineCap() {
        MemorySink sink = new MemorySink();
        EntryWriter w = writer(corpus(), sink, new FakeEncoder(), NO_MINT);
        w.write(SDLC, false, AddRequest.of("decision", "x", WF).withStandalone(true).withWorkflowDir("/elsewhere/wf"));
        assertTrue(sink.files.containsKey("/elsewhere/wf/workflow-events.jsonl"));
        assertTrue(sink.files.containsKey("/elsewhere/wf/last_ulid.txt"));

        String huge = "y".repeat(4100);
        WriteException e = assertThrows(WriteException.class, () -> w.write(SDLC, false, AddRequest.of("decision", huge, WF).withStandalone(true)));
        assertEquals(3, e.exitCode());
        assertEquals(List.of("{\"error\":\"log_md_chunk exceeds 4096-byte soft cap\",\"details\":{\"size\":" + (huge.length() + 31) + "}}",
                "{\"error\":\"write failed\"}"), e.stderrLines());
        assertFalse(sink.files.get("docs/log/" + WF + ".md").contains("yyyy"), "nothing landed");
    }

    /** The write side's boundary: nothing outside shard dir, sidecar dir and the journal is written. */
    @Test
    void writesStayInsideTheBoundary() {
        MemorySink sink = new MemorySink();
        EntryWriter w = writer(corpus(), sink, new FakeEncoder(), NO_MINT);
        w.write(SDLC, false, AddRequest.of("decision", "x", WF).withSupersede("D-03", "why").withNative(true));
        for (String op : sink.ops) {
            String path = op.substring(op.indexOf(':') + 1);
            assertTrue(path.startsWith(SDLC.shardDir()) || path.startsWith(IdentitySidecar.dir() + "/") || path.startsWith(".workflow/" + WF),
                    "wrote outside the boundary: " + op);
        }
    }
}
