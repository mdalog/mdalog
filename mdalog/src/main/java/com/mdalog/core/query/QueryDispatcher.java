package com.mdalog.core.query;

import com.mdalog.core.io.JqPretty;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Dispatches a query, in order: flags, {@code --list}, {@code graphs} (before the index guard),
 * the bare-invocation catalogue (exit 2), the index guard (exit 3), a dotted named query via
 * {@link NamedQueryHook}, ID normalisation for the ID-taking sub-commands, then the sub-command.
 *
 * <p>{@code by-id} and {@code relationships} print pretty JSON, list results compact. Without
 * {@code --entries} or {@code --graph}, {@code by-id}/{@code relationships} fall back on a miss to
 * the graph whose prefix claims the id, and {@code referencing}, {@code referenced-by} and
 * {@code relating-to} read the union of every built graph. If the registry cannot be read then,
 * its error is printed and the default index is used.
 *
 * <p>{@link #run} never throws; unexpected exceptions are reported as a jq runtime failure (exit 5).
 */
public final class QueryDispatcher {

    /** The legacy sub-command list, in the order the usage envelope prints it. */
    public static final List<String> SUB_COMMANDS = List.of(
            "graphs", "by-id", "by-type", "by-status", "referencing", "referenced-by", "relationships", "relating-to");

    private static final Set<String> ID_COMMANDS = Set.of("by-id", "referencing", "referenced-by", "relationships", "relating-to");
    public static final String DEFAULT_MDALOG_FILE = "index/entries.json";

    /**
     * The named-query seam: a dotted name reaching the dispatcher after the index guard, with the
     * index the flag pass resolved ({@code entriesFile} as typed, {@code file} against the cwd) and
     * the dispatcher's own registry, loaded on first use (a {@link QueryException} when unreadable).
     */
    public interface NamedQueryHook {
        Optional<QueryResult> dispatch(String name, List<String> params, QueryArgs args, String entriesFile, Path file,
                                       Supplier<QueryRegistry> registry);
    }

    private final QueryEnv env;
    private final Supplier<List<String>> catalogue;
    private final NamedQueryHook named;
    private QueryRegistry registry;

    public QueryDispatcher(QueryEnv env, Supplier<List<String>> namedQueryCatalogue, NamedQueryHook named) {
        this.env = env;
        this.catalogue = namedQueryCatalogue;
        this.named = named;
    }

    public QueryDispatcher(QueryEnv env) {
        this(env, List::of, (n, p, a, b, f, r) -> Optional.empty());
    }

    /** Runs one argv. Never throws: every failure is a {@link QueryResult} with its exit code. */
    public QueryResult run(List<String> argv) {
        StringBuilder err = new StringBuilder();
        try {
            String out = dispatch(argv, err);
            return new QueryResult(0, out, err.toString());
        } catch (QueryException e) {
            if (!e.stderr().isEmpty()) {
                err.append(e.stderr()).append('\n');
            }
            return new QueryResult(e.exitCode(), e.stdout(), err.toString());
        } catch (RuntimeException e) {
            // Last resort: report as a jq runtime failure, not a stack trace.
            err.append("jq: error: ").append(e.getClass().getSimpleName()).append(": ").append(e.getMessage()).append('\n');
            return new QueryResult(5, "", err.toString());
        }
    }

    private QueryRegistry registry() {
        if (registry == null) {
            registry = QueryRegistry.load(env);
        }
        return registry;
    }

    private String dispatch(List<String> argv, StringBuilder err) {
        QueryArgs args = QueryArgs.parse(argv);
        // Every --graph is resolved (an unknown id fails even when a later --entries wins);
        // the last of --entries / --graph names the index.
        String fromGraph = null;
        for (String g : args.graphs) {
            fromGraph = registry().indexPathFor(g);
        }
        String entriesFile = switch (args.indexFlag) {
            case ENTRIES -> args.entriesFile.get();
            case GRAPH -> fromGraph;
            case DEFAULT -> DEFAULT_MDALOG_FILE;
        };
        if (args.list) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("queries", catalogue.get());
            return JqPretty.compact(m) + "\n";
        }
        List<String> pos = args.positional;
        if (!pos.isEmpty() && "graphs".equals(pos.get(0))) {
            return graphs();
        }
        if (pos.isEmpty()) {
            throw new QueryException(2, usageEnvelope(catalogue.get()));
        }
        Path file = env.resolve(entriesFile);
        if (!IndexFiles.current().isFile(file)) {
            throw new QueryException(3, "{\"error\":\"entries.json not found\",\"details\":{\"path\":\"" + entriesFile + "\"}}");
        }
        String cmd = pos.get(0);
        List<String> rest = new ArrayList<>(pos.subList(1, pos.size()));
        if (cmd.contains(".")) {
            Optional<QueryResult> r = named.dispatch(cmd, rest, args, entriesFile, file, this::registry);
            if (r.isPresent()) {
                QueryResult q = r.get();
                if (q.exitCode() != 0) {
                    throw new QueryException(q.exitCode(), q.stdout(), q.stderr().stripTrailing());
                }
                err.append(q.stderr());
                return q.stdout();
            }
            throw new QueryException(2, "{\"error\":\"unknown named query\",\"details\":{\"name\":\"" + cmd
                    + "\",\"hint\":\"run with --list to see the catalogue\"}}");
        }
        EntryGraph graph = IndexStore.load(file);
        if (ID_COMMANDS.contains(cmd) && !rest.isEmpty()) {
            rest.set(0, EntryId.normalize(resolveAddress(rest.get(0), graph)));
        }
        label = entriesFile;
        try {
            return run(cmd, rest, graph, entriesFile, args, err);
        } catch (EntryGraph.RowException e) {
            throw e.at(label);
        }
    }

    /** The file jq would name in a runtime error: the index as given, or the owning graph's after a cross-graph switch. */
    private String label;

    private String run(String cmd, List<String> rest, EntryGraph graph, String entriesFile, QueryArgs args, StringBuilder err) {
        return switch (cmd) {
            case "by-id" -> {
                String id = requireArg(cmd, rest, "<ID>");
                yield byId(rows(graph, "id"), entriesFile, args, id, err);
            }
            case "by-type" -> {
                String type = requireArg(cmd, rest, "<type>");
                yield project(rows(graph, firstField("type", args)).byType(type), graph, args);
            }
            case "by-status" -> {
                String status = requireArg(cmd, rest, "<status>");
                yield project(rows(graph, firstField("status", args)).byStatus(status), graph, args);
            }
            case "referencing" -> {
                String id = requireArg(cmd, rest, "<ID>");
                EntryGraph g = rows(unionOrDefault(graph, args, err), firstField("references", args));
                yield project(g.referencing(id), g, args);
            }
            case "referenced-by" -> {
                String id = requireArg(cmd, rest, "<ID>");
                EntryGraph g = rows(unionOrDefault(graph, args, err), "id");
                List<?> refs = referencesOf(g, id);
                if (refs.isEmpty()) {
                    yield args.count ? "0\n" : "[]\n"; // no references: nothing to look up
                }
                yield project(g.withIdIn(refs), g, args);
            }
            case "relationships" -> {
                String id = requireArg(cmd, rest, "<ID>");
                yield relationships(rows(graph, "id"), entriesFile, args, id, err);
            }
            case "relating-to" -> {
                String id = requireArg(cmd, rest, "<ID>");
                Optional<String> edge = rest.size() > 1 && !rest.get(1).isEmpty() ? Optional.of(rest.get(1)) : Optional.empty();
                EntryGraph g = rows(unionOrDefault(graph, args, err), firstField("relationships", args));
                yield project(g.relatingTo(id, edge), g, args);
            }
            default -> throw new QueryException(2, "{\"error\":\"unknown sub-command\",\"details\":{\"got\":\"" + cmd + "\"}}");
        };
    }

    /** The graph once its rows are known to be objects; otherwise jq's exit 5, naming {@code field}. */
    private static EntryGraph rows(EntryGraph graph, String field) {
        graph.requireObjectRows(field);
        return graph;
    }

    /**
     * The first field a list form reads from a row: the selector's own under {@code --count} /
     * {@code --ids} or without links, {@code .id} when {@code --links} builds the id-to-target
     * lookup over every row first.
     */
    private static String firstField(String selectorField, QueryArgs args) {
        return args.links == QueryArgs.Links.ON && !args.count && !args.ids ? "id" : selectorField;
    }

    private static String requireArg(String cmd, List<String> rest, String what) {
        if (rest.isEmpty()) {
            throw new QueryException(2, "{\"error\":\"" + cmd + " requires " + what + "\"}");
        }
        return rest.get(0);
    }

    /**
     * Swaps an {@code entry_<12 hex>} argument for the id it denotes in this index, before any
     * cross-graph widening. Unresolved is a plain miss; two hits is exit 3.
     */
    static String resolveAddress(String raw, EntryGraph graph) {
        if (!EntryId.isAddress(raw)) {
            return raw;
        }
        List<String> hits = new ArrayList<>();
        for (Object id : graph.idsForIdentity(raw)) {
            if (id == null) {
                continue; // an entry with a null id is not a hit
            }
            hits.add(EntryGraph.tostring(id));
        }
        if (hits.size() > 1) {
            throw new QueryException(3, "{\"error\":\"content-address resolves to more than one entry\",\"details\":{\"identity\":\""
                    + raw + "\",\"ids\":" + JqPretty.compact(hits) + "}}");
        }
        return hits.size() == 1 ? hits.get(0) : raw;
    }

    private String byId(EntryGraph graph, String entriesFile, QueryArgs args, String id, StringBuilder err) {
        List<Map<String, Object>> matches = graph.byId(id);
        EntryGraph source = graph;
        if (matches.isEmpty() && !args.graphExplicit) {
            Optional<Path> owning = owningIndex(id, err);
            if (owning.isPresent() && !owning.get().toString().equals(entriesFile) && IndexFiles.current().isFile(owning.get())) {
                source = rows(IndexStore.load(owning.get()), "id");
                label = owning.get().toString();
                matches = source.byId(id);
            }
        }
        if (matches.isEmpty()) {
            throw new QueryException(1, "null\n", "");
        }
        StringBuilder out = new StringBuilder();
        for (Map<String, Object> b : matches) {
            out.append(JqPretty.pretty(args.links == QueryArgs.Links.OFF ? b : LinkResolver.withLinks(b, source))).append('\n');
        }
        return out.toString();
    }

    private String relationships(EntryGraph graph, String entriesFile, QueryArgs args, String id, StringBuilder err) {
        EntryGraph source = graph;
        if (!args.graphExplicit && !graph.contains(id)) {
            Optional<Path> owning = owningIndex(id, err);
            if (owning.isPresent() && !owning.get().toString().equals(entriesFile) && IndexFiles.current().isFile(owning.get())) {
                source = rows(IndexStore.load(owning.get()), "id");
                label = owning.get().toString();
            }
        }
        List<Map<String, Object>> matches = source.byId(id);
        if (source.noInput()) {
            return ""; // jq ran zero times
        }
        if (args.count) {
            int n = 0;
            for (Map<String, Object> b : matches) {
                n += relationshipsOrEmpty(b).size();
            }
            return n + "\n";
        }
        if (args.ids) {
            List<Object> targets = new ArrayList<>();
            for (Map<String, Object> b : matches) {
                for (Object e : relationshipsOrEmpty(b)) {
                    targets.add(e instanceof Map<?, ?> m ? m.get("target") : null);
                }
            }
            return JqPretty.pretty(targets) + "\n";
        }
        // ((.entries[] | select(.id == $id) | .relationships) // []): every truthy value, else one [].
        List<List<?>> emitted = new ArrayList<>();
        for (Map<String, Object> b : matches) {
            Object rels = b.get("relationships");
            if (rels != null && !Boolean.FALSE.equals(rels)) {
                if (!(rels instanceof List<?> l)) {
                    throw new QueryException(5, "jq: error: Cannot iterate over " + JqPretty.compact(rels));
                }
                emitted.add(l);
            }
        }
        if (emitted.isEmpty()) {
            emitted.add(List.of());
        }
        StringBuilder out = new StringBuilder();
        for (List<?> rels : emitted) {
            Object value = args.links == QueryArgs.Links.OFF ? rels : LinkResolver.enrichEdges(rels, source);
            out.append(JqPretty.pretty(value)).append('\n');
        }
        return out.toString();
    }

    private static List<?> relationshipsOrEmpty(Map<String, Object> entry) {
        Object rels = entry.get("relationships");
        return rels instanceof List<?> l ? l : List.of();
    }

    /** {@code .entries[] | select(.id == $id) | (.references // [])}: the first non-empty references list among the entries with this id. */
    private static List<?> referencesOf(EntryGraph graph, String id) {
        for (Map<String, Object> b : graph.byId(id)) {
            Object refs = b.get("references");
            if (refs instanceof List<?> l && !l.isEmpty()) {
                return l;
            }
        }
        return List.of();
    }

    private Optional<Path> owningIndex(String id, StringBuilder err) {
        try {
            return registry().owningIndex(id);
        } catch (QueryException e) {
            err.append(e.stderr()).append('\n');
            return Optional.empty();
        }
    }

    /** The union of every built graph's entries, or the default graph when nothing widens it. */
    private EntryGraph unionOrDefault(EntryGraph graph, QueryArgs args, StringBuilder err) {
        if (args.graphExplicit) {
            return graph;
        }
        try {
            List<Path> files = registry().existingIndexes();
            if (files.isEmpty()) {
                return graph;
            }
            return IndexStore.union(files);
        } catch (QueryException e) {
            err.append(e.stderr()).append('\n');
            return graph;
        }
    }

    /** The list projection: count / ids / rows, summary unless {@code --full}, links only when {@code --links}. */
    static String project(List<Map<String, Object>> rows, EntryGraph graph, QueryArgs args) {
        if (graph.noInput()) {
            return ""; // jq ran zero times
        }
        if (args.count) {
            return rows.size() + "\n";
        }
        if (args.ids) {
            List<Object> ids = new ArrayList<>();
            for (Map<String, Object> b : rows) {
                ids.add(b.get("id"));
            }
            return JqPretty.compact(ids) + "\n";
        }
        boolean links = args.links == QueryArgs.Links.ON;
        List<Object> out = new ArrayList<>(rows.size());
        for (Map<String, Object> b : rows) {
            Map<String, Object> row = links ? LinkResolver.withLinks(b, graph) : b;
            out.add(args.full ? row : Summary.project(row, links));
        }
        return JqPretty.compact(out) + "\n";
    }

    // ── graphs ───────────────────────────────────────────────────────────────

    private String graphs() {
        QueryRegistry reg = registry();
        List<Object> rows = new ArrayList<>();
        for (String gid : reg.ids()) {
            QueryRegistry.Entry e = reg.entry(gid);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", gid);
            row.put("prefix", prefix(e));
            row.put("idPrefix", e.idPrefix());
            row.put("types", e.types());
            row.put("index", e.index());
            row.put("shardDir", e.shardDir());
            row.putAll(health(reg.absolute(e.index() == null ? "null" : EntryGraph.tostring(e.index()))));
            rows.add(row);
        }
        Map<String, Object> registry = new LinkedHashMap<>();
        registry.put("source", reg.source());
        registry.put("path", reg.path());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schema_version", 1);
        out.put("registry", registry);
        out.put("graphs", rows);
        return JqPretty.compact(out) + "\n";
    }

    /** {@code .idPrefix + (.types.decision // (.types | to_entries | .[0].value))}, with jq's null-absorbing {@code +}. */
    private static Object prefix(QueryRegistry.Entry e) {
        Object decision = e.types() instanceof Map<?, ?> m ? m.get("decision") : null;
        Object suffix;
        if (decision != null && !Boolean.FALSE.equals(decision)) {
            suffix = decision;
        } else if (e.types() instanceof Map<?, ?> m) {
            suffix = m.isEmpty() ? null : m.values().iterator().next();
        } else {
            throw new QueryException(5, "jq: error: " + JqPretty.compact(e.types()) + " has no keys");
        }
        Object prefix = e.idPrefix();
        if (prefix == null) {
            return suffix;
        }
        if (suffix == null) {
            return prefix;
        }
        if (prefix instanceof String p && suffix instanceof String s) {
            return p + s;
        }
        throw new QueryException(5, "jq: error: " + JqPretty.compact(prefix) + " and " + JqPretty.compact(suffix) + " cannot be added");
    }

    /** The index health row: a count of {@code .entries} over the parsed tree, without building a graph. */
    private static Map<String, Object> health(Path abs) {
        Map<String, Object> h = new LinkedHashMap<>();
        if (!IndexFiles.current().isFile(abs)) {
            h.put("entries", null);
            h.put("generated_at", null);
            h.put("index_present", false);
            return h;
        }
        Object entries = null;
        Object generatedAt = null;
        try {
            Object doc = IndexStore.parse(abs);
            if (doc instanceof Map<?, ?> m) {
                entries = m.get("entries") instanceof List<?> l ? l.size() : null;
                Object g = m.get("generated_at");
                generatedAt = g == null || Boolean.FALSE.equals(g) ? null : g;
            }
        } catch (QueryException ignored) {
            // unparsable: the null health row, index_present true
        }
        h.put("entries", entries);
        h.put("generated_at", generatedAt);
        h.put("index_present", true);
        return h;
    }

    // ── usage ────────────────────────────────────────────────────────────────

    /** The bare-invocation catalogue: the error envelope listing the sub-commands and the named-query catalogue. */
    public static String usageEnvelope(List<String> namedQueries) {
        Map<String, Object> usage = new LinkedHashMap<>();
        usage.put("sub_command", "mdalog <sub-command> [<arg> …]");
        usage.put("named_query", "mdalog <name> [param=value …]  (dotted name; --list prints just the catalogue)");
        usage.put("graphs", "mdalog graphs  — every registered lifecycle graph + its index health");
        usage.put("graph_flag", "--graph <id> selects that graph's index (ids come from `graphs`)");
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("sub_commands", SUB_COMMANDS);
        details.put("named_queries", namedQueries);
        details.put("usage", usage);
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("error", "missing sub-command");
        err.put("details", details);
        return JqPretty.compact(err);
    }
}
