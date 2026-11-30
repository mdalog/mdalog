package com.mdalog.mcp.ops;

import com.mdalog.core.query.EntryGraph;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The N-depth subgraph around a root entry in the {@link EntryGraph}. Traversal follows
 * {@code references} and {@code relationships} in both directions; edges keep their authored
 * direction and are deduplicated by (from, to, type). A depth outside 0..{@link #MAX_DEPTH} is
 * rejected.
 */
public final class Fold {

    public static final int MAX_DEPTH = 5;

    private Fold() {
    }

    /** The contract's {@code entries.fold} result, as a plain tree. */
    public static Map<String, Object> fold(EntryGraph graph, String root, int depth) {
        if (depth < 0 || depth > MAX_DEPTH) {
            throw new IllegalArgumentException("depth must be an integer in [0, " + MAX_DEPTH + "]; got " + depth);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("root", root);
        out.put("depth", depth);
        List<Map<String, Object>> rootRows = graph.contains(root) ? graph.byId(root) : List.of();
        if (rootRows.isEmpty()) {
            out.put("found", false);
            out.put("nodes", List.of());
            out.put("edges", List.of());
            out.put("truncated", false);
            return out;
        }
        Map<String, Object> rootEntry = rootRows.get(0);
        Map<String, Map<String, Object>> visited = new LinkedHashMap<>();
        visited.put(root, rootEntry);
        Map<String, Map<String, Object>> edges = new LinkedHashMap<>();
        List<Map<String, Object>> frontier = new ArrayList<>(List.of(rootEntry));
        for (int d = 0; d < depth; d++) {
            List<Map<String, Object>> next = new ArrayList<>();
            for (Map<String, Object> entry : frontier) {
                visitNeighbours(graph, entry, visited, next, edges);
            }
            frontier = next;
            if (frontier.isEmpty()) {
                break;
            }
        }
        boolean truncated = false;
        for (Map<String, Object> entry : frontier) {
            if (hasUnvisitedNeighbour(graph, entry, visited)) {
                truncated = true;
                break;
            }
        }
        out.put("found", true);
        out.put("nodes", List.copyOf(visited.values()));
        out.put("edges", List.copyOf(edges.values()));
        out.put("truncated", truncated);
        return out;
    }

    private static void visitNeighbours(EntryGraph graph, Map<String, Object> entry,
                                        Map<String, Map<String, Object>> visited,
                                        List<Map<String, Object>> next,
                                        Map<String, Map<String, Object>> edges) {
        String id = idOf(entry);
        for (Object ref : refs(entry)) {
            resolve(graph, ref).ifPresent(target -> {
                addEdge(edges, id, idOf(target), "references");
                push(visited, next, target);
            });
        }
        for (Object rel : rels(entry)) {
            if (!(rel instanceof Map<?, ?> m)) {
                continue;
            }
            Object type = m.get("type");
            resolve(graph, m.get("target")).ifPresent(target -> {
                addEdge(edges, id, idOf(target), String.valueOf(type));
                push(visited, next, target);
            });
        }
        for (Map<String, Object> src : graph.referencing(id)) {
            addEdge(edges, idOf(src), id, "references");
            push(visited, next, src);
        }
        for (Map<String, Object> src : graph.relatingTo(id, Optional.empty())) {
            for (Object rel : rels(src)) {
                if (rel instanceof Map<?, ?> m && id.equals(m.get("target"))) {
                    addEdge(edges, idOf(src), id, String.valueOf(m.get("type")));
                }
            }
            push(visited, next, src);
        }
    }

    private static boolean hasUnvisitedNeighbour(EntryGraph graph, Map<String, Object> entry,
                                                 Map<String, Map<String, Object>> visited) {
        String id = idOf(entry);
        for (Object ref : refs(entry)) {
            if (resolve(graph, ref).isPresent() && !visited.containsKey(String.valueOf(ref))) {
                return true;
            }
        }
        for (Object rel : rels(entry)) {
            if (rel instanceof Map<?, ?> m) {
                Object target = m.get("target");
                if (resolve(graph, target).isPresent() && !visited.containsKey(String.valueOf(target))) {
                    return true;
                }
            }
        }
        for (Map<String, Object> src : graph.referencing(id)) {
            if (!visited.containsKey(idOf(src))) {
                return true;
            }
        }
        for (Map<String, Object> src : graph.relatingTo(id, Optional.empty())) {
            if (!visited.containsKey(idOf(src))) {
                return true;
            }
        }
        return false;
    }

    private static Optional<Map<String, Object>> resolve(EntryGraph graph, Object id) {
        if (!(id instanceof String s) || !graph.contains(s)) {
            return Optional.empty();
        }
        List<Map<String, Object>> rows = graph.byId(s);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private static void push(Map<String, Map<String, Object>> visited, List<Map<String, Object>> next,
                             Map<String, Object> entry) {
        String id = idOf(entry);
        if (visited.containsKey(id)) {
            return;
        }
        visited.put(id, entry);
        next.add(entry);
    }

    private static void addEdge(Map<String, Map<String, Object>> edges, String from, String to, String type) {
        String key = from + " " + type + " " + to;
        edges.computeIfAbsent(key, k -> {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("from", from);
            e.put("to", to);
            e.put("type", type);
            return e;
        });
    }

    static String idOf(Map<String, Object> entry) {
        return String.valueOf(entry.get("id"));
    }

    private static List<?> refs(Map<String, Object> entry) {
        return entry.get("references") instanceof List<?> l ? l : List.of();
    }

    private static List<?> rels(Map<String, Object> entry) {
        return entry.get("relationships") instanceof List<?> l ? l : List.of();
    }

    /** The set of ids reachable in one hop: the {@code entries.ask} grounding band. */
    public static Set<String> neighbourIds(EntryGraph graph, String id) {
        Set<String> out = new LinkedHashSet<>();
        List<Map<String, Object>> rows = graph.contains(id) ? graph.byId(id) : List.of();
        if (rows.isEmpty()) {
            return out;
        }
        for (Object rel : rels(rows.get(0))) {
            if (rel instanceof Map<?, ?> m && m.get("target") instanceof String t) {
                out.add(t);
            }
        }
        for (Map<String, Object> b : graph.relatingTo(id, Optional.empty())) {
            out.add(idOf(b));
        }
        for (Map<String, Object> b : graph.referencing(id)) {
            out.add(idOf(b));
        }
        for (Object ref : refs(rows.get(0))) {
            if (ref instanceof String s && graph.contains(s)) {
                out.add(s);
            }
        }
        return out;
    }
}
