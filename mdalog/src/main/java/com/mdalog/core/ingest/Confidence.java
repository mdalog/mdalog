package com.mdalog.core.ingest;

import java.util.List;

/**
 * Decides whether a ranked decision can be accepted automatically or needs a human, by margin
 * sampling over the candidate scores rather than trusting a model's stated confidence.
 */
public final class Confidence {

    public enum Decision { AUTO_ACCEPT, NEEDS_REVIEW }

    private Confidence() {
    }

    /**
     * @param scoresDesc  candidate scores, highest first (empty means no candidate at all)
     * @param minScore    the top candidate must clear this to be considered at all
     * @param minMargin   the gap to the runner-up that counts as "not actually ambiguous"
     */
    public static Decision classify(List<Double> scoresDesc, double minScore, double minMargin) {
        if (scoresDesc.isEmpty()) {
            return Decision.NEEDS_REVIEW;
        }
        double top = scoresDesc.get(0);
        if (top < minScore) {
            return Decision.NEEDS_REVIEW;
        }
        double second = scoresDesc.size() > 1 ? scoresDesc.get(1) : 0.0;
        return (top - second) >= minMargin ? Decision.AUTO_ACCEPT : Decision.NEEDS_REVIEW;
    }
}
