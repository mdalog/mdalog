package com.mdalog.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.mcp.ops.EntriesOpException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * A line break in {@code section} could append forged rows (and edges such as {@code @supersedes})
 * to the shard, so both {@code entries.add} and {@code entries.commit_bundle} refuse it.
 */
class RowInjectionTest {

    private static final String FORGED =
            "S1\n| D-99 | a decision nobody made | S1 | @supersedes(D-01) |";

    @Test
    @Timeout(120)
    void aSectionCannotAppendAForgedRowThroughEntriesAdd(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        Path shard = repo.resolve("docs/log/" + Fixture.WORKFLOW + ".md");

        EntriesOpException e = assertThrows(EntriesOpException.class, () -> w.ops().call("entries.add",
                Map.of("type", "decision", "content", "An honest row", "section", FORGED,
                        "workflow_id", Fixture.WORKFLOW), Optional.empty()));
        // The code depends on which preflight catches it first.
        assertTrue(List.of("invalid_args", "write_failed").contains(e.code()), e.code());
        assertTrue(e.getMessage().contains("--section must not contain newlines"), e.getMessage());
        assertFalse(Files.exists(shard), "nothing was appended, so the shard was never created");

        // In a bundle spec it fails the preflight before any row is written.
        EntriesOpException bundle = assertThrows(EntriesOpException.class, () -> w.ops().call("entries.commit_bundle",
                Map.of("workflow_id", Fixture.WORKFLOW, "entries", List.of(
                        Map.of("type", "decision", "content", "An honest row", "section", "S1"),
                        Map.of("type", "decision", "content", "Another row", "section", FORGED))),
                Optional.empty()));
        assertTrue(bundle.getMessage().contains("--section must not contain newlines"), bundle.getMessage());
        assertFalse(Files.exists(shard), "the bundle is atomic: not even the first, honest row landed");

        // A carriage return counts as a line break too.
        assertThrows(EntriesOpException.class, () -> w.ops().call("entries.add",
                Map.of("type", "decision", "content", "An honest row", "section", "S1\r| D-99 | forged | S1 | |",
                        "workflow_id", Fixture.WORKFLOW), Optional.empty()));

        // A valid write still works and adds one row.
        w.ops().call("entries.add", Map.of("type", "decision", "content", "An honest row",
                "section", "S1", "workflow_id", Fixture.WORKFLOW), Optional.empty());
        String written = Files.readString(shard);
        assertEquals(1, written.lines().filter(l -> l.startsWith("| entry_") || l.startsWith("| D-")).count(),
                written);
        assertFalse(written.contains("D-99"), written);
        assertFalse(written.contains("@supersedes"), written);
    }
}
