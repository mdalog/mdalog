package com.mdalog.core.config;

import com.mdalog.core.io.Corpus;
import com.mdalog.core.io.Json;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The graphs a scope declares in {@code <scope>/mdalog.config.json}, plus the built-in
 * fallback for a scope with no config: the {@code sdlc}, {@code pdlc} and
 * {@code pdlc-clusters} graphs.
 *
 * <p>A malformed config or an unresolvable graph throws {@link ConfigException} (the CLI maps it
 * to exit 2) instead of falling back silently.
 */
public final class GraphRegistry {

    public static final String CONFIG_FILE = "mdalog.config.json";
    /** The per-repo source list, at the scope root: {@code {"schema_version":1,"sources":[...]}}. */
    public static final String MDALOG_CONFIG_FILE = ".entries-config.json";
    public static final String SDLC = "sdlc";
    public static final String PDLC = "pdlc";
    public static final String PDLC_CLUSTERS = "pdlc-clusters";

    private final Map<String, GraphDef> graphs;
    private final Optional<String> defaultGraph;
    private final boolean fromConfig;

    private GraphRegistry(Map<String, GraphDef> graphs, Optional<String> defaultGraph, boolean fromConfig) {
        this.graphs = graphs;
        this.defaultGraph = defaultGraph;
        this.fromConfig = fromConfig;
    }

    /** Loads the registry from the corpus root, or the sdlc fallback when it has no config file. */
    public static GraphRegistry load(Corpus corpus) {
        if (!corpus.isFile(CONFIG_FILE)) {
            return fallback();
        }
        Object tree;
        try {
            tree = Json.parse(String.join("\n", corpus.lines(CONFIG_FILE)));
        } catch (IllegalArgumentException e) {
            throw invalidConfig(".graphs must be a non-empty object of graph defs");
        }
        return parse(tree);
    }

    /**
     * The config-less registry: the three built-in lifecycle graphs, in the order sdlc, pdlc,
     * pdlc-clusters.
     *
     * <p>Programme graphs are left out because their source paths exist in one repo only; such a
     * graph is declared in that repo's {@code mdalog.config.json}.
     */
    public static GraphRegistry fallback() {
        Map<String, GraphDef> graphs = new LinkedHashMap<>();
        graphs.put(SDLC, sdlcFallback());
        graphs.put(PDLC, pdlcFallback());
        graphs.put(PDLC_CLUSTERS, pdlcClustersFallback());
        return new GraphRegistry(graphs, Optional.of(SDLC), false);
    }

    /**
     * The built-in sdlc shape: the canonical triplet in iteration order (first-hit
     * dedup depends on it), shard dir {@code docs/log}, the six sdlc types.
     */
    public static GraphDef sdlcFallback() {
        Map<String, String> types = new LinkedHashMap<>();
        types.put("decision", "D");
        types.put("principle", "P");
        types.put("question", "Q");
        types.put("finding", "F");
        types.put("thesis", "T");
        types.put("observation", "O");
        return new GraphDef(SDLC, "", types,
                List.of("docs/sdlc-design.md", "docs/tech-spec.md", "docs/log.md"),
                "docs/log", "index/entries.json", Optional.empty());
    }

    /** The built-in pdlc shape: prefix {@code PD-}, its seven types in declaration order, the product source and shards. */
    public static GraphDef pdlcFallback() {
        Map<String, String> types = new LinkedHashMap<>();
        types.put("decision", "D");
        types.put("hypothesis", "H");
        types.put("finding", "F");
        types.put("risk", "R");
        types.put("question", "Q");
        types.put("principle", "P");
        types.put("unsorted", "U");
        return new GraphDef(PDLC, "PD-", types,
                List.of("docs/product/pdlc.md"),
                "docs/product/log", "index/entries.pdlc.json", Optional.empty());
    }

    /**
     * The built-in pdlc-clusters shape: the composition axis inside the {@code PD-}
     * namespace: two-letter type suffixes, no canonical sources, shards only.
     */
    public static GraphDef pdlcClustersFallback() {
        Map<String, String> types = new LinkedHashMap<>();
        types.put("cluster", "CL");
        types.put("membership", "CM");
        return new GraphDef(PDLC_CLUSTERS, "PD-", types,
                List.of(),
                "docs/product/clusters", "index/clusters.pdlc.json", Optional.empty());
    }

    static GraphRegistry parse(Object tree) {
        Map<String, Object> root = Json.asObject(tree, CONFIG_FILE);
        Object graphsNode = root.get("graphs");
        if (!(graphsNode instanceof Map<?, ?>) || ((Map<?, ?>) graphsNode).isEmpty()) {
            throw invalidConfig(".graphs must be a non-empty object of graph defs");
        }
        Map<String, Object> declared = Json.asObject(graphsNode, ".graphs");
        Map<String, GraphDef> graphs = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : declared.entrySet()) {
            try {
                graphs.put(e.getKey(), parseGraph(e.getKey(), e.getValue()));
            } catch (RuntimeException bad) {
                // Every shape of bad graph def, including a non-object node, gets this one envelope.
                throw malformedGraph(e.getKey(), declared.keySet());
            }
        }
        Object dg = root.get("defaultGraph");
        Optional<String> defaultGraph = dg instanceof String s && !s.isEmpty() ? Optional.of(s) : Optional.empty();
        if (defaultGraph.isPresent() && !graphs.containsKey(defaultGraph.get())) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("defaultGraph", defaultGraph.get());
            details.put("available", List.copyOf(graphs.keySet()));
            throw new ConfigException("defaultGraph names a graph that is not declared", details,
                    "defaultGraph names a graph that is not declared: " + defaultGraph.get()
                            + " (available: " + graphs.keySet() + ")");
        }
        return new GraphRegistry(graphs, defaultGraph, true);
    }

    private static GraphDef parseGraph(String id, Object node) {
        Map<String, Object> g = Json.asObject(node, ".graphs." + id);
        Object idPrefix = g.getOrDefault("idPrefix", "");
        Object typesNode = g.get("types");
        Object sourcesNode = g.get("sources");
        Object shardDir = g.get("shardDir");
        Object index = g.get("index");
        if (!(idPrefix instanceof String) || !(typesNode instanceof Map<?, ?>) || !(sourcesNode instanceof List<?>)
                || !(shardDir instanceof String) || !(index instanceof String)) {
            throw malformedGraph(id);
        }
        Map<String, String> types = new LinkedHashMap<>();
        for (Map.Entry<String, Object> t : Json.asObject(typesNode, ".graphs." + id + ".types").entrySet()) {
            if (!(t.getValue() instanceof String letter)) {
                throw malformedGraph(id);
            }
            types.put(t.getKey(), letter);
        }
        List<String> sources = new ArrayList<>();
        for (Object s : Json.asArray(sourcesNode, ".graphs." + id + ".sources")) {
            if (!(s instanceof String str)) {
                throw malformedGraph(id);
            }
            sources.add(str);
        }
        // `extractor` is absent or a string. Any other JSON type is rejected rather than treated
        // as absent, which would silently fall through to the row grammar.
        Object extractor = g.get("extractor");
        if (extractor != null && !(extractor instanceof String)) {
            throw malformedGraph(id);
        }
        return new GraphDef(id, (String) idPrefix, types, sources, (String) shardDir, (String) index,
                extractor instanceof String x ? Optional.of(x) : Optional.empty());
    }

    public List<String> graphIds() {
        return List.copyOf(graphs.keySet());
    }

    public Optional<GraphDef> graph(String id) {
        return Optional.ofNullable(graphs.get(id));
    }

    /**
     * Resolves the graph a build targets. With an explicit id: it must be declared (for the
     * config-less fallback only the built-in graphs are). Without: the single declared
     * graph, else {@code defaultGraph}, else an error.
     */
    public GraphDef resolve(Optional<String> requested) {
        if (requested.isPresent()) {
            Optional<GraphDef> hit = graph(requested.get());
            if (hit.isPresent()) {
                return hit.get();
            }
            if (fromConfig) {
                throw malformedGraph(requested.get(), graphs.keySet());
            }
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("graph", requested.get());
            details.put("available", List.copyOf(graphs.keySet()));
            throw new ConfigException("graph= requires " + CONFIG_FILE + " at the scope root", details,
                    "graph " + requested.get() + " requires " + CONFIG_FILE + " at the scope root (only "
                            + graphs.keySet() + " are built in)");
        }
        if (graphs.size() == 1) {
            return graphs.values().iterator().next();
        }
        if (defaultGraph.isPresent()) {
            return graphs.get(defaultGraph.get());
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("available", List.copyOf(graphs.keySet()));
        throw new ConfigException(CONFIG_FILE + " declares multiple graphs; pass graph=<id> or set defaultGraph",
                details,
                CONFIG_FILE + " declares multiple graphs; pass --graph <id> or set defaultGraph (available: "
                        + graphs.keySet() + ")");
    }

    /**
     * The {@code build} verb's graph resolution.
     *
     * <p>An explicit {@code graph=}, or no {@code .entries-config.json} but a
     * {@code mdalog.config.json}, resolves through {@link #load}/{@link #resolve}. Otherwise a
     * {@code .entries-config.json} replaces only the source list of the built-in sdlc graph. With
     * neither file it is the built-in sdlc triplet. A {@code mdalog.config.json} outranked by
     * {@code .entries-config.json} is never read, so a malformed one there is not an error.
     */
    public static GraphDef resolveBuild(Corpus corpus, Optional<String> requested) {
        boolean hasEntriesConfig = corpus.isFile(MDALOG_CONFIG_FILE);
        if (requested.isPresent() || (!hasEntriesConfig && corpus.isFile(CONFIG_FILE))) {
            return load(corpus).resolve(requested);
        }
        if (hasEntriesConfig) {
            GraphDef sdlc = sdlcFallback();
            return new GraphDef(sdlc.id(), sdlc.idPrefix(), sdlc.types(), entriesConfigSources(corpus),
                    sdlc.shardDir(), sdlc.index(), sdlc.extractor());
        }
        return sdlcFallback();
    }

    /**
     * {@code .sources} from {@code .entries-config.json}: it must be an array whose elements are
     * all strings. An empty array passes despite the error text; it falls through to the shard
     * scan and then to "no source files found".
     */
    static List<String> entriesConfigSources(Corpus corpus) {
        Object tree;
        try {
            tree = Json.parse(String.join("\n", corpus.lines(MDALOG_CONFIG_FILE)));
        } catch (RuntimeException e) {
            throw invalidEntriesConfig();
        }
        if (!(tree instanceof Map<?, ?> root) || !(root.get("sources") instanceof List<?> sources)) {
            throw invalidEntriesConfig();
        }
        List<String> out = new ArrayList<>();
        for (Object o : sources) {
            if (!(o instanceof String str)) {
                throw invalidEntriesConfig();
            }
            out.add(str);
        }
        return out;
    }

    static ConfigException invalidEntriesConfig() {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("file", MDALOG_CONFIG_FILE);
        details.put("reason", ".sources must be a non-empty array of relative file paths");
        return new ConfigException("invalid " + MDALOG_CONFIG_FILE, details,
                "invalid " + MDALOG_CONFIG_FILE + ": .sources must be a non-empty array of relative file paths");
    }

    // --- Error envelopes ---------------------------------------------------------

    static ConfigException invalidConfig(String reason) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("reason", reason);
        return new ConfigException("invalid " + CONFIG_FILE, details, "invalid " + CONFIG_FILE + ": " + reason);
    }

    static ConfigException malformedGraph(String id) {
        return malformedGraph(id, List.of());
    }

    static ConfigException malformedGraph(String id, java.util.Collection<String> available) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("graph", id);
        details.put("available", List.copyOf(available));
        return new ConfigException("unknown or malformed graph in " + CONFIG_FILE, details,
                "unknown or malformed graph in " + CONFIG_FILE + ": " + id);
    }
}
