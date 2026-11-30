package com.mdalog.core.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The one place that shells out to git: bounded reads and kept exit codes.
 *
 * <p>Git's output is drained on another thread against a cap while the parent waits with a
 * timeout, which must hold for output far past the 64 KiB pipe buffer. {@code grepLinesExtended}
 * keeps git's exit code: 1 is "no match", anything else is a failure the caller must not read as
 * "no references".
 */
class GitFacadeTest {

    /** Comfortably past the pipe buffer, so the drain is doing real work. */
    private static final int LINES = 40_000;

    @Test
    @Timeout(120)
    void aGrepFarLargerThanThePipeBufferComesBackWhole(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp, LINES);
        List<String> hits = new GitFacade(repo).grepLinesFixed("D-01");
        assertEquals(LINES, hits.size(), "every matching line was drained, none lost to a full pipe");
        assertTrue(hits.get(0).startsWith("big.md:1:"), hits.get(0));
    }

    @Test
    @Timeout(120)
    void exitCodesAreKept(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp, 10);
        GitFacade git = new GitFacade(repo);

        // Exit 0: the hits.
        assertFalse(git.grepLinesExtended(Optional.empty(), "D-[0-9]+", List.of("big.md")).isEmpty());
        // Exit 1: no match, which is an answer and not a failure.
        assertEquals(List.of(), git.grepLinesExtended(Optional.empty(), "ZZZZ-[0-9]+", List.of("big.md")));
        // Exit 128: a ref git cannot read. It must surface as a failure, not as an empty list.
        GitFacade.GitReadException e = assertThrows(GitFacade.GitReadException.class,
                () -> git.grepLinesExtended(Optional.of("no-such-ref"), "D-[0-9]+", List.of("big.md")));
        assertEquals(128, e.exitCode());
        assertTrue(e.getMessage().contains("failed with exit 128"), e.getMessage());
        // A ref that exists reads fine, and refExists says which is which.
        assertTrue(git.refExists("HEAD"));
        assertFalse(git.refExists("no-such-ref"));
        assertFalse(git.grepLinesExtended(Optional.of("HEAD"), "D-[0-9]+", List.of("big.md")).isEmpty());

        // The run-based reads have a different contract: a non-zero exit is "no answer", not an error.
        assertEquals(List.of(), git.grepLinesFixed("nothing-matches-this"));
        assertTrue(git.commonDir().isPresent());
    }

    private static Path repo(Path tmp, int lines) throws Exception {
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < lines; i++) {
            big.append("| D-01 | a line long enough to matter, number ").append(i).append(" | S1 | — |\n");
        }
        Files.writeString(tmp.resolve("big.md"), big.toString());
        git(tmp, "init", "-q");
        git(tmp, "config", "user.email", "fixture@example.invalid");
        git(tmp, "config", "user.name", "fixture");
        git(tmp, "add", "-A");
        git(tmp, "commit", "-q", "-m", "fixture");
        return tmp;
    }

    private static void git(Path dir, String... args) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).directory(dir.toFile())
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        if (!p.waitFor(60, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IllegalStateException("git " + String.join(" ", args) + " timed out");
        }
        if (p.exitValue() != 0) {
            throw new IllegalStateException("git " + String.join(" ", args) + " exited " + p.exitValue());
        }
    }
}
