package com.mdalog.core.fold;

import com.mdalog.core.config.ConfigException;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.grammar.Grammar;
import com.mdalog.core.grammar.NearMiss;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.model.Entry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Source resolution and the per-line scan: the graph's declared sources that exist on disk, in
 * declaration order, then every {@code *.md} in the shard dir (C-sorted, minus any file already
 * listed as a source). A missing declared source is skipped with a warning; no source at all is
 * an invocation error.
 */
public final class Extractor {

    /** Everything one scan read, in order: what {@code source_files} reports and what the fold consumes. */
    public record Scan(List<String> sourceFiles, List<Entry> raw, List<NearMiss> nearMisses, List<String> warnings) {
    }

    private Extractor() {
    }

    public static List<String> resolveSources(GraphDef graph, Corpus corpus, List<String> warnings) {
        List<String> existing = new ArrayList<>();
        for (String s : graph.sources()) {
            if (corpus.isFile(s)) {
                existing.add(s);
            } else {
                warnings.add("source file missing, skipping: " + s);
            }
        }
        List<String> shards = new ArrayList<>();
        for (String shard : corpus.markdownIn(graph.shardDir())) {
            if (!existing.contains(shard)) {
                shards.add(shard);
            }
        }
        if (existing.isEmpty() && shards.isEmpty()) {
            Map<String, Object> details = new LinkedHashMap<>();
            corpus.scopeRoot().ifPresent(r -> details.put("scope", r.toString()));
            details.put("configured", List.copyOf(graph.sources()));
            throw new ConfigException("no source files found", details,
                    "no source files found for graph " + graph.id() + " (configured: " + graph.sources() + ")");
        }
        List<String> all = new ArrayList<>(existing);
        all.addAll(shards);
        return all;
    }

    /** Runs the grammar over the resolved sources; near-misses are the grammar's own verdict. */
    public static Scan scan(GraphDef graph, Corpus corpus, Grammar grammar) {
        List<String> warnings = new ArrayList<>();
        List<String> files = resolveSources(graph, corpus, warnings);
        List<Entry> raw = grammar.parse(corpus, files);
        List<NearMiss> near = grammar.nearMisses(corpus, files);
        return new Scan(files, raw, near, warnings);
    }
}
