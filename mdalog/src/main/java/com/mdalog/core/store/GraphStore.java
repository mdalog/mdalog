package com.mdalog.core.store;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.index.IndexBuilder;
import com.mdalog.core.index.IndexEnvelope;
import com.mdalog.core.index.IndexWriter;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.io.FileSink;
import com.mdalog.core.io.Json;
import com.mdalog.core.io.Sink;
import com.mdalog.core.query.EntryGraph;
import com.mdalog.core.query.IndexStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * The MCP server's in-memory copy of one graph. The first load happens on the first read; reloads
 * run one at a time, and a failed reload is logged without affecting the next one.
 *
 * <p>Queries read the declared index file, so a reload writes the folded envelope there and then
 * resets the query parse cache. That cache is keyed by path, mtime and size, which a rewrite within
 * the filesystem's timestamp resolution may not change.
 */
public class GraphStore {

    private final Path repoRoot;
    private final Optional<String> graphId;
    private final Sink sink;
    /** How the fold opens files; the boundary test swaps in a recording corpus. */
    private final Supplier<Corpus> corpusFactory;
    /** Fair, so reloads run in call order. */
    private final ReentrantLock reloadLock = new ReentrantLock(true);
    private final AtomicReference<IndexEnvelope> snapshot = new AtomicReference<>();
    private final AtomicReference<GraphDef> graph = new AtomicReference<>();
    private volatile long reloads;

    public GraphStore(Path repoRoot, Optional<String> graphId) {
        this(repoRoot, graphId, new FileSink(repoRoot));
    }

    public GraphStore(Path repoRoot, Optional<String> graphId, Sink sink) {
        this(repoRoot, graphId, sink, null);
    }

    public GraphStore(Path repoRoot, Optional<String> graphId, Sink sink, Supplier<Corpus> corpusFactory) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
        this.graphId = graphId.filter(s -> !s.isEmpty());
        this.sink = sink;
        Path root = this.repoRoot;
        this.corpusFactory = corpusFactory == null ? () -> new FileCorpus(root) : corpusFactory;
    }

    public Path repoRoot() {
        return repoRoot;
    }

    /** The resolved graph definition (registry or built-in fallback), read once per reload. */
    public GraphDef graph() {
        GraphDef g = graph.get();
        if (g == null) {
            g = GraphRegistry.load(corpusFactory.get()).resolve(graphId);
            graph.set(g);
        }
        return g;
    }

    /** The graph's declared index file, absolute: what queries read and {@link #dump()} writes. */
    public Path indexFile() {
        return repoRoot.resolve(graph().index());
    }

    /** The declared sources plus the shard dir, absolute: what the watcher watches. */
    public List<Path> watchTargets() {
        GraphDef g = graph();
        List<Path> out = new java.util.ArrayList<>();
        for (String s : g.sources()) {
            out.add(repoRoot.resolve(s));
        }
        out.add(repoRoot.resolve(g.shardDir()));
        return List.copyOf(out);
    }

    /** Completed reloads. Tests wait on it; nothing else reads it. */
    public long reloadCount() {
        return reloads;
    }

    public Optional<IndexEnvelope> snapshot() {
        return Optional.ofNullable(snapshot.get());
    }

    /** Loads on first call; cheap afterwards. */
    public void ensureLoaded() {
        if (snapshot.get() == null) {
            reload();
        }
    }

    /**
     * Folds the sources and shards, writes the index file and resets the query parse cache. On
     * failure it logs, keeps the previous snapshot, and the next event retries.
     */
    public void reload() {
        reloadLock.lock();
        try {
            Corpus corpus = corpusFactory.get();
            GraphDef def = GraphRegistry.load(corpus).resolve(graphId);
            graph.set(def);
            IndexBuilder.Result result = IndexBuilder.build(def, corpus, Instant.now());
            snapshot.set(result.envelope());
            dump();
            IndexStore.reset();
        } catch (RuntimeException e) {
            System.err.println("[entry-store] reload failed: " + e);
        } finally {
            reloads++;
            reloadLock.unlock();
        }
    }

    /**
     * Writes the current envelope to the index file through the {@link Sink} (tmp and rename). The
     * tmp file is {@code <name>.tmp.<pid>}, which the watcher ignores.
     *
     * <p>The write is skipped when only {@code generated_at} would change, so a read over a current
     * index does not rewrite the repo.
     */
    public void dump() {
        IndexEnvelope env = snapshot.get();
        if (env == null) {
            return;
        }
        reloadLock.lock();
        try {
            Map<String, Object> tree = IndexWriter.toTree(env);
            if (matchesFileApartFromTheStamp(tree)) {
                return;
            }
            sink.write(graph().index(), Json.pretty(tree));
        } catch (RuntimeException e) {
            System.err.println("[entry-store] index dump failed: " + e);
        } finally {
            reloadLock.unlock();
        }
    }

    /**
     * True when the index file already holds this envelope apart from {@code generated_at}. A
     * missing or malformed file does not match, so the next dump repairs it.
     */
    private boolean matchesFileApartFromTheStamp(Map<String, Object> tree) {
        Path file = indexFile();
        if (!Files.isRegularFile(file)) {
            return false;
        }
        try {
            Object parsed = Json.parse(file);
            if (!(parsed instanceof Map<?, ?> onDisk)) {
                return false;
            }
            return withoutStamp(onDisk).equals(withoutStamp(tree));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static Map<Object, Object> withoutStamp(Map<?, ?> tree) {
        Map<Object, Object> copy = new LinkedHashMap<>(tree);
        copy.remove("generated_at");
        return copy;
    }

    /**
     * The {@link EntryGraph} over the index file, for operations that walk the graph in memory.
     */
    public EntryGraph entryGraph() {
        ensureLoaded();
        return IndexStore.load(indexFile());
    }
}
