package com.mdalog.core.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.ingest.ConfirmQueue.Entry;
import com.mdalog.core.ingest.ConfirmQueue.Status;
import com.mdalog.core.ingest.Reranker.Candidate;
import com.mdalog.core.ingest.Reranker.Choice;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ConfirmQueueTest {

    @Test
    void autoAcceptLandsInReadyImmediately() {
        ConfirmQueue<String> queue = new ConfirmQueue<>();
        Entry<String> e = queue.submit("payload", Confidence.Decision.AUTO_ACCEPT);
        assertEquals(Status.AUTO_ACCEPTED, e.status());
        assertEquals(List.of(e), queue.ready());
        assertEquals(List.of(), queue.pending());
    }

    @Test
    void needsReviewParksInPending() {
        ConfirmQueue<String> queue = new ConfirmQueue<>();
        Entry<String> e = queue.submit("payload", Confidence.Decision.NEEDS_REVIEW);
        assertEquals(Status.PENDING_REVIEW, e.status());
        assertEquals(List.of(e), queue.pending());
        assertEquals(List.of(), queue.ready());
    }

    @Test
    void approvingAPendingEntryMovesItToReady() {
        ConfirmQueue<String> queue = new ConfirmQueue<>();
        Entry<String> e = queue.submit("payload", Confidence.Decision.NEEDS_REVIEW);
        Entry<String> approved = queue.approve(e.id(), "looks right");
        assertEquals(Status.APPROVED, approved.status());
        assertEquals(List.of("looks right"), approved.notes());
        assertEquals(List.of(approved), queue.ready());
        assertEquals(List.of(), queue.pending());
    }

    @Test
    void rejectingAPendingEntryLeavesItOutOfReady() {
        ConfirmQueue<String> queue = new ConfirmQueue<>();
        Entry<String> e = queue.submit("payload", Confidence.Decision.NEEDS_REVIEW);
        Entry<String> rejected = queue.reject(e.id(), "wrong candidate");
        assertEquals(Status.REJECTED, rejected.status());
        assertEquals(List.of(), queue.ready());
        assertEquals(List.of(), queue.pending());
    }

    @Test
    void cannotApproveAnAlreadyAutoAcceptedEntry() {
        ConfirmQueue<String> queue = new ConfirmQueue<>();
        Entry<String> e = queue.submit("payload", Confidence.Decision.AUTO_ACCEPT);
        assertThrows(IllegalStateException.class, () -> queue.approve(e.id(), "n/a"));
    }

    @Test
    void cannotActOnAnUnknownId() {
        ConfirmQueue<String> queue = new ConfirmQueue<>();
        assertThrows(NoSuchElementException.class, () -> queue.approve("nope", "n/a"));
    }

    @Test
    void findReturnsTheCurrentStateAfterATransition() {
        ConfirmQueue<String> queue = new ConfirmQueue<>();
        Entry<String> e = queue.submit("payload", Confidence.Decision.NEEDS_REVIEW);
        queue.approve(e.id(), "ok");
        assertEquals(Status.APPROVED, queue.find(e.id()).orElseThrow().status());
    }

    @Test
    void readyAndPendingPreserveSubmissionOrder() {
        ConfirmQueue<String> queue = new ConfirmQueue<>();
        Entry<String> a = queue.submit("a", Confidence.Decision.AUTO_ACCEPT);
        Entry<String> b = queue.submit("b", Confidence.Decision.AUTO_ACCEPT);
        assertEquals(List.of(a, b), queue.ready());
    }

    /**
     * SelfConsistency's vote shares feed Confidence.classify directly and its routing feeds the
     * queue, with no glue type between the three.
     */
    @Test
    void composesWithSelfConsistencyAndConfidence() {
        Deque<Choice> unanimous = new ArrayDeque<>(List.of(
                new Choice(Optional.of("D-01"), "a"), new Choice(Optional.of("D-01"), "b"),
                new Choice(Optional.of("D-01"), "c")));
        Reranker reranker = (text, candidates) -> unanimous.poll();
        List<Candidate> candidates = List.of(new Candidate("D-01", "first"), new Candidate("D-02", "second"));

        SelfConsistency.Result result = SelfConsistency.sample(reranker, "segment text", candidates, 3);
        Confidence.Decision routing = Confidence.classify(result.voteShares(), 0.5, 0.2);

        ConfirmQueue<SelfConsistency.Result> queue = new ConfirmQueue<>();
        Entry<SelfConsistency.Result> entry = queue.submit(result, routing);

        assertEquals(Status.AUTO_ACCEPTED, entry.status());
        assertTrue(queue.ready().contains(entry));
    }
}
