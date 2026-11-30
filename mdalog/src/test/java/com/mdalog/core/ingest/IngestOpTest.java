package com.mdalog.core.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.ingest.Reranker.Candidate;
import com.mdalog.core.ingest.Reranker.Choice;
import com.mdalog.core.model.Entry;
import com.mdalog.core.store.GraphStore;
import java.nio.file.Path;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link IngestOp} end to end over a real fixture repo, with a scripted {@link Reranker}.
 */
class IngestOpTest {

    /** Picks the candidate whose id equals {@code pick} when offered, else declines. */
    private static Reranker alwaysPick(String pick) {
        return (text, candidates) -> {
            for (Candidate c : candidates) {
                if (c.id().equals(pick)) {
                    return new Choice(Optional.of(pick), "matches " + pick);
                }
            }
            return new Choice(Optional.empty(), "no match for " + pick);
        };
    }

    /** Alternates between the first two offered candidates, call over call: never a majority. */
    private static Reranker alternatingFirstTwo() {
        AtomicInteger n = new AtomicInteger();
        return (text, candidates) -> {
            if (candidates.isEmpty()) {
                return new Choice(Optional.empty(), "nothing offered");
            }
            Candidate c = candidates.get(n.getAndIncrement() % Math.min(2, candidates.size()));
            return new Choice(Optional.of(c.id()), "alternating");
        };
    }

    @Test
    void writesAConfidentSegmentAndReloadsTheStore(@TempDir Path tmp) throws Exception {
        Path repo = IngestFixture.repo(tmp);
        GraphStore store = new GraphStore(repo, Optional.empty());
        IngestOp op = new IngestOp(store, alwaysPick("decision"), new Random(1), new ConfirmQueue<>());

        IngestOp.Result result = op.run(
                new IngestOp.Request("", "test-corpus", "We decided to adopt the new approach.", 3, 0.5, 0.2, 5));

        assertEquals(1, result.written().size(), result.pending().toString());
        assertEquals(0, result.pending().size());
        IngestOp.Written w = result.written().get(0);
        assertEquals("decision", w.type());
        assertTrue(w.anchorEntryId().isEmpty(), "the reranker never matches a real anchor id, so none is chosen");
        assertTrue(result.workflowId().startsWith("ingest-test-corpus-"), result.workflowId());

        assertTrue(store.snapshot().orElseThrow().entries().stream().map(Entry::id).anyMatch(id -> id.equals(w.id())),
                "the written entry is visible after the reload ingest triggers");
    }

    @Test
    void writesWithARealAnchorWhenTheRerankerPicksOne(@TempDir Path tmp) throws Exception {
        Path repo = IngestFixture.repo(tmp);
        GraphStore store = new GraphStore(repo, Optional.empty());
        // "decision" satisfies the type call; "D-01" (a real bullet-form entry in the fixture) satisfies the anchor call.
        Reranker reranker = (text, candidates) -> {
            for (Candidate c : candidates) {
                if (c.id().equals("decision") || c.id().equals("D-01")) {
                    return new Choice(Optional.of(c.id()), "match");
                }
            }
            return new Choice(Optional.empty(), "no match");
        };
        IngestOp op = new IngestOp(store, reranker, new Random(1), new ConfirmQueue<>());

        IngestOp.Result result = op.run(
                new IngestOp.Request("", "test-corpus", "This builds directly on the fictional scope.", 3, 0.5, 0.2, 5));

        assertEquals(1, result.written().size(), result.pending().toString());
        assertEquals(Optional.of("D-01"), result.written().get(0).anchorEntryId());
    }

    @Test
    void parksAnAmbiguousTypeDecisionInPendingWithoutWriting(@TempDir Path tmp) throws Exception {
        Path repo = IngestFixture.repo(tmp);
        GraphStore store = new GraphStore(repo, Optional.empty());
        IngestOp op = new IngestOp(store, alternatingFirstTwo(), new Random(1), new ConfirmQueue<>());

        IngestOp.Result result = op.run(
                new IngestOp.Request("", "test-corpus", "Some ambiguous text with no clear type.", 4, 0.5, 0.2, 5));

        assertEquals(0, result.written().size());
        assertEquals(1, result.pending().size());
        assertEquals("type undetermined or ambiguous", result.pending().get(0).reason());
        assertTrue(!result.pending().get(0).queueId().isBlank());
    }

    @Test
    void confirmingAPendingSegmentWritesItAndClearsItFromPending(@TempDir Path tmp) throws Exception {
        Path repo = IngestFixture.repo(tmp);
        GraphStore store = new GraphStore(repo, Optional.empty());
        ConfirmQueue<PendingIngest> queue = new ConfirmQueue<>();
        IngestOp op = new IngestOp(store, alternatingFirstTwo(), new Random(1), queue);
        IngestOp.Result result = op.run(
                new IngestOp.Request("", "test-corpus", "Some ambiguous text with no clear type.", 4, 0.5, 0.2, 5));
        String queueId = result.pending().get(0).queueId();

        IngestOp.Written written = op.confirm(queueId, "decision", Optional.of("D-01"), "reviewed, it's a decision");

        assertEquals("decision", written.type());
        assertEquals(Optional.of("D-01"), written.anchorEntryId());
        assertEquals(List.of(), op.pendingReviews(), "confirming moves the entry out of pending");
        assertTrue(store.snapshot().orElseThrow().entries().stream().map(Entry::id).anyMatch(id -> id.equals(written.id())),
                "the confirmed write is visible after the reload confirm triggers");
    }

    @Test
    void rejectingAPendingSegmentWritesNothingAndClearsItFromPending(@TempDir Path tmp) throws Exception {
        Path repo = IngestFixture.repo(tmp);
        GraphStore store = new GraphStore(repo, Optional.empty());
        ConfirmQueue<PendingIngest> queue = new ConfirmQueue<>();
        IngestOp op = new IngestOp(store, alternatingFirstTwo(), new Random(1), queue);
        IngestOp.Result result = op.run(
                new IngestOp.Request("", "test-corpus", "Some ambiguous text with no clear type.", 4, 0.5, 0.2, 5));
        String queueId = result.pending().get(0).queueId();

        ConfirmQueue.Entry<PendingIngest> rejected = op.reject(queueId, "not worth keeping");

        assertEquals(ConfirmQueue.Status.REJECTED, rejected.status());
        assertEquals(List.of(), op.pendingReviews());
    }

    @Test
    void confirmingAnUnknownQueueIdFails(@TempDir Path tmp) throws Exception {
        Path repo = IngestFixture.repo(tmp);
        GraphStore store = new GraphStore(repo, Optional.empty());
        IngestOp op = new IngestOp(store, alwaysPick("decision"), new Random(1), new ConfirmQueue<>());

        assertThrows(NoSuchElementException.class, () -> op.confirm("q-999", "decision", Optional.empty(), ""));
    }
}
