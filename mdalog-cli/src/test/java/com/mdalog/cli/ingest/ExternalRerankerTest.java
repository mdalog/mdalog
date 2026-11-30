package com.mdalog.cli.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.ingest.Reranker.Candidate;
import com.mdalog.core.ingest.Reranker.Choice;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@link ExternalReranker}'s stdin/stdout JSON contract with a real child process ({@code sh}). */
class ExternalRerankerTest {

    @Test
    void writesTheRequestAndParsesAChosenCandidate(@TempDir Path tmp) throws Exception {
        Path captured = tmp.resolve("request.json");
        ExternalReranker reranker = new ExternalReranker(
                "cat > " + captured + "; echo '{\"candidate_id\":\"D-01\",\"rationale\":\"matches\"}'", 10);

        Choice choice = reranker.choose("segment text",
                List.of(new Candidate("D-01", "desc one"), new Candidate("D-02", "desc two")));

        assertEquals(Optional.of("D-01"), choice.candidateId());
        assertEquals("matches", choice.rationale());
        String request = Files.readString(captured);
        assertTrue(request.contains("\"segment_text\":\"segment text\""), request);
        assertTrue(request.contains("\"id\":\"D-01\""), request);
        assertTrue(request.contains("\"description\":\"desc two\""), request);
    }

    @Test
    void parsesADeclinedChoice() {
        ExternalReranker reranker = new ExternalReranker(
                "cat > /dev/null; echo '{\"candidate_id\":null,\"rationale\":\"none fit\"}'", 10);

        Choice choice = reranker.choose("x", List.of(new Candidate("A", "a")));

        assertEquals(Optional.empty(), choice.candidateId());
        assertEquals("none fit", choice.rationale());
    }

    @Test
    void nonZeroExitCountsAsDecline() {
        ExternalReranker reranker = new ExternalReranker("cat > /dev/null; exit 7", 10);

        Choice choice = reranker.choose("x", List.of(new Candidate("A", "a")));

        assertEquals(Optional.empty(), choice.candidateId());
        assertTrue(choice.rationale().contains("exited 7"), choice.rationale());
    }

    @Test
    void malformedOutputCountsAsDecline() {
        ExternalReranker reranker = new ExternalReranker("cat > /dev/null; echo 'not json'", 10);

        Choice choice = reranker.choose("x", List.of(new Candidate("A", "a")));

        assertEquals(Optional.empty(), choice.candidateId());
        assertTrue(choice.rationale().contains("invalid output"), choice.rationale());
    }

    @Test
    void timeoutCountsAsDecline() {
        ExternalReranker reranker = new ExternalReranker("cat > /dev/null; sleep 5", 1);

        Choice choice = reranker.choose("x", List.of(new Candidate("A", "a")));

        assertEquals(Optional.empty(), choice.candidateId());
        assertTrue(choice.rationale().contains("timed out"), choice.rationale());
    }
}
