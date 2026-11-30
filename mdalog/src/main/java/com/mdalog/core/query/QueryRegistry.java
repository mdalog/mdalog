package com.mdalog.core.query;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.io.JqPretty;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The graph registry as queries read it: {@code mdalog.config.json} at the registry root, reduced
 * to {@code {idPrefix, types, shardDir, index}} per graph as declared (a missing field is null;
 * only ".graphs is an object of objects" is validated). With no config it is the built-in
 * {@link GraphRegistry#fallback()}, with {@code source: "builtin"} and a null path.
 *
 * <p>A config that exists but cannot be read is exit 3, never a fallback. File access goes
 * through {@link IndexFiles}.
 */
public final class QueryRegistry {

    /** One declared graph, fields as the config holds them (any JSON value, null when absent). */
    public record Entry(Object idPrefix, Object types, Object shardDir, Object index) {
    }

    private static final String MALFORMED =
            "malformed mdalog.config.json (.graphs must be an object of graph-id -> definition)";

    private final String source;
    private final String path;
    private final Map<String, Entry> graphs;
    private final QueryEnv env;

    private QueryRegistry(String source, String path, Map<String, Entry> graphs, QueryEnv env) {
        this.source = source;
        this.path = path;
        this.graphs = graphs;
        this.env = env;
    }

    public static QueryRegistry load(QueryEnv env) {
        Path cfg = env.registryRoot().resolve(GraphRegistry.CONFIG_FILE);
        String cfgText = env.registryRootText() + "/" + GraphRegistry.CONFIG_FILE;
        if (!IndexFiles.current().isFile(cfg)) {
            Map<String, Entry> graphs = new LinkedHashMap<>();
            GraphRegistry builtin = GraphRegistry.fallback();
            for (String id : builtin.graphIds()) {
                GraphDef d = builtin.graph(id).orElseThrow();
                graphs.put(id, new Entry(d.idPrefix(), new LinkedHashMap<>(d.types()), d.shardDir(), d.index()));
            }
            return new QueryRegistry("builtin", null, graphs, env);
        }
        Object tree;
        try {
            tree = IndexStore.parse(cfg);
        } catch (QueryException e) {
            throw unreadable(env, MALFORMED);
        }
        Object graphsNode = tree instanceof Map<?, ?> m ? m.get("graphs") : null;
        if (!(graphsNode instanceof Map<?, ?> gm)) {
            throw unreadable(env, MALFORMED);
        }
        Map<String, Entry> graphs = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : gm.entrySet()) {
            if (!(e.getValue() instanceof Map<?, ?> g)) {
                throw unreadable(env, MALFORMED);
            }
            graphs.put(String.valueOf(e.getKey()), new Entry(g.get("idPrefix"), g.get("types"), g.get("shardDir"), g.get("index")));
        }
        return new QueryRegistry(GraphRegistry.CONFIG_FILE, cfgText, graphs, env);
    }

    private static QueryException unreadable(QueryEnv env, String why) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("registry_root", env.registryRootText());
        details.put("why", why);
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("error", "graph registry unreadable");
        err.put("details", details);
        return new QueryException(3, JqPretty.compact(err));
    }

    public String source() {
        return source;
    }

    /** The config's path (the registry root text plus the file name), null for the built-in registry. */
    public String path() {
        return path;
    }

    /** Registry order. */
    public List<String> ids() {
        return new ArrayList<>(graphs.keySet());
    }

    /** Sorted ids, the order the union reads files in. */
    public List<String> idsSorted() {
        return graphs.keySet().stream().sorted().toList();
    }

    public Entry entry(String id) {
        return graphs.get(id);
    }

    /**
     * The declared index path of {@code --graph <id>} (relative as declared;
     * the dispatcher resolves it against the working directory). {@code clusters} aliases
     * {@code pdlc-clusters}. Unknown: exit 2 naming the registered ids.
     */
    public String indexPathFor(String id) {
        String gid = id;
        if ("clusters".equals(gid) && graphs.containsKey("pdlc-clusters")) {
            gid = "pdlc-clusters";
        }
        Entry e = graphs.get(gid);
        Object idx = e == null ? null : e.index();
        String path = idx == null || Boolean.FALSE.equals(idx) ? "" : EntryGraph.tostring(idx);
        if (path.isEmpty()) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("graph", id);
            details.put("available", ids());
            details.put("registry", source);
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("error", "unknown graph");
            err.put("details", details);
            throw new QueryException(2, JqPretty.compact(err));
        }
        return path;
    }

    /** The declared index resolved against the registry root; empty when undeclared. */
    public Optional<Path> indexAbs(String gid) {
        Entry e = graphs.get(gid);
        Object idx = e == null ? null : e.index();
        if (idx == null || Boolean.FALSE.equals(idx)) {
            return Optional.empty();
        }
        return Optional.of(absolute(EntryGraph.tostring(idx)));
    }

    /** A path starting with {@code /} as it is, anything else resolved against the registry root. */
    public Path absolute(String idx) {
        return idx.startsWith("/") ? Path.of(idx) : env.registryRoot().resolve(idx);
    }

    /**
     * The index path of the graph whose idPrefix plus a declared type letter matches the id,
     * longest prefix first (registry order among equals, so an empty prefix never shadows a real
     * one). Empty when no graph claims the id.
     */
    public Optional<Path> owningIndex(String id) {
        List<String> order = new ArrayList<>(graphs.keySet());
        // Longest idPrefix first (stable sort); a null prefix has length 0.
        order.sort((a, b) -> Integer.compare(prefixLength(graphs.get(b)), prefixLength(graphs.get(a))));
        for (String gid : order) {
            Entry e = graphs.get(gid);
            String prefix = e.idPrefix() == null ? "null" : EntryGraph.tostring(e.idPrefix());
            if (!id.startsWith(prefix)) {
                continue;
            }
            String rest = id.substring(prefix.length());
            if (!(e.types() instanceof Map<?, ?> types)) {
                continue;
            }
            for (Object suffix : types.values()) {
                String s = suffix == null ? "null" : EntryGraph.tostring(suffix);
                if (Pattern.compile("^" + Pattern.quote(s) + "-[0-9]+$").matcher(rest).matches()) {
                    Optional<Path> abs = indexAbs(gid);
                    if (abs.isPresent()) {
                        return abs;
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static int prefixLength(Entry e) {
        Object p = e.idPrefix();
        if (p == null) {
            return 0;
        }
        return p instanceof String s ? s.length() : (p instanceof List<?> l ? l.size() : (p instanceof Map<?, ?> m ? m.size() : 0));
    }

    /** The union's file list: every registered graph's index that exists, sorted-id order. */
    public List<Path> existingIndexes() {
        List<Path> files = new ArrayList<>();
        for (String gid : idsSorted()) {
            indexAbs(gid).filter(IndexFiles.current()::isFile).ifPresent(files::add);
        }
        return files;
    }
}
