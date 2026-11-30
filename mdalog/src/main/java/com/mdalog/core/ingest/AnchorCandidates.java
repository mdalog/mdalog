package com.mdalog.core.ingest;

import com.mdalog.core.model.Entry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Cheap, high-recall anchor candidates for a segment, for a {@link Reranker} to choose from. Every
 * candidate is a real id from the given corpus, so the reranker cannot invent a reference.
 */
public final class AnchorCandidates {

    /** @param entryId a real id from the corpus given to {@link #rank}; @param score lexical overlap, 0..1 */
    public record Candidate(String entryId, double score) {
    }

    private AnchorCandidates() {
    }

    /** Jaccard token overlap between the segment and each entry's content, descending, ties by id. */
    public static List<Candidate> rank(String segmentText, List<Entry> corpus, int topK) {
        Set<String> segmentTokens = Tokens.of(segmentText);
        List<Candidate> scored = new ArrayList<>(corpus.size());
        for (Entry b : corpus) {
            scored.add(new Candidate(b.id(), jaccard(segmentTokens, Tokens.of(b.content()))));
        }
        scored.sort(Comparator.comparingDouble(Candidate::score).reversed()
                .thenComparing(Candidate::entryId));
        return scored.subList(0, Math.min(topK, scored.size()));
    }

    private static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0.0;
        }
        int intersection = 0;
        for (String t : a) {
            if (b.contains(t)) {
                intersection++;
            }
        }
        int union = a.size() + b.size() - intersection;
        return union == 0 ? 0.0 : (double) intersection / union;
    }
}
