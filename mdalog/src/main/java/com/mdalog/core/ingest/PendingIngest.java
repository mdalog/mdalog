package com.mdalog.core.ingest;

import java.util.List;

/**
 * An {@code ingest} segment waiting for a human: the segment, why the automatic decision did not
 * clear the confidence gate, and the candidates the reranker saw, so a later
 * {@code confirm}/{@code reject} can act on it without re-running the pipeline.
 */
public record PendingIngest(String workflowId, String segmentText, String reason,
                            List<TypeCandidates.Candidate> typeCandidates,
                            List<AnchorCandidates.Candidate> anchorCandidates) {
}
