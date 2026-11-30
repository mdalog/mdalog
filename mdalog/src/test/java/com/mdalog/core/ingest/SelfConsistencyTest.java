package com.mdalog.core.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.ingest.Reranker.Candidate;
import com.mdalog.core.ingest.Reranker.Choice;
import com.mdalog.core.ingest.SelfConsistency.Result;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SelfConsistencyTest {

    private static final List<Candidate> CANDIDATES = List.of(
            new Candidate("D-01", "first"), new Candidate("D-02", "second"));

    /** A reranker that returns a scripted sequence of choices, one per call. */
    private static Reranker scripted(Choice... choices) {
        Deque<Choice> queue = new ArrayDeque<>(List.of(choices));
        return (text, candidates) -> queue.poll();
    }

    @Test
    void unanimousChoiceHasFullAgreement() {
        Choice always = new Choice(Optional.of("D-01"), "clear match");
        Result r = SelfConsistency.sample(scripted(always, always, always), "text", CANDIDATES, 3);
        assertEquals(Optional.of("D-01"), r.candidateId());
        assertEquals(1.0, r.agreement());
        assertEquals(3, r.rationales().size());
    }

    @Test
    void splitVoteReportsPartialAgreement() {
        Result r = SelfConsistency.sample(scripted(
                new Choice(Optional.of("D-01"), "a"),
                new Choice(Optional.of("D-01"), "b"),
                new Choice(Optional.of("D-02"), "c")), "text", CANDIDATES, 3);
        assertEquals(Optional.of("D-01"), r.candidateId());
        assertEquals(2.0 / 3.0, r.agreement(), 1e-9);
        assertEquals(List.of(2.0 / 3.0, 1.0 / 3.0), r.voteShares());
    }

    @Test
    void tiedVoteBreaksTowardsTheHigherRankedCandidateOverNone() {
        Result r = SelfConsistency.sample(scripted(
                new Choice(Optional.of("D-02"), "a"),
                new Choice(Optional.empty(), "b")), "text", CANDIDATES, 2);
        assertEquals(Optional.of("D-02"), r.candidateId());
    }

    @Test
    void tiedVoteBetweenTwoRealCandidatesPrefersTheHigherRanked() {
        Result r = SelfConsistency.sample(scripted(
                new Choice(Optional.of("D-02"), "a"),
                new Choice(Optional.of("D-01"), "b")), "text", CANDIDATES, 2);
        assertEquals(Optional.of("D-01"), r.candidateId());
    }

    @Test
    void noCandidatesShortCircuitsWithoutCallingTheReranker() {
        AtomicInteger calls = new AtomicInteger();
        Reranker counting = (text, candidates) -> {
            calls.incrementAndGet();
            return new Choice(Optional.empty(), "n/a");
        };
        Result r = SelfConsistency.sample(counting, "text", List.of(), 5);
        assertEquals(Optional.empty(), r.candidateId());
        assertEquals(1.0, r.agreement());
        assertEquals(0, calls.get());
    }

    @Test
    void rejectsFewerThanOneSample() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> SelfConsistency.sample(scripted(), "text", CANDIDATES, 0));
        assertTrue(e.getMessage().contains("samples"));
    }

    @Test
    void allNoneVotesYieldEmptyWithFullAgreement() {
        Choice none = new Choice(Optional.empty(), "none fit");
        Result r = SelfConsistency.sample(scripted(none, none), "text", CANDIDATES, 2);
        assertFalse(r.candidateId().isPresent());
        assertEquals(1.0, r.agreement());
    }
}
