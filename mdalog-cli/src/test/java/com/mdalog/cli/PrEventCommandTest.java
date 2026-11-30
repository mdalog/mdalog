package com.mdalog.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code mdalog pr-event} through the real command tree, with no reranker anywhere in reach. */
class PrEventCommandTest {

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
    void writesThroughTheDeterministicPathWithNoRerankerInvolved(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);

        Run r = new Run("pr-event", "--type", "decision", "--content", "the PR landed the fix",
                "--reference", "D-01", "--source-revision", "abc123", "--scope", scope.toString());

        assertEquals(0, r.exit, r.err);
        assertTrue(r.out.contains("\"status\":\"written\""), r.out);
        assertTrue(r.out.contains("\"anchor_entry_id\":\"D-01\""), r.out);
        assertTrue(r.out.contains("\"workflow_id\":\"prevent-d-01-"), r.out);
    }

    @Test
    void replayingTheSameReferenceAndRevisionIsANoOp(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        String[] args = {"pr-event", "--type", "decision", "--content", "the PR landed the fix",
                "--reference", "D-01", "--source-revision", "abc123", "--scope", scope.toString()};

        Run first = new Run(args);
        Run replay = new Run(args);

        assertEquals(0, first.exit, first.err);
        assertEquals(0, replay.exit, replay.err);
        assertTrue(first.out.contains("\"status\":\"written\""), first.out);
        assertTrue(replay.out.contains("\"status\":\"already_processed\""), replay.out);
    }

    @Test
    void anUndeclaredTypeIsRejectedWithExitCode2(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);

        Run r = new Run("pr-event", "--type", "not-a-real-type", "--content", "text",
                "--reference", "D-01", "--source-revision", "abc123", "--scope", scope.toString());

        assertEquals(2, r.exit, r.out);
    }

    @Test
    void aDanglingReferenceIsRejectedAsAnInvocationError(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);

        Run r = new Run("pr-event", "--type", "decision", "--content", "text",
                "--reference", "D-9999", "--source-revision", "abc123", "--scope", scope.toString());

        assertEquals(2, r.exit, r.out);
        assertTrue(r.err.contains("D-9999"), r.err);
    }

    @Test
    void missingRequiredFlagsAreInvocationErrors(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);

        assertEquals(2, new Run("pr-event", "--content", "text", "--reference", "D-01",
                "--source-revision", "abc123", "--scope", scope.toString()).exit, "missing --type");
        assertEquals(2, new Run("pr-event", "--type", "decision", "--reference", "D-01",
                "--source-revision", "abc123", "--scope", scope.toString()).exit, "missing --content");
        assertEquals(2, new Run("pr-event", "--type", "decision", "--content", "text",
                "--source-revision", "abc123", "--scope", scope.toString()).exit, "missing --reference");
        assertEquals(2, new Run("pr-event", "--type", "decision", "--content", "text",
                "--reference", "D-01", "--scope", scope.toString()).exit, "missing --source-revision");
        assertEquals(2, new Run("pr-event", "--type", "decision", "--content", "text",
                "--reference", "D-01", "--source-revision", "abc123",
                "--scope", tmp.resolve("missing").toString()).exit, "scope does not exist");
    }
}
