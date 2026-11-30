package com.mdalog.core.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.model.Entry;
import com.mdalog.core.store.GraphStore;
import com.mdalog.core.write.WriteException;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link LinkedPrEventOp} end to end over a real fixture repo (the same one {@link IngestOpTest}
 * uses), with no reranker anywhere in reach: this path must not need one.
 */
class LinkedPrEventOpTest {

    @Test
    void writesThroughTheDeterministicPathWithNoModelInvolved(@TempDir Path tmp) throws Exception {
        Path repo = IngestFixture.repo(tmp);
        GraphStore store = new GraphStore(repo, Optional.empty());
        LinkedPrEventOp op = new LinkedPrEventOp(store);

        LinkedPrEventOp.Result result = op.run(new LinkedPrEvent("decision", "the PR landed the fix", "D-01", "abc123"));

        assertTrue(result.written().isPresent());
        LinkedPrEventOp.Written w = result.written().get();
        assertEquals("decision", w.type());
        assertEquals("D-01", w.anchorEntryId());
        assertTrue(result.workflowId().startsWith("prevent-d-01-"), result.workflowId());
        assertTrue(store.snapshot().orElseThrow().entries().stream().map(Entry::id).anyMatch(id -> id.equals(w.id())),
                "the written entry is visible after the reload the op triggers");
    }

    @Test
    void replayingTheSameReferenceAndRevisionIsANoOp(@TempDir Path tmp) throws Exception {
        Path repo = IngestFixture.repo(tmp);
        GraphStore store = new GraphStore(repo, Optional.empty());
        LinkedPrEventOp op = new LinkedPrEventOp(store);
        LinkedPrEvent event = new LinkedPrEvent("decision", "the PR landed the fix", "D-01", "abc123");

        LinkedPrEventOp.Result first = op.run(event);
        long countAfterFirst = store.snapshot().orElseThrow().entries().size();
        LinkedPrEventOp.Result replay = op.run(event);

        assertTrue(first.written().isPresent());
        assertFalse(replay.written().isPresent(), "the second run of the identical event must be a no-op");
        assertEquals(first.workflowId(), replay.workflowId());
        assertEquals(countAfterFirst, store.snapshot().orElseThrow().entries().size(), "no duplicate entry was written");
    }

    @Test
    void aDifferentSourceRevisionOnTheSameReferenceWritesAgain(@TempDir Path tmp) throws Exception {
        Path repo = IngestFixture.repo(tmp);
        GraphStore store = new GraphStore(repo, Optional.empty());
        LinkedPrEventOp op = new LinkedPrEventOp(store);

        LinkedPrEventOp.Result first = op.run(new LinkedPrEvent("decision", "the PR landed the fix", "D-01", "abc123"));
        LinkedPrEventOp.Result second = op.run(new LinkedPrEvent("decision", "a follow-up PR landed too", "D-01", "def456"));

        assertTrue(first.written().isPresent());
        assertTrue(second.written().isPresent(), "a new source revision is a new event, not a replay");
        assertFalse(first.workflowId().equals(second.workflowId()));
        assertFalse(first.written().get().id().equals(second.written().get().id()));
    }

    @Test
    void differentlyPaddedReferenceSpellingsAreTheSameReplayTarget(@TempDir Path tmp) throws Exception {
        Path repo = IngestFixture.repo(tmp);
        GraphStore store = new GraphStore(repo, Optional.empty());
        LinkedPrEventOp op = new LinkedPrEventOp(store);

        LinkedPrEventOp.Result first = op.run(new LinkedPrEvent("decision", "the PR landed the fix", "D-1", "abc123"));
        LinkedPrEventOp.Result replay = op.run(new LinkedPrEvent("decision", "the PR landed the fix", "D-01", "abc123"));

        assertEquals(first.workflowId(), replay.workflowId(),
                "D-1 and D-01 name the same entry, so they must name the same replay workflow");
        assertFalse(replay.written().isPresent(), "the second run against the differently-padded spelling must be a no-op");
    }

    @Test
    void aHashCollisionBetweenTwoRevisionsStillWritesBoth(@TempDir Path tmp) throws Exception {
        Path repo = IngestFixture.repo(tmp);
        GraphStore store = new GraphStore(repo, Optional.empty());
        LinkedPrEventOp op = new LinkedPrEventOp(store);

        // A demonstrated WorkflowIds.forPrEvent collision: both hash to the same 6-char suffix.
        LinkedPrEventOp.Result first = op.run(new LinkedPrEvent("decision", "the PR landed the fix", "D-01", "rev-14021"));
        LinkedPrEventOp.Result second = op.run(new LinkedPrEvent("decision", "a different PR landed", "D-01", "rev-17941"));

        assertTrue(first.written().isPresent());
        assertTrue(second.written().isPresent(),
                "a colliding workflow id must not make a distinct source revision look like a replay");
        assertEquals(2, store.snapshot().orElseThrow().entries().stream()
                .filter(b -> b.id().equals(first.written().get().id()) || b.id().equals(second.written().get().id()))
                .count(), "both entries must land in the store");
    }

    @Test
    void aReplayWithAnInvalidTypeIsRejectedNotReportedAsAlreadyProcessed(@TempDir Path tmp) throws Exception {
        Path repo = IngestFixture.repo(tmp);
        GraphStore store = new GraphStore(repo, Optional.empty());
        LinkedPrEventOp op = new LinkedPrEventOp(store);
        op.run(new LinkedPrEvent("decision", "the PR landed the fix", "D-01", "abc123"));

        assertThrows(WriteException.class,
                () -> op.run(new LinkedPrEvent("not-a-real-type", "the PR landed the fix", "D-01", "abc123")),
                "a replay carrying an invalid type must be rejected, not reported as already_processed");
    }

    @Test
    void aReferenceThatDoesNotExistIsRejectedWithoutWriting(@TempDir Path tmp) throws Exception {
        Path repo = IngestFixture.repo(tmp);
        GraphStore store = new GraphStore(repo, Optional.empty());
        LinkedPrEventOp op = new LinkedPrEventOp(store);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> op.run(new LinkedPrEvent("decision", "dangling reference", "D-9999", "abc123")));

        assertTrue(ex.getMessage().contains("D-9999"), ex.getMessage());
    }

    @Test
    void anUnknownTypeIsRejectedByTheExistingWritePathBeforeAnythingIsWritten(@TempDir Path tmp) throws Exception {
        Path repo = IngestFixture.repo(tmp);
        GraphStore store = new GraphStore(repo, Optional.empty());
        LinkedPrEventOp op = new LinkedPrEventOp(store);

        assertThrows(WriteException.class,
                () -> op.run(new LinkedPrEvent("not-a-real-type", "content", "D-01", "abc123")));
    }

    @Test
    void blankFieldsAreRejectedBeforeAnyLookup() {
        assertThrows(IllegalArgumentException.class, () -> new LinkedPrEvent("", "content", "D-01", "abc123"));
        assertThrows(IllegalArgumentException.class, () -> new LinkedPrEvent("decision", "", "D-01", "abc123"));
        assertThrows(IllegalArgumentException.class, () -> new LinkedPrEvent("decision", "content", "", "abc123"));
        assertThrows(IllegalArgumentException.class, () -> new LinkedPrEvent("decision", "content", "D-01", ""));
        assertThrows(IllegalArgumentException.class,
                () -> new LinkedPrEvent("decision", "content", "D-01", "line1\nline2"));
    }
}
