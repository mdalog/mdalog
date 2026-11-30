package com.mdalog.core.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.ingest.AnchorCandidates.Candidate;
import com.mdalog.core.model.Entry;
import com.mdalog.core.model.SourceRef;
import com.mdalog.core.model.Status;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class AnchorCandidatesTest {

    private static Entry entry(String id, String content) {
        return Entry.parsed(id, "decision", Status.SETTLED, Optional.empty(), "", content,
                new SourceRef("a.md", 1), List.of(), List.of());
    }

    @Test
    void ranksTheMostOverlappingEntryFirst() {
        List<Entry> corpus = List.of(
                entry("D-01", "the native storage layer uses JSONL records for identity"),
                entry("D-02", "GraalVM native-image keeps cold start under budget"));
        List<Candidate> ranked = AnchorCandidates.rank(
                "the identity encoder must match jq's JSONL compact encoding", corpus, 5);
        assertEquals("D-01", ranked.get(0).entryId());
        assertTrue(ranked.get(0).score() > ranked.get(1).score());
    }

    @Test
    void neverInventsAnIdOutsideTheGivenCorpus() {
        List<Entry> corpus = List.of(entry("D-01", "unrelated content entirely"));
        List<Candidate> ranked = AnchorCandidates.rank("completely different words here", corpus, 5);
        assertEquals(1, ranked.size());
        assertEquals("D-01", ranked.get(0).entryId());
        assertEquals(0.0, ranked.get(0).score());
    }

    @Test
    void emptyCorpusYieldsNoCandidates() {
        assertEquals(List.of(), AnchorCandidates.rank("some text", List.of(), 5));
    }

    @Test
    void topKLimitsResultSize() {
        List<Entry> corpus = List.of(entry("D-01", "alpha"), entry("D-02", "beta"), entry("D-03", "gamma"));
        assertEquals(2, AnchorCandidates.rank("alpha beta gamma", corpus, 2).size());
    }
}
