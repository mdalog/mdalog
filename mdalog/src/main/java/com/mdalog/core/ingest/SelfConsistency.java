package com.mdalog.core.ingest;

import com.mdalog.core.ingest.Reranker.Candidate;
import com.mdalog.core.ingest.Reranker.Choice;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Self-consistency sampling over a {@link Reranker}: repeat the call and vote, since agreement
 * across samples is a better signal than a model's stated confidence. {@link Result#voteShares()}
 * has the ranked-scores shape {@link Confidence#classify} expects.
 */
public final class SelfConsistency {

    /**
     * @param candidateId the majority vote (or empty for "none")
     * @param voteShares  every distinct answer's share of the samples, descending, summing to 1.0
     */
    public record Result(Optional<String> candidateId, List<Double> voteShares, List<String> rationales) {
        /** The winner's share. */
        public double agreement() {
            return voteShares.isEmpty() ? 0.0 : voteShares.get(0);
        }
    }

    private SelfConsistency() {
    }

    public static Result sample(Reranker reranker, String segmentText, List<Candidate> candidates, int samples) {
        if (samples < 1) {
            throw new IllegalArgumentException("samples must be at least 1, got " + samples);
        }
        if (candidates.isEmpty()) {
            return new Result(Optional.empty(), List.of(1.0), List.of());
        }

        List<String> order = new ArrayList<>(candidates.size() + 1);
        for (Candidate c : candidates) {
            order.add(c.id());
        }
        order.add(""); // "none" sentinel, lowest tie-break priority

        Map<String, Integer> votes = new LinkedHashMap<>();
        List<String> rationales = new ArrayList<>(samples);
        for (int i = 0; i < samples; i++) {
            Choice choice = reranker.choose(segmentText, candidates);
            String key = choice.candidateId().orElse("");
            votes.merge(key, 1, Integer::sum);
            rationales.add(choice.rationale());
        }

        String winner = "";
        int winnerVotes = -1;
        int winnerRank = order.size();
        for (Map.Entry<String, Integer> e : votes.entrySet()) {
            int rank = order.indexOf(e.getKey());
            if (rank < 0) {
                rank = order.size(); // a stray id the reranker should never have returned
            }
            if (e.getValue() > winnerVotes || (e.getValue() == winnerVotes && rank < winnerRank)) {
                winner = e.getKey();
                winnerVotes = e.getValue();
                winnerRank = rank;
            }
        }

        List<Double> shares = votes.values().stream()
                .map(v -> (double) v / samples)
                .sorted(java.util.Comparator.reverseOrder())
                .toList();
        return new Result(winner.isEmpty() ? Optional.empty() : Optional.of(winner), shares, rationales);
    }
}
