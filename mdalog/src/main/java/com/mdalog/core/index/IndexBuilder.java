package com.mdalog.core.index;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.fold.Extractor;
import com.mdalog.core.fold.Fold;
import com.mdalog.core.fold.FoldMode;
import com.mdalog.core.fold.Overlays;
import com.mdalog.core.grammar.GrammarSelector;
import com.mdalog.core.grammar.NearMiss;
import com.mdalog.core.inputs.Annotations;
import com.mdalog.core.inputs.IdentitySidecar;
import com.mdalog.core.inputs.WorkflowInputs;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.model.Entry;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * The {@code build} verb: scan, fold, author, identity, occurrences, forward references,
 * near-miss report, envelope. The registry and the identity sidecars are each read once per
 * build. The overlays and the forward-reference scan run for unprefixed graphs only.
 */
public final class IndexBuilder {

    /** The envelope plus the scan's warnings (missing declared sources), for the caller's stderr. */
    public record Result(IndexEnvelope envelope, List<String> warnings) {
    }

    private IndexBuilder() {
    }

    public static Result build(Path scope, Optional<String> graphId, Instant now) {
        return build(scope, graphId, now, Optional.empty());
    }

    /** @param annotations an explicit {@code annotations.json}; absent means none is merged */
    public static Result build(Path scope, Optional<String> graphId, Instant now, Optional<Path> annotations) {
        Corpus corpus = new FileCorpus(scope);
        GraphDef graph = GraphRegistry.resolveBuild(corpus, graphId);
        return build(graph, corpus, now, annotations);
    }

    public static Result build(GraphDef graph, Corpus corpus, Instant now) {
        return build(graph, corpus, now, Optional.empty());
    }

    public static Result build(GraphDef graph, Corpus corpus, Instant now, Optional<Path> annotations) {
        FoldMode mode = FoldMode.of(graph);
        IdentitySidecar sidecar = IdentitySidecar.load(corpus);
        Extractor.Scan scan = Extractor.scan(graph, corpus, GrammarSelector.grammarFor(graph, sidecar.addressTypes()));
        List<Entry> entries = Fold.fold(scan.raw(), mode);

        Set<String> known = new HashSet<>();
        for (Entry b : entries) {
            known.add(b.id());
        }

        List<Map<String, Object>> forward = List.of();
        if (mode == FoldMode.STRICT) {
            WorkflowInputs workflows = WorkflowInputs.load(corpus);
            entries = Overlays.author(entries, workflows);
            entries = Overlays.identity(entries, sidecar);
            entries = Overlays.occurrences(entries, Annotations.load(corpus, annotations.orElse(null), known));
            forward = forwardReferenceTree(workflows.forwardReferences(known));
        }
        List<Map<String, Object>> near = nearMissTree(scan.nearMisses(), known);

        IndexEnvelope env = new IndexEnvelope(now,
                graph.isPrefixed() ? Optional.of(graph.id()) : Optional.empty(),
                scan.sourceFiles(), IndexEnvelope.counts(graph, entries), entries, forward, near);
        return new Result(env, scan.warnings());
    }

    /**
     * The write path's preflight snapshot: the fold over the graph's declared sources and shards,
     * with no overlays, workflow inputs or annotations. The identity sidecars are still read
     * because they type an {@code entry_<hash>} row head. Nothing here runs {@code git} or walks
     * the scope.
     */
    public static List<Entry> fold(GraphDef graph, Corpus corpus) {
        IdentitySidecar sidecar = IdentitySidecar.load(corpus);
        Extractor.Scan scan = Extractor.scan(graph, corpus, GrammarSelector.grammarFor(graph, sidecar.addressTypes()));
        return Fold.fold(scan.raw(), FoldMode.of(graph));
    }

    /** Grouped by id (sorted), sources in scan order. */
    static List<Map<String, Object>> forwardReferenceTree(List<WorkflowInputs.ForwardRef> refs) {
        TreeMap<String, List<Map<String, Object>>> grouped = new TreeMap<>();
        for (WorkflowInputs.ForwardRef r : refs) {
            Map<String, Object> src = new LinkedHashMap<>();
            src.put("file", r.file());
            src.put("line", r.line());
            grouped.computeIfAbsent(r.id(), k -> new ArrayList<>()).add(src);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, List<Map<String, Object>>> e : grouped.entrySet()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", e.getKey());
            item.put("sources", e.getValue());
            out.add(item);
        }
        return out;
    }

    /** Grouped by id (sorted), {@code defined_elsewhere} against the final id set. */
    static List<Map<String, Object>> nearMissTree(List<NearMiss> hits, Set<String> known) {
        TreeMap<String, List<Map<String, Object>>> grouped = new TreeMap<>();
        for (NearMiss n : hits) {
            Map<String, Object> src = new LinkedHashMap<>();
            src.put("file", n.file());
            src.put("line", n.line());
            src.put("text", n.text());
            grouped.computeIfAbsent(n.id(), k -> new ArrayList<>()).add(src);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, List<Map<String, Object>>> e : grouped.entrySet()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", e.getKey());
            item.put("defined_elsewhere", known.contains(e.getKey()));
            item.put("sources", e.getValue());
            out.add(item);
        }
        return out;
    }
}
