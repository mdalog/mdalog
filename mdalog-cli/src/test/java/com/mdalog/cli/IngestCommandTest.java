package com.mdalog.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code mdalog ingest} through the real command tree, with a scripted {@code sh} reranker. */
class IngestCommandTest {

    static final String CORPUS_ID = "test-corpus";

    /** Picks the candidate whose id equals {@code pick} when offered in the request, else declines. */
    private static String rerankerPicking(String pick) {
        return "json=$(cat); if echo \"$json\" | grep -q \"\\\"id\\\":\\\"" + pick + "\\\"\"; "
                + "then echo '{\"candidate_id\":\"" + pick + "\",\"rationale\":\"matches\"}'; "
                + "else echo '{\"candidate_id\":null,\"rationale\":\"no match\"}'; fi";
    }

    private static final String ALWAYS_DECLINES = "cat > /dev/null; echo '{\"candidate_id\":null,\"rationale\":\"declined\"}'";

    /** The fixture corpus as the scope (no git checkout: the mutex falls back to docs/, as {@code mdalog add} does). */
    private static Path scope(Path tmp) throws Exception {
        Path src = Path.of(System.getProperty("entries.fixtures", "../mdalog/src/test/resources/fixtures"))
                .resolve("entries-corpus").toAbsolutePath().normalize();
        Files.createDirectories(tmp.resolve("docs"));
        for (String f : List.of("log.md", "sdlc-design.md", "tech-spec.md")) {
            Files.copy(src.resolve("docs").resolve(f), tmp.resolve("docs").resolve(f));
        }
        return tmp;
    }

    /** Runs the tree with stdout and stderr captured. */
    private static final class Run {
        final int exit;
        final String out;
        final String err;

        Run(String... args) {
            PrintStream o = System.out;
            PrintStream e = System.err;
            ByteArrayOutputStream ob = new ByteArrayOutputStream();
            ByteArrayOutputStream eb = new ByteArrayOutputStream();
            try {
                System.setOut(new PrintStream(ob, true, StandardCharsets.UTF_8));
                System.setErr(new PrintStream(eb, true, StandardCharsets.UTF_8));
                exit = MdalogCli.run(args);
            } finally {
                System.setOut(o);
                System.setErr(e);
            }
            out = ob.toString(StandardCharsets.UTF_8);
            err = eb.toString(StandardCharsets.UTF_8);
        }
    }

    @Test
    void writesAConfidentSegmentThroughTheRerankerCmd(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        Path input = tmp.resolve("doc.txt");
        Files.writeString(input, "We decided to adopt the new approach.");

        Run r = new Run("ingest", "--corpus-id", CORPUS_ID, "--reranker-cmd", rerankerPicking("decision"),
                "--scope", scope.toString(), input.toString());

        assertEquals(0, r.exit, r.err);
        assertTrue(r.out.contains("\"type\":\"decision\""), r.out);
        assertTrue(r.out.contains("\"workflow_id\":\"ingest-" + CORPUS_ID + "-"), r.out);
        assertFalse(r.out.contains("\"pending\":[{"), "the confident segment does not land in pending: " + r.out);
    }

    @Test
    void printsPendingWhenTheRerankerDeclinesEverything(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        Path input = tmp.resolve("doc.txt");
        Files.writeString(input, "Some ambiguous text with no clear type.");

        Run r = new Run("ingest", "--corpus-id", CORPUS_ID, "--reranker-cmd", ALWAYS_DECLINES,
                "--scope", scope.toString(), input.toString());

        assertEquals(0, r.exit, r.err);
        assertTrue(r.out.contains("\"written\":[]"), r.out);
        assertTrue(r.out.contains("\"pending\":[{"), r.out);
    }

    @Test
    void readsFromStdinWhenNoFileIsGiven(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        java.io.InputStream stdin = System.in;
        try {
            System.setIn(new java.io.ByteArrayInputStream(
                    "We decided to adopt the new approach.".getBytes(StandardCharsets.UTF_8)));
            Run r = new Run("ingest", "--corpus-id", CORPUS_ID, "--reranker-cmd", rerankerPicking("decision"), "--scope", scope.toString());
            assertEquals(0, r.exit, r.err);
            assertTrue(r.out.contains("\"type\":\"decision\""), r.out);
        } finally {
            System.setIn(stdin);
        }
    }

    @Test
    void invocationErrorsAreExitTwo(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        Path input = tmp.resolve("doc.txt");
        Files.writeString(input, "text");

        assertEquals(2, new Run("ingest", "--reranker-cmd", ALWAYS_DECLINES, "--scope", scope.toString(), input.toString()).exit,
                "missing --corpus-id");
        assertEquals(2, new Run("ingest", "--corpus-id", CORPUS_ID, "--scope", scope.toString(), input.toString()).exit,
                "missing --reranker-cmd");
        assertEquals(2, new Run("ingest", "--corpus-id", CORPUS_ID, "--reranker-cmd", ALWAYS_DECLINES,
                "--scope", tmp.resolve("missing").toString(), input.toString()).exit, "scope does not exist");
    }
}
