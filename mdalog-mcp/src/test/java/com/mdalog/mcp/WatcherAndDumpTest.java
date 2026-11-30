package com.mdalog.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** The watcher, the reload it triggers, the copy-tmp filter, and the index dump. */
class WatcherAndDumpTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    @Test
    @Timeout(60)
    void anExternalShardWriteReloadsTheGraphAndTheQueryStopsBeingStale(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        w.store().ensureLoaded();
        Object before = w.ops().call("entries.query", Map.of("subcommand", "by-id", "id", "D-42"), Optional.empty());
        assertEquals(null, before, "D-42 is not in the fixture yet");

        try (SourceWatcher watcher = new SourceWatcher(w.store(), 50)) {
            assertTrue(watcher.relevant(repo.resolve("docs/log/wf.md")));
            assertFalse(watcher.relevant(repo.resolve("docs/log/wf.md.tmp.4711")),
                    "the copy-tmp sibling of an atomic write is not a change");
            assertFalse(watcher.relevant(repo.resolve("docs/log/notes.txt")), "only .md under the shard dir");

            long reloads = w.store().reloadCount();
            // An out-of-band write: a CLI run, a git pull, a hand edit.
            Files.createDirectories(repo.resolve("docs/log"));
            Files.writeString(repo.resolve("docs/log/external-ABCDEF.md"),
                    "# Workflow external-ABCDEF — entry log\n\n"
                            + "| ID | Decision | Section | Edges |\n|----|----------|---------|-------|\n"
                            + "| D-42 | A decision written outside the server | S1 | @references(D-01) |\n");
            waitFor(() -> w.store().reloadCount() > reloads);
        }

        Object after = w.ops().call("entries.query", Map.of("subcommand", "by-id", "id", "D-42"), Optional.empty());
        assertEquals("D-42", map(after).get("id"), "the reload re-read the index rather than serving the cache");
    }

    @Test
    @Timeout(60)
    void theIndexDumpKeepsAFileForExternalReaders(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        Path index = repo.resolve("index/entries.json");
        assertFalse(Files.exists(index));

        w.store().ensureLoaded();
        assertTrue(Files.isRegularFile(index), "a reload dumps the envelope");
        String first = Files.readString(index);
        assertTrue(first.contains("\"generated_at\""), first.substring(0, Math.min(120, first.length())));
        assertTrue(first.contains("\"D-01\""));
        assertTrue(Files.list(repo.resolve("index")).noneMatch(p -> p.getFileName().toString().contains(".tmp.")),
                "the copy-tmp sibling was renamed away");

        // The timer rewrites only when generated_at moved.
        IndexDump dump = new IndexDump(w.store(), 3_600_000);
        try {
            dump.dumpOnce();
            Files.delete(index);
            dump.dumpOnce();
            assertFalse(Files.exists(index), "nothing changed, so nothing was dumped");
            w.store().reload();
            assertTrue(Files.isRegularFile(index), "the reload dumped the new envelope");
        } finally {
            dump.close();
        }
    }

    @Test
    void theWatcherWatchesExactlyTheDeclaredSourcesAndTheShardDir(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        List<Path> targets = w.store().watchTargets();
        assertEquals(List.of(
                repo.resolve("docs/sdlc-design.md"),
                repo.resolve("docs/tech-spec.md"),
                repo.resolve("docs/log.md"),
                repo.resolve("docs/log")), targets);
    }

    /**
     * A reload writes the index only when the fold produced something different. A first load over
     * a current index leaves the file untouched; a reload that folded a new row writes it at once.
     */
    @Test
    @Timeout(60)
    void aLazyFirstLoadOverACurrentIndexWritesNothing(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Path index = repo.resolve("index/entries.json");
        Fixture.wiring(repo).store().ensureLoaded();
        assertTrue(Files.isRegularFile(index), "the first load over a repo with no index writes one");
        String written = Files.readString(index);
        var stamp = Files.getLastModifiedTime(index);

        // A fresh server over the same repo: the first entries.query must not rewrite the index.
        Fixture.Wiring second = Fixture.wiring(repo);
        second.store().ensureLoaded();
        assertEquals(written, Files.readString(index), "an unchanged graph is not rewritten");
        assertEquals(stamp, Files.getLastModifiedTime(index), "not even the copy-tmp + rename happened");
        assertTrue(second.store().snapshot().isPresent());

        // A reload that folds a new row writes immediately, without waiting for the periodic dump.
        Files.createDirectories(repo.resolve("docs/log"));
        Files.writeString(repo.resolve("docs/log/g5-ABCDEF.md"),
                "# Workflow g5-ABCDEF — entry log\n\n"
                        + "| ID | Decision | Section | Edges |\n|----|----------|---------|-------|\n"
                        + "| D-55 | A row the index does not have yet | S1 | — |\n");
        second.store().reload();
        assertTrue(Files.readString(index).contains("\"D-55\""), "a changed fold is written through");
    }

    /**
     * A {@code git checkout} that removes the shard dir kills its {@link java.nio.file.WatchKey};
     * the recreated dir must be registered again.
     */
    @Test
    @Timeout(60)
    void aDeletedAndRecreatedShardDirIsWatchedAgain(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Path shardDir = repo.resolve("docs/log");
        Files.createDirectories(shardDir);
        Fixture.Wiring w = Fixture.wiring(repo);
        w.store().ensureLoaded();

        try (SourceWatcher watcher = new SourceWatcher(w.store(), 50)) {
            assertTrue(watcher.liveWatches().contains(shardDir), "the shard dir is watched at arming");

            // The checkout: docs/log and everything under it goes away.
            try (var walk = Files.walk(shardDir)) {
                for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(p);
                }
            }
            waitFor(() -> !watcher.liveWatches().contains(shardDir));

            // ... and comes back, as a checkout of another branch would bring it back.
            Files.createDirectories(shardDir);
            waitFor(() -> watcher.liveWatches().contains(shardDir));

            Files.writeString(shardDir.resolve("after-checkout-ABCDEF.md"),
                    "# Workflow after-checkout-ABCDEF — entry log\n\n"
                            + "| ID | Decision | Section | Edges |\n|----|----------|---------|-------|\n"
                            + "| D-77 | Written after the shard dir came back | S1 | — |\n");
            waitFor(() -> byId(w, "D-77") != null);
            assertEquals("D-77", map(byId(w, "D-77")).get("id"), "the watcher saw the write into the recreated dir");
        }
    }

    /** OVERFLOW means the kernel dropped events, so it counts as a change. */
    @Test
    void anOverflowCountsAsAChange(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        try (SourceWatcher watcher = new SourceWatcher(w.store(), 50)) {
            WatchEvent<Object> overflow = new WatchEvent<>() {
                @Override
                public Kind<Object> kind() {
                    return StandardWatchEventKinds.OVERFLOW;
                }

                @Override
                public int count() {
                    return 1;
                }

                @Override
                public Object context() {
                    return null;
                }
            };
            assertTrue(watcher.drainEvents(repo.resolve("docs"), List.of(overflow)),
                    "dropped events must trigger a reload");
            assertFalse(watcher.drainEvents(repo.resolve("docs"), List.of()), "no events, no reload");
        }
    }

    private static Object byId(Fixture.Wiring w, String id) {
        return w.ops().call("entries.query", Map.of("subcommand", "by-id", "id", id), Optional.empty());
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 400; i++) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("condition never became true");
    }
}
