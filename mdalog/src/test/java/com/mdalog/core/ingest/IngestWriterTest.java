package com.mdalog.core.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.Fixtures;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.identity.IdentityEncoder;
import com.mdalog.core.identity.SequenceSource;
import com.mdalog.core.inputs.IdentitySidecar;
import com.mdalog.core.io.MemorySink;
import com.mdalog.core.model.Edge;
import com.mdalog.core.write.EntryWriter;
import com.mdalog.core.write.Ulids;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** {@link IngestWriter} over the same in-memory harness {@code EntryWriterTest} uses. */
class IngestWriterTest {

    static final GraphDef SDLC = GraphRegistry.sdlcFallback();
    static final Instant T0 = Instant.parse("2026-09-21T12:00:00.000Z");

    static final class FakeEncoder implements IdentityEncoder {
        @Override
        public String address(String workflowId, int seq, String content) {
            return "entry_" + String.format("%012x", (long) (workflowId + seq + content).hashCode() & 0xffffffffffffL);
        }
    }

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

    static IngestWriter ingestWriter(MemorySink sink) {
        EntryWriter entryWriter = new EntryWriter(new Fixtures.MemoryCorpus(), sink, new FakeEncoder(), sequenceOver(sink),
                (g, l) -> { throw new AssertionError("sdlc never mints"); },
                new Ulids(Clock.fixed(T0, ZoneOffset.UTC), new Random(7)), Clock.fixed(T0, ZoneOffset.UTC), Optional.empty());
        return new IngestWriter(entryWriter, SDLC, false);
    }

    @Test
    void anAnchorEdgeBecomesARelationshipAndSuppressesTheNoEdgeWarning() {
        MemorySink sink = new MemorySink();
        IngestDecision decision = new IngestDecision("decision", "we decided to ship it", Optional.empty(),
                Optional.of(Edge.of("references", "D-01")));
        EntryWriter.Result r = ingestWriter(sink).write(decision, "ingest-corpus-ABCDEF");

        String shard = sink.files.get("docs/log/ingest-corpus-ABCDEF.md");
        assertTrue(shard.endsWith("| " + r.id() + " | we decided to ship it | — | @references(D-01) |\n"), shard);
        assertEquals(List.of(), r.warnings());
    }

    @Test
    void noAnchorEdgeSetsStandaloneAndLeavesTheEdgeCellEmpty() {
        MemorySink sink = new MemorySink();
        IngestDecision decision = new IngestDecision("observation", "an isolated observation", Optional.empty(), Optional.empty());
        EntryWriter.Result r = ingestWriter(sink).write(decision, "ingest-corpus-ABCDEF");

        String shard = sink.files.get("docs/log/ingest-corpus-ABCDEF.md");
        assertTrue(shard.endsWith("| " + r.id() + " | an isolated observation | — |\n"), shard);
        assertEquals(List.of(), r.warnings(), "--standalone silences the no-typed-edge warning");
    }

    @Test
    void sectionIsCarriedThrough() {
        MemorySink sink = new MemorySink();
        IngestDecision decision = new IngestDecision("finding", "the p95 held", Optional.of("§3"), Optional.empty());
        ingestWriter(sink).write(decision, "ingest-corpus-ABCDEF");

        String shard = sink.files.get("docs/log/ingest-corpus-ABCDEF.md");
        assertTrue(shard.contains("| the p95 held | §3 |"), shard);
    }
}
