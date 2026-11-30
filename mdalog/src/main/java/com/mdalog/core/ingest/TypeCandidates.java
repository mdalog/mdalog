package com.mdalog.core.ingest;

import com.mdalog.core.config.GraphDef;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Candidate types for a segment, drawn only from the graph's declared types. The score is stem
 * overlap between the segment and each type name: cheap and high-recall, meant to be re-scored by
 * a {@link Reranker}.
 */
public final class TypeCandidates {

    /** @param type a name from the graph's declared types; @param score lexical overlap, 0..1 */
    public record Candidate(String type, double score) {
    }

    private TypeCandidates() {
    }

    public static List<Candidate> rank(String segmentText, GraphDef graph) {
        Set<String> segmentStems = stems(segmentText);
        List<Candidate> scored = new ArrayList<>();
        for (String type : graph.types().keySet()) {
            Set<String> typeStems = stems(type);
            int hits = 0;
            for (String s : typeStems) {
                if (segmentStems.contains(s)) {
                    hits++;
                }
            }
            double score = typeStems.isEmpty() ? 0.0 : (double) hits / typeStems.size();
            scored.add(new Candidate(type, score));
        }
        scored.sort(Comparator.comparingDouble(Candidate::score).reversed()
                .thenComparing(Candidate::type));
        return scored;
    }

    private static Set<String> stems(String text) {
        Set<String> out = new java.util.LinkedHashSet<>();
        for (String t : Tokens.of(text)) {
            out.add(Tokens.stem(t));
        }
        return out;
    }
}
