package com.mdalog.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.inputs.IdentitySidecar;
import com.mdalog.core.io.GitFacade;
import com.mdalog.core.io.Sink;
import com.mdalog.core.query.IndexFiles;
import com.mdalog.core.query.IndexStore;
import com.mdalog.core.store.GraphStore;
import com.mdalog.mcp.contract.EntriesContract;
import com.mdalog.mcp.ops.EntriesOps;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The server's file-access boundary. Core tests cover the build and the query surface; the server
 * also writes the index and drives the write path (shard, sidecar, journal).
 *
 * <p>Access is recorded through {@link IndexFiles}, {@link Sink} and an overridden
 * {@link GitFacade}, plus a before/after snapshot of the repo, since the write path builds its own
 * {@code FileCorpus} and {@code FileSink}.
 */
class ServerBoundaryTest {

    /** Records every index file stat'ed or read. */
    static final class ReadSpy implements IndexFiles {
        final List<Path> touched = new ArrayList<>();

        @Override
        public Optional<Stat> stat(Path file) {
            touched.add(file);
            return FILESYSTEM.stat(file);
        }

        @Override
        public byte[] read(Path file) throws IOException {
            touched.add(file);
            return FILESYSTEM.read(file);
        }
    }

    /** Records every write the store makes and performs it. */
    static final class WriteSpy implements Sink {
        final List<String> written = new ArrayList<>();
        private final Sink inner;

        WriteSpy(Path root) {
            this.inner = new com.mdalog.core.io.FileSink(root);
        }

        @Override
        public boolean exists(String path) {
            return inner.exists(path);
        }

        @Override
        public Optional<String> read(String path) {
            return inner.read(path);
        }

        @Override
        public void mkdirs(String dir) {
            written.add(dir);
            inner.mkdirs(dir);
        }

        @Override
        public void write(String path, String content) {
            written.add(path);
            inner.write(path, content);
        }

        @Override
        public void appendLine(String path, String line) {
            written.add(path);
            inner.appendLine(path, line);
        }

        @Override
        public void appendRow(String path, String row) {
            written.add(path);
            inner.appendRow(path, row);
        }

        @Override
        public void appendRows(String path, List<String> rows) {
            written.add(path);
            inner.appendRows(path, rows);
        }

        @Override
        public long size(String path) {
            return inner.size(path);
        }

        @Override
        public void truncate(String path, long bytes) {
            written.add(path);
            inner.truncate(path, bytes);
        }

        @Override
        public void delete(String path) {
            written.add(path);
            inner.delete(path);
        }

        @Override
        public String absolute(String path) {
            return inner.absolute(path);
        }
    }

    /** Records every file the fold opens or lists. */
    static final class CorpusSpy implements com.mdalog.core.io.Corpus {
        final com.mdalog.core.io.Corpus inner;
        final List<String> reads = new ArrayList<>();
        final List<String> listings = new ArrayList<>();

        CorpusSpy(Path root) {
            this.inner = new com.mdalog.core.io.FileCorpus(root);
        }

        @Override
        public boolean isFile(String relPath) {
            reads.add(relPath);
            return inner.isFile(relPath);
        }

        @Override
        public List<String> lines(String relPath) {
            reads.add(relPath);
            return inner.lines(relPath);
        }

        @Override
        public Optional<List<String>> linesAt(Path absolute) {
            reads.add(absolute.toString());
            return inner.linesAt(absolute);
        }

        @Override
        public List<String> filesIn(String relDir, String suffix) {
            listings.add(relDir);
            return inner.filesIn(relDir, suffix);
        }

        @Override
        public List<String> dirsIn(String relDir) {
            listings.add(relDir);
            return inner.dirsIn(relDir);
        }

        @Override
        public Optional<List<String>> gitTracked(String pathspec) {
            listings.add("git:" + pathspec);
            return inner.gitTracked(pathspec);
        }

        @Override
        public List<String> findNamed(String fileName) {
            listings.add("walk:" + fileName);
            return inner.findNamed(fileName);
        }
    }

    private ReadSpy reads;

    @BeforeEach
    void install() {
        reads = new ReadSpy();
        IndexFiles.install(reads);
        IndexStore.reset();
    }

    @AfterEach
    void restore() {
        IndexFiles.install(IndexFiles.FILESYSTEM);
        IndexStore.reset();
    }

    @Test
    @Timeout(120)
    void aReadOpTouchesConfigTheIndexAndTheDeclaredSourcesOnly(@TempDir Path tmp) throws Exception {
        Path repo = fixtureWithDecoys(tmp);
        List<String> gitCalls = new ArrayList<>();
        WriteSpy writes = new WriteSpy(repo);
        CorpusSpy corpus = new CorpusSpy(repo);
        GraphStore store = new GraphStore(repo, Optional.empty(), writes, () -> corpus);
        EntriesOps ops = ops(store, repo, gitCalls);

        Map<String, String> before = snapshot(repo);
        ops.call("entries.query", Map.of("subcommand", "by-id", "id", "D-01"), Optional.empty());
        ops.call("entries.fold", Map.of("root", "D-01", "depth", 1), Optional.empty());
        ops.call("entries.occurrences", Map.of("id", "D-01"), Optional.empty());
        ops.call("entries.referenced_in", Map.of("paths", List.of("docs/log.md")), Optional.empty());

        // The fold: the registry, the declared sources, the shard dir, the sidecars, .workflow.
        List<String> allowedReads = new ArrayList<>(store.graph().sources());
        allowedReads.add(store.graph().shardDir() + "/");
        allowedReads.add(IdentitySidecar.dir() + "/");
        allowedReads.add(".workflow/");
        allowedReads.add(GraphRegistry.CONFIG_FILE);
        assertTrue(corpus.reads.containsAll(store.graph().sources()), corpus.reads.toString());
        for (String read : corpus.reads) {
            assertTrue(allowedReads.stream().anyMatch(read::startsWith), "folded outside the boundary: " + read);
        }
        for (String listed : corpus.listings) {
            assertTrue(listed.equals(store.graph().shardDir()) || listed.equals(IdentitySidecar.dir())
                            || listed.equals(".workflow") || listed.startsWith("git:") || listed.startsWith("walk:"),
                    "listed outside the boundary: " + listed);
        }

        // Reads: the registry and the declared index file, nothing else.
        for (Path read : reads.touched) {
            assertTrue(read.equals(repo.resolve(GraphRegistry.CONFIG_FILE)) || read.equals(store.indexFile())
                            || read.equals(repo.resolve("index/entries.json")),
                    "index read outside the boundary: " + read);
        }
        // Writes: only the index, because the fixture had none.
        assertEquals(List.of("index/entries.json"), writes.written.stream().distinct().toList());
        // Git: only the grep-driven ops' calls.
        for (String call : gitCalls) {
            assertTrue(call.startsWith("grep ") || call.startsWith("rev-parse "), "git call outside the read set: " + call);
        }
        // Disk: only the index file appeared.
        assertEquals(List.of("index/entries.json"), changed(before, snapshot(repo)));
    }

    @Test
    @Timeout(120)
    void aWriteOpAddsOnlyTheShardTheSidecarAndItsOwnWorkflow(@TempDir Path tmp) throws Exception {
        Path repo = fixtureWithDecoys(tmp);
        List<String> gitCalls = new ArrayList<>();
        GraphStore store = new GraphStore(repo, Optional.empty(), new WriteSpy(repo));
        EntriesOps ops = ops(store, repo, gitCalls);
        store.ensureLoaded();

        String workflow = "boundary-wf-ABCDEF";
        Map<String, String> before = snapshot(repo);
        ops.call("entries.add", Map.of("type", "decision", "content", "A decision written by the server",
                "section", "S1", "workflow_id", workflow), Optional.empty());

        List<String> allowed = List.of("docs/log/", IdentitySidecar.dir() + "/", ".workflow/" + workflow + "/",
                "index/");
        List<String> touched = changed(before, snapshot(repo));
        assertFalse(touched.isEmpty(), "the write did happen");
        for (String path : touched) {
            assertTrue(allowed.stream().anyMatch(path::startsWith), "written outside the boundary: " + path);
        }
        assertTrue(touched.contains("docs/log/" + workflow + ".md"), touched.toString());
        assertTrue(touched.stream().anyMatch(p -> p.startsWith(".workflow/" + workflow + "/")), touched.toString());
        for (String call : gitCalls) {
            assertTrue(call.startsWith("grep ") || call.startsWith("rev-parse "), "git call outside the read set: " + call);
        }
    }

    private EntriesOps ops(GraphStore store, Path repo, List<String> gitCalls) {
        McpProperties properties = new McpProperties();
        properties.setRepoRoot(repo);
        properties.setAskTimeoutMs(2_000);
        return new EntriesOps(store, EntriesContract.pinned(), new WriteQueue(), new IdempotencyCache(),
                new AskRequestSender(m -> { }), properties, m -> { },
                root -> new GitFacade(root) {
                    @Override
                    protected Exec exec(String... args) {
                        gitCalls.add(String.join(" ", args));
                        return super.exec(args);
                    }
                },
                () -> UUID.randomUUID().toString());
    }

    /** The fixture repo plus files no op may open. */
    private static Path fixtureWithDecoys(Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Files.writeString(repo.resolve("secrets.env"), "TOKEN=hunter2\n");
        Files.createDirectories(repo.resolve("docs/private"));
        Files.writeString(repo.resolve("docs/private/notes.md"), "| D-99 | not a declared source | S1 | |\n");
        return repo;
    }

    /** Every file under the repo except {@code .git}, by relative path, with a content digest. */
    private static Map<String, String> snapshot(Path repo) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        try (var walk = Files.walk(repo)) {
            for (Path p : walk.toList()) {
                String rel = repo.relativize(p).toString();
                if (rel.isEmpty() || rel.equals(".git") || rel.startsWith(".git/") || !Files.isRegularFile(p)) {
                    continue;
                }
                out.put(rel, digest(Files.readAllBytes(p)));
            }
        }
        return out;
    }

    /** Relative paths added or changed between two snapshots, sorted. */
    private static List<String> changed(Map<String, String> before, Map<String, String> after) {
        TreeSet<String> out = new TreeSet<>();
        after.forEach((path, hash) -> {
            if (!hash.equals(before.get(path))) {
                out.add(path);
            }
        });
        before.keySet().forEach(path -> {
            if (!after.containsKey(path)) {
                out.add(path);
            }
        });
        return List.copyOf(out);
    }

    private static String digest(byte[] bytes) {
        try {
            return new java.math.BigInteger(1, MessageDigest.getInstance("SHA-256").digest(bytes)).toString(16);
        } catch (java.security.NoSuchAlgorithmException e) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }
}
