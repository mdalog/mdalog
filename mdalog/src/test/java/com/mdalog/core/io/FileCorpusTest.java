package com.mdalog.core.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileCorpusTest {

    @Test
    void splitLinesKeepsCarriageReturnsAndDropsOnlyTheFinalTerminator() {
        assertEquals(List.of("a\r", "b"), FileCorpus.splitLines("a\r\nb\n"));
        assertEquals(List.of("a", "", "b"), FileCorpus.splitLines("a\n\nb"));
        assertEquals(List.of(""), FileCorpus.splitLines("\n"));
        assertEquals(List.of(), FileCorpus.splitLines(""));
    }

    @Test
    void invalidUtf8DecodesToReplacementCharacter(@TempDir Path tmp) throws Exception {
        Path f = tmp.resolve("docs/log.md");
        Files.createDirectories(f.getParent());
        Files.write(f, new byte[] {'|', ' ', (byte) 0xff, 'x', '\n'});
        assertEquals(List.of("| �x"), new FileCorpus(tmp).lines("docs/log.md"));
        assertEquals(Optional.of(List.of("| �x")), new FileCorpus(tmp).linesAt(f));
        assertEquals(Optional.empty(), new FileCorpus(tmp).linesAt(tmp.resolve("missing.json")));
        assertEquals("ok", FileCorpus.decode("ok".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void listingsAreCOrderedAndSkipDotfiles(@TempDir Path tmp) throws Exception {
        Path log = tmp.resolve("docs/log");
        Files.createDirectories(log);
        for (String n : List.of("_alpha.md", "Beta.md", "9gamma.md", ".hidden.md", "notes.txt")) {
            Files.writeString(log.resolve(n), "");
        }
        Files.createDirectories(log.resolve("sub.md"));
        FileCorpus c = new FileCorpus(tmp);
        assertEquals(List.of("docs/log/9gamma.md", "docs/log/Beta.md", "docs/log/_alpha.md"), c.markdownIn("docs/log"));
        assertEquals(List.of(), c.markdownIn("docs/nope"));
        assertEquals(List.of("sub.md"), c.dirsIn("docs/log"));
    }

    @Test
    void findNamedSkipsDotDirsNodeModulesAndTarget(@TempDir Path tmp) throws Exception {
        for (String d : List.of(".workflow/w1", "tests/fx", ".git/x", "node_modules/p", "target/y")) {
            Files.createDirectories(tmp.resolve(d));
            Files.writeString(tmp.resolve(d).resolve("workflow-events.jsonl"), "");
        }
        assertEquals(List.of("tests/fx/workflow-events.jsonl"), new FileCorpus(tmp).findNamed("workflow-events.jsonl"));
    }

    @Test
    void gitTrackedListsTrackedFilesInsideAWorkTreeAndIsEmptyOutside(@TempDir Path tmp) throws Exception {
        Path repo = tmp.resolve("repo");
        Files.createDirectories(repo.resolve(".workflow/w1"));
        Files.writeString(repo.resolve(".workflow/w1/workflow-events.jsonl"), "{}\n");
        Files.writeString(repo.resolve(".workflow/w1/untracked.jsonl"), "{}\n");
        assertEquals(0, git(repo, "init", "-q"));
        assertEquals(0, git(repo, "add", ".workflow/w1/workflow-events.jsonl"));
        FileCorpus inside = new FileCorpus(repo);
        assertEquals(Optional.of(List.of(".workflow/w1/workflow-events.jsonl")), inside.gitTracked("*workflow-events.jsonl"));
        assertEquals(Optional.of(List.of()), inside.gitTracked("*untracked-name.jsonl"));

        // Outside any work tree: empty Optional, so callers fall back to the glob walk. A tmp dir
        // can itself sit inside a work tree on some runners, so the assertion is conditional.
        Path outside = tmp.resolve("plain");
        Files.createDirectories(outside);
        if (git(outside, "rev-parse", "--is-inside-work-tree") != 0) {
            assertEquals(Optional.empty(), new FileCorpus(outside).gitTracked("*workflow-events.jsonl"));
        }
        assertFalse(new FileCorpus(outside).isFile("nope"));
        assertTrue(new FileCorpus(repo).isFile(".workflow/w1/untracked.jsonl"));
    }

    private static int git(Path dir, String... args) throws Exception {
        String[] cmd = new String[args.length + 1];
        cmd[0] = "git";
        System.arraycopy(args, 0, cmd, 1, args.length);
        Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        return p.waitFor();
    }
}
