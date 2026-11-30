package com.mdalog.core.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mdalog.core.ingest.Confidence.Decision;
import java.util.List;
import org.junit.jupiter.api.Test;

class ConfidenceTest {

    @Test
    void noCandidatesNeedsReview() {
        assertEquals(Decision.NEEDS_REVIEW, Confidence.classify(List.of(), 0.3, 0.2));
    }

    @Test
    void topBelowMinScoreNeedsReview() {
        assertEquals(Decision.NEEDS_REVIEW, Confidence.classify(List.of(0.2, 0.1), 0.3, 0.1));
    }

    @Test
    void closeRunnerUpNeedsReview() {
        assertEquals(Decision.NEEDS_REVIEW, Confidence.classify(List.of(0.6, 0.55), 0.3, 0.2));
    }

    @Test
    void clearMarginAutoAccepts() {
        assertEquals(Decision.AUTO_ACCEPT, Confidence.classify(List.of(0.9, 0.2), 0.3, 0.2));
    }

    @Test
    void singleCandidateAboveFloorAutoAccepts() {
        assertEquals(Decision.AUTO_ACCEPT, Confidence.classify(List.of(0.9), 0.3, 0.2));
    }
}
