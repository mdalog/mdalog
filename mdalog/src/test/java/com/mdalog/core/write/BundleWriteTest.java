package com.mdalog.core.write;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.identity.Sha256Identity;
import com.mdalog.core.identity.SidecarSequence;
import com.mdalog.core.inputs.IdentitySidecar;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.io.FileSink;
import com.mdalog.core.io.Sink;
import com.mdalog.core.mint.NumberMinter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A bundle write over a real directory: every id computed before the first emit (so a spec may
 * reference a sibling in either direction), the rows appended in one atomic append, and a failure
 * midway truncating the shard, the journal and the identity sidecar back to their prior bytes.
 */
class BundleWriteTest {

    static final GraphDef SDLC = GraphRegistry.sdlcFallback();
    static final String WF = "bundle-wf-ABCDEF";
    static final Instant T0 = Instant.parse("2026-09-10T12:00:00.123Z");
    static final NumberMinter NO_MINT = (g, l) -> {
        throw new AssertionError("an address-keyed graph never mints");
    };

    static final String SHARD = "docs/log/" + WF + ".md";
    static final String SIDECAR = IdentitySidecar.dir() + "/" + WF + ".jsonl";
    static final String JOURNAL = ".workflow/" + WF + "/workflow-events.jsonl";

    private static EntryWriter writer(Path repo, Sink sink) {
        return new EntryWriter(new FileCorpus(repo), sink, new Sha256Identity(),
                new SidecarSequence(new FileCorpus(repo)), NO_MINT,
                new Ulids(Clock.fixed(T0, ZoneOffset.UTC), new Random(7)),
                Clock.fixed(T0, ZoneOffset.UTC), Optional.empty());
    }

    private static AddRequest spec(String type, String content, String relationships) {
        return new AddRequest(type, content, "S1", relationships, WF, Optional.empty(), "", "", "", "", false, false);
    }

    /** `#N` resolves in both directions: A cites B while B cites A. */
    @Test
    void mutualSiblingReferencesResolveBecauseEveryAddressIsKnownBeforeTheFirstRow(@TempDir Path repo) throws Exception {
        FileSink sink = new FileSink(repo);
        List<AddRequest> specs = List.of(
                spec("decision", "The first bundled decision", "references:#2"),
                spec("finding", "The finding it leans on", "derived-from:#1"));
        List<EntryWriter.Result> results = writer(repo, sink).writeBundle(SDLC, false, specs, () -> { },
                ids -> List.of(
                        spec("decision", "The first bundled decision", "references:" + ids.get(1)),
                        spec("finding", "The finding it leans on", "derived-from:" + ids.get(0))));

        assertEquals(2, results.size());
        String first = results.get(0).id();
        String second = results.get(1).id();
        assertNotEquals(first, second, "two rows, two sequences, two addresses");
        String shard = Files.readString(repo.resolve(SHARD));
        assertTrue(shard.contains("| " + first + " | The first bundled decision | S1 | @references(" + second + ") |"), shard);
        assertTrue(shard.contains("| " + second + " | The finding it leans on | S1 | @derived-from(" + first + ") |"), shard);
        // One sequence lookup for the bundle, +i per slot: two sidecar records at consecutive sequences.
        List<String> sidecar = Files.readAllLines(repo.resolve(SIDECAR));
        assertEquals(2, sidecar.size());
        assertTrue(sidecar.get(0).contains("\"seq\":1"), sidecar.get(0));
        assertTrue(sidecar.get(1).contains("\"seq\":2"), sidecar.get(1));
        // Genesis + one event per row, chained.
        assertEquals(3, Files.readAllLines(repo.resolve(JOURNAL)).size());
    }

    /** The rows are one append: no reader can observe a bundle half-landed. */
    @Test
    void theWholeBundleIsOneAtomicAppend(@TempDir Path repo) {
        CountingSink sink = new CountingSink(new FileSink(repo));
        writer(repo, sink).writeBundle(SDLC, false,
                List.of(spec("decision", "one", ""), spec("finding", "two", ""), spec("thesis", "three", "")),
                () -> { }, ids -> List.of(spec("decision", "one", ""), spec("finding", "two", ""),
                        spec("thesis", "three", "")));
        assertEquals(List.of("appendRows:" + SHARD), sink.rowWrites, "one staged copy and one rename for three rows");
    }

    /** The rollback: every appended file back to the byte it stood at. */
    @Test
    void anInfrastructureFailureMidBundleTruncatesAllThreeFilesBack(@TempDir Path repo) throws Exception {
        FileSink real = new FileSink(repo);
        // A prior bundle, so the rollback has non-zero bytes to restore rather than empty files.
        writer(repo, real).writeBundle(SDLC, false, List.of(spec("decision", "an earlier decision", "")),
                () -> { }, ids -> List.of(spec("decision", "an earlier decision", "")));
        long shardBefore = real.size(SHARD);
        long sidecarBefore = real.size(SIDECAR);
        long journalBefore = real.size(JOURNAL);
        String shardText = Files.readString(repo.resolve(SHARD));

        // The disk gives out between the first row's identity record and the second's.
        FailAfter failing = new FailAfter(real, SIDECAR, 1);
        List<AddRequest> specs = List.of(spec("decision", "the first of a doomed bundle", ""),
                spec("finding", "the second of a doomed bundle", ""));
        assertThrows(IllegalStateException.class, () -> writer(repo, failing)
                .writeBundle(SDLC, false, specs, () -> { }, ids -> specs));

        assertEquals(shardBefore, real.size(SHARD), "the shard is back to its pre-bundle bytes");
        assertEquals(sidecarBefore, real.size(SIDECAR), "the identity sidecar is back to its pre-bundle bytes");
        assertEquals(journalBefore, real.size(JOURNAL), "the event journal is back to its pre-bundle bytes");
        assertEquals(shardText, Files.readString(repo.resolve(SHARD)), "and to the same bytes, not merely the same count");
        try (var intents = Files.list(repo.resolve(".workflow/" + WF + "/intents"))) {
            assertEquals(0, intents.count(), "no intent is left for a recovery sweep to replay");
        }
        // The sequence is free again: the next write re-uses it rather than skipping it.
        List<EntryWriter.Result> after = writer(repo, real).writeBundle(SDLC, false,
                List.of(spec("decision", "the bundle that does land", "")), () -> { },
                ids -> List.of(spec("decision", "the bundle that does land", "")));
        assertEquals(2, Files.readAllLines(repo.resolve(SIDECAR)).size());
        assertTrue(Files.readString(repo.resolve(SIDECAR)).contains("\"seq\":2"));
        assertTrue(Files.readString(repo.resolve(SHARD)).contains(after.get(0).id()));
    }

    /** A single write unwinds the same way: a failed sidecar append never leaves the row behind. */
    @Test
    void aFailedIdentityRecordRollsTheSingleRowBack(@TempDir Path repo) throws Exception {
        FileSink real = new FileSink(repo);
        FailAfter failing = new FailAfter(real, SIDECAR, 0);
        WriteException e = assertThrows(WriteException.class, () -> writer(repo, failing)
                .write(SDLC, false, spec("decision", "a row whose identity cannot be recorded", "")));
        assertTrue(String.join(" ", e.stderrLines()).contains("rolled back"), String.valueOf(e.stderrLines()));
        // The shard keeps only the header seeded before the mutex; the row is gone.
        assertEquals(MarkdownRow.shardHeader(WF), Files.readString(repo.resolve(SHARD)));
        assertEquals(0, real.size(JOURNAL));
        assertEquals(0, real.size(SIDECAR));
    }

    /** Records which path took a multi-row append, and how often. */
    static class CountingSink implements Sink {
        private final Sink delegate;
        final List<String> rowWrites = new ArrayList<>();

        CountingSink(Sink delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean exists(String path) {
            return delegate.exists(path);
        }

        @Override
        public Optional<String> read(String path) {
            return delegate.read(path);
        }

        @Override
        public void mkdirs(String dir) {
            delegate.mkdirs(dir);
        }

        @Override
        public void write(String path, String content) {
            delegate.write(path, content);
        }

        @Override
        public void appendLine(String path, String line) {
            delegate.appendLine(path, line);
        }

        @Override
        public void appendRow(String path, String row) {
            rowWrites.add("appendRow:" + path);
            delegate.appendRow(path, row);
        }

        @Override
        public void appendRows(String path, List<String> rows) {
            rowWrites.add("appendRows:" + path);
            delegate.appendRows(path, rows);
        }

        @Override
        public long size(String path) {
            return delegate.size(path);
        }

        @Override
        public void truncate(String path, long bytes) {
            delegate.truncate(path, bytes);
        }

        @Override
        public void delete(String path) {
            delegate.delete(path);
        }

        @Override
        public String absolute(String path) {
            return delegate.absolute(path);
        }
    }

    /** A sink whose {@code appendLine} to one path gives out after {@code allowed} calls. */
    static final class FailAfter extends CountingSink {
        private final String path;
        private int allowed;

        FailAfter(Sink delegate, String path, int allowed) {
            super(delegate);
            this.path = path;
            this.allowed = allowed;
        }

        @Override
        public void appendLine(String p, String line) {
            if (p.equals(path) && allowed-- <= 0) {
                throw new IllegalStateException("no space left on device: " + p);
            }
            super.appendLine(p, line);
        }
    }
}
