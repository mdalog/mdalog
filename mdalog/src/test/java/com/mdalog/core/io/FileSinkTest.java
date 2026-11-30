package com.mdalog.core.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileSinkTest {

    @Test
    void appendRowStagesACopyAddsTheDefensiveNewlineAndLeavesNoTmp(@TempDir Path tmp) throws Exception {
        FileSink sink = new FileSink(tmp);
        sink.appendRow("docs/log/wf.md", "| D-01 | one | s |");
        assertEquals("| D-01 | one | s |\n", Files.readString(tmp.resolve("docs/log/wf.md")));
        Files.writeString(tmp.resolve("docs/log/wf.md"), "header without newline");
        sink.appendRow("docs/log/wf.md", "| D-02 | two | s |");
        assertEquals("header without newline\n| D-02 | two | s |\n", Files.readString(tmp.resolve("docs/log/wf.md")));
        try (Stream<Path> s = Files.list(tmp.resolve("docs/log"))) {
            assertEquals(1, s.count(), "no .tmp.<pid> left behind");
        }
    }

    @Test
    void appendRowsStagesTheWholeBundleAndRenamesOnce(@TempDir Path tmp) throws Exception {
        FileSink sink = new FileSink(tmp);
        sink.appendRow("docs/log/wf.md", "| D-01 | one | s |");
        sink.appendRows("docs/log/wf.md", java.util.List.of("| D-02 | two | s |", "| D-03 | three | s |"));
        assertEquals("| D-01 | one | s |\n| D-02 | two | s |\n| D-03 | three | s |\n",
                Files.readString(tmp.resolve("docs/log/wf.md")));
        try (Stream<Path> s = Files.list(tmp.resolve("docs/log"))) {
            assertEquals(1, s.count(), "no .tmp.<pid> left behind");
        }
        sink.appendRows("docs/log/empty.md", java.util.List.of());
        assertEquals("", Files.readString(tmp.resolve("docs/log/empty.md")));
    }

    @Test
    void sizeMarksAndTruncateRestoresThePreWriteBytes(@TempDir Path tmp) throws Exception {
        FileSink sink = new FileSink(tmp);
        assertEquals(0, sink.size("docs/log/wf.md"), "an absent file marks as zero bytes");
        sink.appendRow("docs/log/wf.md", "| D-01 | one | s |");
        long mark = sink.size("docs/log/wf.md");
        sink.appendRows("docs/log/wf.md", java.util.List.of("| D-02 | two | s |", "| D-03 | three | s |"));
        assertTrue(sink.size("docs/log/wf.md") > mark);
        sink.truncate("docs/log/wf.md", mark);
        assertEquals("| D-01 | one | s |\n", Files.readString(tmp.resolve("docs/log/wf.md")));
        // A no-op when the file is already that short, and when the file does not exist.
        sink.truncate("docs/log/wf.md", mark);
        assertEquals(mark, sink.size("docs/log/wf.md"));
        sink.truncate("never-existed", 0);
        assertFalse(sink.exists("never-existed"));
        sink.truncate("docs/log/wf.md", 0);
        assertEquals(0, sink.size("docs/log/wf.md"));
        try (Stream<Path> s = Files.list(tmp.resolve("docs/log"))) {
            assertEquals(1, s.count(), "no .rollback.<pid> left behind");
        }
    }

    @Test
    void appendLineWriteReadDeleteAndAbsolute(@TempDir Path tmp) throws Exception {
        FileSink sink = new FileSink(tmp);
        sink.appendLine(".workflow/w/events.jsonl", "{\"a\":1}");
        sink.appendLine(".workflow/w/events.jsonl", "{\"b\":2}");
        assertEquals(Optional.of("{\"a\":1}\n{\"b\":2}\n"), sink.read(".workflow/w/events.jsonl"));
        sink.write(".workflow/w/last_ulid.txt", "01M23SBTSBYGTJN2WEEPWFP6GV");
        assertEquals("01M23SBTSBYGTJN2WEEPWFP6GV", Files.readString(tmp.resolve(".workflow/w/last_ulid.txt")));
        sink.write(".workflow/w/last_ulid.txt", "01M23SBTSBYGTJN2WEEPWFP6GW");
        assertEquals(Optional.of("01M23SBTSBYGTJN2WEEPWFP6GW"), sink.read(".workflow/w/last_ulid.txt"));
        assertTrue(sink.exists(".workflow/w"));
        assertEquals(Optional.empty(), sink.read("nope"));
        sink.delete(".workflow/w/last_ulid.txt");
        sink.delete("never-existed");
        assertFalse(sink.exists(".workflow/w/last_ulid.txt"));
        assertEquals(tmp.toAbsolutePath().normalize().resolve("docs/log/x.md").toString(), sink.absolute("docs/log/x.md"));
        Path abs = tmp.resolve("elsewhere/wf");
        assertEquals(abs.toString(), sink.absolute(abs.toString()), "an absolute --workflow-dir passes through");
        sink.mkdirs(abs.toString());
        assertTrue(Files.isDirectory(abs));
    }
}
