package com.mdalog.core.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.ingest.TypeCandidates.Candidate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TypeCandidatesTest {

    private static GraphDef sdlcLike() {
        Map<String, String> types = new LinkedHashMap<>();
        types.put("decision", "D");
        types.put("finding", "F");
        types.put("question", "Q");
        return new GraphDef("sdlc", "", types, List.of("docs/log.md"), "docs/log", "index/entries.json",
                Optional.empty());
    }

    @Test
    void onlyEverProposesDeclaredTypes() {
        List<Candidate> ranked = TypeCandidates.rank("we decided to ship the finding", sdlcLike());
        assertEquals(3, ranked.size());
        assertEquals(List.of("decision", "finding", "question"),
                ranked.stream().map(Candidate::type).sorted().toList());
    }

    @Test
    void scoresMatchingTypesAboveNonMatching() {
        List<Candidate> ranked = TypeCandidates.rank("the finding shows a clear pattern", sdlcLike());
        assertEquals("finding", ranked.get(0).type());
        assertTrue(ranked.get(0).score() > 0.0);
        assertEquals(0.0, ranked.stream().filter(c -> c.type().equals("question")).findFirst().orElseThrow().score());
    }

    @Test
    void noOverlapScoresEverythingZero() {
        List<Candidate> ranked = TypeCandidates.rank("completely unrelated text here", sdlcLike());
        for (Candidate c : ranked) {
            assertEquals(0.0, c.score());
        }
    }
}
