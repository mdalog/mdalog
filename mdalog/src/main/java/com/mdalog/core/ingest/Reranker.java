package com.mdalog.core.ingest;

import java.util.List;
import java.util.Optional;

/**
 * Picks one candidate from the shortlist {@link AnchorCandidates} or {@link TypeCandidates}
 * produced. An implementation must return a {@link Choice#candidateId()} from the given
 * candidates, or empty for "none of these fit", and should enforce that structurally (for example
 * a JSON-schema enum of the ids). {@code mdalog} has no model dependency, so no implementation
 * lives here.
 */
public interface Reranker {

    /** @param id a real id from the candidate set handed to {@link #choose}; @param description what the reranker sees for it */
    record Candidate(String id, String description) {
    }

    /** @param candidateId empty means "none of the candidates fit"; @param rationale a short, human-auditable reason */
    record Choice(Optional<String> candidateId, String rationale) {
    }

    Choice choose(String segmentText, List<Candidate> candidates);
}
