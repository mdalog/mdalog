package com.mdalog.core.index;

import com.mdalog.core.io.Json;
import com.mdalog.core.model.Author;
import com.mdalog.core.model.Entry;
import com.mdalog.core.model.Edge;
import com.mdalog.core.model.Occurrence;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Serialises an {@link IndexEnvelope} to the index document in a fixed key order. Absent
 * optional entry fields are omitted rather than written as null, except {@code author}'s inner
 * fields, which the schema types as nullable.
 */
public final class IndexWriter {

    private static final DateTimeFormatter GENERATED_AT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
            .withZone(ZoneOffset.UTC);

    private IndexWriter() {
    }

    public static void write(IndexEnvelope env, Path out) {
        Json.write(out, toTree(env));
    }

    public static String toJson(IndexEnvelope env) {
        return Json.pretty(toTree(env));
    }

    /** The plain-tree form (insertion-ordered maps), the shape {@code Json} serialises. */
    public static Map<String, Object> toTree(IndexEnvelope env) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("generated_at", GENERATED_AT.format(env.generatedAt()));
        env.graph().ifPresent(g -> root.put("graph", g));
        root.put("source_files", env.sourceFiles());
        root.put("counts", new LinkedHashMap<>(env.counts()));
        List<Object> entries = new ArrayList<>(env.entries().size());
        for (Entry b : env.entries()) {
            entries.add(entryTree(b));
        }
        root.put("entries", entries);
        root.put("forward_references", env.forwardReferences());
        root.put("near_miss_definitions", env.nearMissDefinitions());
        return root;
    }

    public static Map<String, Object> entryTree(Entry b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", b.id());
        m.put("type", b.type());
        b.status().ifPresent(s -> m.put("status", s.wire()));
        b.name().ifPresent(n -> m.put("name", n));
        if (!b.slug().isEmpty()) {
            m.put("slug", b.slug());
        }
        m.put("content", b.content());
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("file", b.source().file());
        source.put("line", b.source().line());
        m.put("source", source);
        if (!b.references().isEmpty()) {
            m.put("references", b.references());
        }
        if (!b.relationships().isEmpty()) {
            List<Object> rels = new ArrayList<>();
            for (Edge e : b.relationships()) {
                rels.add(edgeTree(e));
            }
            m.put("relationships", rels);
        }
        b.supersededBy().ifPresent(v -> m.put("superseded_by", v));
        b.resolvedBy().ifPresent(v -> m.put("resolved_by", v));
        b.author().ifPresent(a -> m.put("author", authorTree(a)));
        b.identity().ifPresent(v -> m.put("identity", v));
        b.provenance().ifPresent(v -> m.put("provenance", v.wire()));
        b.retractionNote().ifPresent(v -> m.put("retraction_note", v));
        if (!b.occurrences().isEmpty()) {
            List<Object> occ = new ArrayList<>();
            for (Occurrence o : b.occurrences()) {
                occ.add(occurrenceTree(o));
            }
            m.put("occurrences", occ);
        }
        return m;
    }

    static Map<String, Object> edgeTree(Edge e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", e.type());
        e.entry().ifPresent(v -> m.put("entry", v));
        e.edgeType().ifPresent(v -> m.put("edge_type", v));
        m.put("target", e.target());
        e.amendedBy().ifPresent(v -> m.put("amended_by", v));
        return m;
    }

    static Map<String, Object> authorTree(Author a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("workflow_id", a.workflowId());
        m.put("workstream_id", a.workstreamId().orElse(null));
        m.put("agent_role", a.agentRole().orElse(null));
        m.put("ts", a.ts().orElse(null));
        return m;
    }

    static Map<String, Object> occurrenceTree(Occurrence o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", o.type());
        m.put("path", o.path());
        o.line().ifPresent(v -> m.put("line", v));
        o.section().ifPresent(v -> m.put("section", v));
        o.turn().ifPresent(v -> m.put("turn", v));
        return m;
    }
}
