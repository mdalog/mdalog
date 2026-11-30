package com.mdalog.core.query;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Out-link resolution: {@link #resolveLinks} folds an entry's typed
 * {@code relationships[]} (first, so a declared type wins) and untyped {@code references[]} into one
 * de-duplicated list of {@code {id, type, slug, source}}, resolved against the graph's
 * id-to-target lookup; an unresolvable target keeps its row with null slug and source.
 */
public final class LinkResolver {

    private LinkResolver() {
    }

    /** The entry plus {@code links} (an existing {@code links} key is replaced in place). */
    public static Map<String, Object> withLinks(Map<String, Object> entry, EntryGraph graph) {
        Map<String, Object> out = new LinkedHashMap<>(entry);
        out.put("links", resolveLinks(entry, graph));
        return out;
    }

    public static List<Object> resolveLinks(Map<String, Object> entry, EntryGraph graph) {
        List<Object[]> edges = new ArrayList<>();
        if (entry.get("relationships") instanceof List<?> rels) {
            for (Object e : rels) {
                Map<?, ?> em = e instanceof Map<?, ?> m ? m : Map.of();
                edges.add(new Object[] {em.get("target"), em.get("type")});
            }
        }
        if (entry.get("references") instanceof List<?> refs) {
            for (Object r : refs) {
                edges.add(new Object[] {r, "references"});
            }
        }
        Set<Object> seen = new LinkedHashSet<>();
        List<Object> out = new ArrayList<>();
        for (Object[] e : edges) {
            if (!seen.add(e[0])) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", e[0]);
            row.put("type", e[1]);
            EntryGraph.LinkTarget t = graph.target(e[0]).orElse(null);
            row.put("slug", t == null ? null : t.slug());
            row.put("source", t == null ? null : t.source());
            out.add(row);
        }
        return out;
    }

    /** {@code relationships}: each stored edge plus the target's {@code slug} and {@code source}. */
    public static List<Object> enrichEdges(List<?> edges, EntryGraph graph) {
        List<Object> out = new ArrayList<>();
        for (Object e : edges) {
            Map<String, Object> row = e instanceof Map<?, ?> m ? EntryGraph.copy(castMap(m)) : new LinkedHashMap<>();
            EntryGraph.LinkTarget t = graph.target(row.get("target")).orElse(null);
            row.put("slug", t == null ? null : t.slug());
            row.put("source", t == null ? null : t.source());
            out.add(row);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> castMap(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }
}
