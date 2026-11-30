package com.mdalog.mcp.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mdalog.core.config.ConfigException;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.identity.Sha256Identity;
import com.mdalog.core.identity.SidecarSequence;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.io.FileSink;
import com.mdalog.core.io.GitFacade;
import com.mdalog.core.io.Json;
import com.mdalog.core.mint.LegacyNumberMinter;
import com.mdalog.core.mint.MintException;
import com.mdalog.core.mint.NumberMinter;
import com.mdalog.core.query.EntryGraph;
import com.mdalog.core.query.QueryDispatcher;
import com.mdalog.core.query.QueryEnv;
import com.mdalog.core.query.IndexStore;
import com.mdalog.core.query.QueryRegistry;
import com.mdalog.core.query.QueryResult;
import com.mdalog.core.query.named.NamedQueryCatalogue;
import com.mdalog.core.query.named.NamedQueryRunner;
import com.mdalog.core.store.GraphStore;
import com.mdalog.core.write.AddRequest;
import com.mdalog.core.write.EntryWriter;
import com.mdalog.core.write.Ulids;
import com.mdalog.core.write.WriteException;
import com.mdalog.mcp.AskRequestSender;
import com.mdalog.mcp.IdempotencyCache;
import com.mdalog.mcp.McpProperties;
import com.mdalog.mcp.WriteQueue;
import com.mdalog.mcp.contract.EntriesContract;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The contract ops (query, fold, occurrences, referenced_in, add, commit_bundle, ask) plus the
 * internal {@code entries.ask.complete}.
 *
 * <p>Every call runs in this order: replay a live idempotency entry, validate the arguments
 * against the contract, run the handler, validate the result, cache it, publish.
 *
 * <p>Queries delegate to {@link QueryDispatcher} and {@link NamedQueryRunner}, writes to
 * {@link EntryWriter}, and reads walk the {@link EntryGraph} over the index file.
 */
public class EntriesOps {

    private static final Logger log = LoggerFactory.getLogger(EntriesOps.class);
    private static final ObjectMapper MAPPER = EntriesContract.mapper();

    /** The internal completion op, not part of the contract. */
    public static final String ASK_COMPLETE = "entries.ask.complete";
    public static final int ASK_COMPLETE_VERSION = 1;

    /** What the ask handoff broadcasts. */
    public static final String ASK_NOTIFICATION = "entries_ask_requested";

    /** The lifecycle graph a read grounds in when the call names none. */
    public static final String DEFAULT_GRAPH = "sdlc";

    /**
     * Where a replay is stamped with {@code replayed: true}. It goes in {@code _meta} beside the
     * result, since the contract's result schemas are closed objects.
     */
    public static final String META = "_meta";

    /**
     * Bundle size cap. The contract sets no {@code maxItems} on {@code entries[]} (nor a
     * {@code maxLength} on {@code content}), so both limits are enforced here as invalid-args
     * before anything is written.
     */
    public static final int MAX_BUNDLE_ENTRIES = 64;

    /**
     * Per-row content cap. {@link EntryWriter#CHUNK_MAX} limits the whole rendered row to 4096
     * bytes, so content is held to 2000, the same limit the contract puts on an
     * {@code entries.ask} question.
     */
    public static final int MAX_CONTENT_CHARS = 2_000;

    private final GraphStore store;
    private final EntriesContract contract;
    private final WriteQueue writeQueue;
    private final IdempotencyCache idempotency;
    private final AskRequestSender askSender;
    private final McpProperties properties;
    private final Consumer<Map<String, Object>> publisher;
    private final Function<Path, GitFacade> gitFactory;
    private final java.util.function.Supplier<String> newId;

    public EntriesOps(GraphStore store, EntriesContract contract, WriteQueue writeQueue, IdempotencyCache idempotency,
                   AskRequestSender askSender, McpProperties properties, Consumer<Map<String, Object>> publisher) {
        this(store, contract, writeQueue, idempotency, askSender, properties, publisher, GitFacade::new,
                () -> UUID.randomUUID().toString());
    }

    public EntriesOps(GraphStore store, EntriesContract contract, WriteQueue writeQueue, IdempotencyCache idempotency,
                   AskRequestSender askSender, McpProperties properties, Consumer<Map<String, Object>> publisher,
                   Function<Path, GitFacade> gitFactory, java.util.function.Supplier<String> newId) {
        this.store = store;
        this.contract = contract;
        this.writeQueue = writeQueue;
        this.idempotency = idempotency;
        this.askSender = askSender;
        this.properties = properties;
        this.publisher = publisher;
        this.gitFactory = gitFactory;
        this.newId = newId;
    }

    /** Op names this server answers: the contract's seven plus the internal completion op. */
    public List<String> opNames() {
        List<String> names = new ArrayList<>(contract.ops().keySet());
        names.add(ASK_COMPLETE);
        return List.copyOf(names);
    }

    /** The declared argument schema, for the tool listing. */
    public JsonNode argsSchema(String op) {
        return ASK_COMPLETE.equals(op) ? askCompleteArgsSchema() : contract.op(op).argsSchema();
    }

    public int version(String op) {
        return ASK_COMPLETE.equals(op) ? ASK_COMPLETE_VERSION : contract.op(op).version();
    }

    public long idempotencyMs(String op) {
        return ASK_COMPLETE.equals(op) ? 0 : contract.op(op).idempotencyMs();
    }

    /**
     * One op call. {@code requestId} is the idempotency key; absent means no replay.
     *
     * @throws EntriesOpException on any domain failure (invalid args, missing entry, unavailable agent)
     */
    public Object call(String op, Map<String, Object> rawArgs, Optional<String> requestId) {
        if (!ASK_COMPLETE.equals(op) && !contract.ops().containsKey(op)) {
            throw new EntriesOpException("invalid_args", "unknown op: " + op);
        }
        JsonNode args = MAPPER.valueToTree(rawArgs == null ? Map.of() : rawArgs);
        long ttl = idempotencyMs(op);
        boolean idempotent = requestId.isPresent() && ttl > 0;
        // Replay before validation: a request id that already has a reply never re-enters the handler.
        if (idempotent) {
            Optional<Object> replay = idempotency.get(requestId.get());
            if (replay.isPresent()) {
                return replay(op, replay.get());
            }
        }
        try {
            List<String> violations = ASK_COMPLETE.equals(op)
                    ? validateAskComplete(args)
                    : contract.validateArgs(op, args);
            if (!violations.isEmpty()) {
                throw new EntriesOpException("invalid_args", "arguments failed the contract schema for " + op,
                        Map.of("violations", violations));
            }
            Object result = dispatch(op, args);
            validateResult(op, result);
            if (idempotent) {
                idempotency.put(requestId.get(), result, ttl);
            }
            return result;
        } catch (EntriesOpException e) {
            // Errors are cached too, so a retry of a failed `entries.add` under the same
            // request_id cannot re-enter the write path and append a second row.
            if (idempotent) {
                idempotency.put(requestId.get(), new CachedFailure(e), ttl);
            }
            throw e;
        }
    }

    /** A cached error reply. Replaying one re-raises it; it carries no {@code replayed} stamp. */
    private record CachedFailure(EntriesOpException error) {
    }

    /**
     * Serves a cached reply. A cached result is validated like a fresh one and then stamped in
     * {@link #META}; a cached error is re-raised unstamped.
     */
    private Object replay(String op, Object entry) {
        if (entry instanceof CachedFailure failure) {
            throw failure.error();
        }
        validateResult(op, entry);
        Map<String, Object> stamped = new LinkedHashMap<>(asMap(entry));
        Map<String, Object> meta = new LinkedHashMap<>(asMap(stamped.get(META)));
        meta.put("replayed", true);
        stamped.put(META, meta);
        return stamped;
    }

    private void validateResult(String op, Object result) {
        if (ASK_COMPLETE.equals(op)) {
            return;
        }
        List<String> bad = contract.validateResult(op, MAPPER.valueToTree(result));
        if (!bad.isEmpty()) {
            throw new EntriesOpException("invalid_result", "result failed the contract schema for " + op,
                    Map.of("violations", bad));
        }
    }

    private Object dispatch(String op, JsonNode args) {
        return switch (op) {
            case "entries.query" -> query(args);
            case "entries.fold" -> fold(args);
            case "entries.occurrences" -> occurrences(args);
            case "entries.referenced_in" -> referencedIn(args);
            case "entries.add" -> add(args);
            case "entries.commit_bundle" -> commitBundle(args);
            case "entries.ask" -> ask(args);
            case ASK_COMPLETE -> askComplete(args);
            default -> throw new EntriesOpException("invalid_args", "unknown op: " + op);
        };
    }

    // -- entries.query ----------------------------------------------------------------------------

    /**
     * A {@code name} runs the named query, a {@code subcommand} runs the sub-command. Both build an
     * argv for the dispatcher, so flag parsing stays in one place.
     */
    private Object query(JsonNode args) {
        // The contract's schema cannot express "one of subcommand or name", so it is checked here.
        if (args.hasNonNull("subcommand") == args.hasNonNull("name")) {
            throw new EntriesOpException("invalid_args", "exactly one of `subcommand` or `name` must be set");
        }
        store.ensureLoaded();
        List<String> argv = new ArrayList<>();
        String graph = text(args, "graph");
        if (args.hasNonNull("name")) {
            argv.add(args.get("name").asText());
            JsonNode params = args.path("params");
            params.fieldNames().forEachRemaining(k -> argv.add(k + "=" + params.get(k).asText()));
        } else {
            String sub = args.path("subcommand").asText();
            argv.add(sub);
            switch (sub) {
                case "by-type" -> argv.add(require(args, "type", sub));
                case "by-status" -> argv.add(require(args, "status", sub));
                case "relating-to" -> {
                    argv.add(require(args, "id", sub));
                    if (args.hasNonNull("edge_type")) {
                        argv.add(args.get("edge_type").asText());
                    }
                }
                default -> argv.add(require(args, "id", sub));
            }
        }
        if (!graph.isEmpty()) {
            argv.add("--graph");
            argv.add(graph);
            // Another graph's index is built out of band. When it is missing the answer is empty
            // (null for by-id) instead of the dispatcher's "entries.json not found".
            if (!store.graph().id().equals(graph) && !otherGraphIndexExists(graph)) {
                return args.hasNonNull("subcommand") && "by-id".equals(args.get("subcommand").asText())
                        ? null : List.of();
            }
        }
        QueryResult result = dispatcher().run(argv);
        // Exit 1 with output is a clean miss (by-id prints `null`) and is returned as a result;
        // any other non-zero exit is a failure.
        boolean cleanMiss = result.exitCode() == 1 && !result.stdout().isBlank();
        if (result.exitCode() != 0 && !cleanMiss) {
            throw new EntriesOpException("query_failed", result.stderr().strip(),
                    Map.of("exit", result.exitCode(), "argv", argv));
        }
        String out = result.stdout();
        if (out.isBlank()) {
            // No output: a list form answers [] and by-id null.
            return args.hasNonNull("subcommand") && "by-id".equals(args.get("subcommand").asText()) ? null : List.of();
        }
        return Json.parse(out);
    }

    /** True when the index another graph declares is a file on disk. */
    private boolean otherGraphIndexExists(String graphId) {
        return otherGraphIndex(graphId).isPresent();
    }

    /** That index's path when it is on disk; empty when the graph declares none or it is not built. */
    private Optional<Path> otherGraphIndex(String graphId) {
        try {
            Path index = store.repoRoot().resolve(QueryRegistry.load(
                    QueryEnv.of(store.repoRoot(), Optional.empty())).indexPathFor(graphId));
            return com.mdalog.core.query.IndexFiles.current().isFile(index)
                    ? Optional.of(index) : Optional.empty();
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private QueryDispatcher dispatcher() {
        QueryEnv env = QueryEnv.of(store.repoRoot(), Optional.empty());
        return new QueryDispatcher(env, NamedQueryCatalogue::names, NamedQueryRunner::dispatch);
    }

    // -- entries.fold -----------------------------------------------------------------------------

    private Object fold(JsonNode args) {
        int depth = args.hasNonNull("depth") ? args.get("depth").asInt() : 2;
        return Fold.fold(store.entryGraph(), args.get("root").asText(), depth);
    }

    // -- entries.occurrences ----------------------------------------------------------------------

    private Object occurrences(JsonNode args) {
        return Greps.occurrences(gitFactory.apply(store.repoRoot()), store.repoRoot(), args.get("id").asText());
    }

    // -- entries.referenced_in --------------------------------------------------------------------

    private Object referencedIn(JsonNode args) {
        List<String> paths = new ArrayList<>();
        for (JsonNode p : args.path("paths")) {
            String rel = p.asText();
            Path abs = store.repoRoot().resolve(rel).normalize();
            if (!abs.equals(store.repoRoot()) && !abs.startsWith(store.repoRoot())) {
                throw new EntriesOpException("invalid_args", "path escapes repo root: " + rel);
            }
            paths.add(rel);
        }
        Optional<String> ref = args.hasNonNull("ref") ? Optional.of(args.get("ref").asText()) : Optional.empty();
        Greps.Refs found = Greps.referencedIn(gitFactory.apply(store.repoRoot()), store.repoRoot(), paths, ref);
        EntryGraph graph = store.entryGraph();
        for (Map<String, Object> r : found.refs()) {
            r.put("resolves", graph.contains(String.valueOf(r.get("entry_id"))));
            // The contract's `EntryRef` has no `ts`. The grouped view shares these maps, so this
            // removes it there too.
            r.remove("ts");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("refs", found.refs());
        out.put("by_path", found.byPath());
        return out;
    }

    // -- entries.add ------------------------------------------------------------------------------

    /** A single write, run inside the {@link WriteQueue} critical section. */
    private Object add(JsonNode args) {
        Writer writer = writer(text(args, "graph"));
        checkContentLimit(args.get("content").asText(), Optional.empty());
        AddRequest req = new AddRequest(args.get("type").asText(), args.get("content").asText(),
                args.hasNonNull("section") ? args.get("section").asText() : null,
                relationships(args.path("relationships")), args.get("workflow_id").asText(),
                Optional.empty(), "", "", "", "", false, false);
        // Malformed input the schema misses (e.g. a newline in `content`) must be invalid_args;
        // write_failed would suggest a retry could succeed.
        preflight(writer, req, Optional.empty());
        EntryWriter.Result result = writeQueue.run(() -> {
            EntryWriter.Result r = write(writer, req);
            writeQueue.advance(r.id());
            return r;
        });
        store.reload();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", result.id());
        out.put("intent_id", result.intentId());
        out.put("status", "committed");
        publish("entry.added", Map.of("id", result.id(), "type", args.get("type").asText(),
                "graph", writer.graph().id()));
        return out;
    }

    // -- entries.commit_bundle --------------------------------------------------------------------

    /**
     * One queued write for the whole bundle. Sibling placeholders {@code #N} (1-indexed) resolve to
     * the id minted for the Nth spec, in either direction.
     *
     * <p>Forward references work because a content address depends only on
     * {@code (workflow_id, seq, content)}: {@link EntryWriter#writeBundle} computes every id first,
     * resolves the placeholders, then appends all rows at once, rolling back shard, journal and
     * sidecar if it fails midway.
     */
    private Object commitBundle(JsonNode args) {
        Writer writer = writer("");
        String workflowId = args.get("workflow_id").asText();
        List<JsonNode> specs = new ArrayList<>();
        args.path("entries").forEach(specs::add);
        if (specs.size() > MAX_BUNDLE_ENTRIES) {
            throw new EntriesOpException("invalid_args",
                    "a bundle may carry at most " + MAX_BUNDLE_ENTRIES + " entries; got " + specs.size(),
                    Map.of("max", MAX_BUNDLE_ENTRIES, "got", specs.size()));
        }
        // Preflight every spec first, so an invalid bundle writes nothing.
        for (int i = 0; i < specs.size(); i++) {
            JsonNode spec = specs.get(i);
            Optional<Integer> at = Optional.of(i);
            checkContentLimit(spec.get("content").asText(), at);
            for (JsonNode rel : spec.path("relationships")) {
                String target = rel.get("target").asText();
                if (target.startsWith("#")) {
                    resolveIndex(target, specs.size(), at);
                }
            }
            preflight(writer, specRequest(spec, workflowId, id -> "entry_000000000000"), at);
        }
        // `#N` stays unresolved here; the writer derives ids from content, then asks the binder.
        List<AddRequest> authored = new ArrayList<>();
        for (JsonNode spec : specs) {
            authored.add(specRequest(spec, workflowId, placeholder -> placeholder));
        }
        EntryWriter.SiblingBinder binder = ids -> {
            List<AddRequest> resolved = new ArrayList<>();
            for (int i = 0; i < specs.size(); i++) {
                Optional<Integer> at = Optional.of(i);
                resolved.add(specRequest(specs.get(i), workflowId,
                        placeholder -> ids.get(resolveIndex(placeholder, ids.size(), at))));
            }
            return resolved;
        };
        List<EntryWriter.Result> written = writeQueue.run(() -> {
            List<EntryWriter.Result> results = writeBundle(writer, authored, binder);
            for (EntryWriter.Result r : results) {
                writeQueue.advance(r.id());
            }
            return results;
        });
        store.reload();
        List<Map<String, Object>> minted = new ArrayList<>();
        for (EntryWriter.Result r : written) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", r.id());
            row.put("intent_id", r.intentId());
            minted.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "committed");
        out.put("entries", minted);
        publish("entries.bundle_committed",
                Map.of("count", minted.size(), "ids", minted.stream().map(b -> b.get("id")).toList()));
        return out;
    }

    /** {@code #N} (1-indexed) as a 0-based index into the bundle, or invalid-args. */
    private static int resolveIndex(String placeholder, int size, Optional<Integer> spec) {
        int n;
        try {
            n = Integer.parseInt(placeholder.substring(1));
        } catch (NumberFormatException e) {
            throw invalidSpec("sibling placeholder " + placeholder + " is not #N", spec);
        }
        if (n < 1 || n > size) {
            throw invalidSpec("sibling placeholder " + placeholder + " names spec " + n
                    + " but the bundle has " + size, spec);
        }
        return n - 1;
    }

    private void checkContentLimit(String content, Optional<Integer> spec) {
        if (content.length() > MAX_CONTENT_CHARS) {
            throw invalidSpec("content is " + content.length() + " characters; the cap is "
                    + MAX_CONTENT_CHARS + " (an entry is one row)", spec);
        }
    }

    private static EntriesOpException invalidSpec(String message, Optional<Integer> spec) {
        return spec.<EntriesOpException>map(i -> new EntriesOpException("invalid_args", message, Map.of("spec", i)))
                .orElseGet(() -> new EntriesOpException("invalid_args", message));
    }

    private AddRequest specRequest(JsonNode spec, String workflowId, Function<String, String> resolvePlaceholder) {
        List<String> edges = new ArrayList<>();
        for (JsonNode rel : spec.path("relationships")) {
            String target = rel.get("target").asText();
            edges.add(rel.get("type").asText() + ":"
                    + (target.startsWith("#") ? resolvePlaceholder.apply(target) : target));
        }
        return new AddRequest(spec.get("type").asText(), spec.get("content").asText(),
                spec.hasNonNull("section") ? spec.get("section").asText() : null,
                String.join(",", edges), workflowId, Optional.empty(), "", "", "", "", false, false);
    }

    private static String relationships(JsonNode rels) {
        List<String> out = new ArrayList<>();
        for (JsonNode rel : rels) {
            out.add(rel.get("type").asText() + ":" + rel.get("target").asText());
        }
        return String.join(",", out);
    }

    /** The same writer wiring {@code mdalog add} builds. */
    private record Writer(GraphDef graph, boolean fromConfig, EntryWriter writer, Runnable stalenessGuard) {
    }

    private Writer writer(String graphId) {
        Path root = store.repoRoot();
        FileCorpus corpus = new FileCorpus(root);
        FileSink sink = new FileSink(root);
        GitFacade git = gitFactory.apply(root);
        boolean fromConfig = corpus.isFile(GraphRegistry.CONFIG_FILE);
        GraphDef def;
        try {
            def = GraphRegistry.load(corpus).resolve(Optional.of(graphId).filter(s -> !s.isEmpty()));
        } catch (ConfigException e) {
            throw new EntriesOpException("invalid_args", e.getMessage());
        }
        Path coordDir = LegacyNumberMinter.coordDirFor(git);
        LegacyNumberMinter legacy = new LegacyNumberMinter(corpus, git, System.getenv(), msg -> log.warn(msg), coordDir);
        Runnable staleness = () -> {
            if (git.isShallow() && !EntryWriter.keyedByAddress(def)) {
                legacy.refuseIfShallow();
            }
        };
        NumberMinter minter = (g, letter) -> {
            String id = legacy.nextId(g, letter);
            legacy.reserve(g, letter, Integer.parseInt(id.substring(id.lastIndexOf('-') + 1)));
            return id;
        };
        EntryWriter writer = new EntryWriter(corpus, sink, new Sha256Identity(), new SidecarSequence(corpus), minter,
                Ulids.system(), Clock.systemUTC(), Optional.of(coordDir));
        return new Writer(def, fromConfig, writer, staleness);
    }

    /**
     * The write pre-checks (flags, type, newline-free content, edge cells), run before the write
     * lock. Failures map to invalid-args.
     */
    private void preflight(Writer w, AddRequest req, Optional<Integer> spec) {
        try {
            com.mdalog.core.write.WritePreflight.checkFlags(req);
            com.mdalog.core.write.WritePreflight.plan(req, w.graph(), w.fromConfig());
        } catch (WriteException e) {
            throw invalidSpec(String.join("; ", e.stderrLines()), spec);
        }
    }

    /** The bundle write: one seq, every address up front, one append, one rollback. */
    private List<EntryWriter.Result> writeBundle(Writer w, List<AddRequest> specs, EntryWriter.SiblingBinder binder) {
        try {
            List<EntryWriter.Result> results =
                    w.writer().writeBundle(w.graph(), w.fromConfig(), specs, w.stalenessGuard(), binder);
            for (EntryWriter.Result result : results) {
                for (String warning : result.warnings()) {
                    log.warn("[entries.commit_bundle] {}", warning);
                }
            }
            return results;
        } catch (WriteException e) {
            throw new EntriesOpException("write_failed", String.join("; ", e.stderrLines()),
                    Map.of("exit", e.exitCode()));
        } catch (MintException e) {
            throw new EntriesOpException("write_failed", e.stderrLine());
        }
    }

    private EntryWriter.Result write(Writer w, AddRequest req) {
        try {
            EntryWriter.Result result = w.writer().write(w.graph(), w.fromConfig(), req, w.stalenessGuard());
            // The contract's result has no field for warnings, so they are logged.
            for (String warning : result.warnings()) {
                log.warn("[entries.add] {}", warning);
            }
            return result;
        } catch (WriteException e) {
            throw new EntriesOpException("write_failed", String.join("; ", e.stderrLines()),
                    Map.of("exit", e.exitCode()));
        } catch (MintException e) {
            throw new EntriesOpException("write_failed", e.stderrLine());
        }
    }

    // -- entries.ask / entries.ask.complete ----------------------------------------------------------

    /**
     * The two-step host handoff: ground the question in the entry and its neighbourhood, broadcast
     * the pack, block until the agent answers, then validate the answer and refuse any citation
     * the pack did not contain. No answer in time is {@code agent_unavailable}.
     */
    private Object ask(JsonNode args) {
        String entryId = args.get("entry_id").asText();
        // Ground in the requested graph; if it has no index, the entry is not found.
        String graphId = args.hasNonNull("graph") ? args.get("graph").asText() : DEFAULT_GRAPH;
        EntryGraph graph = groundingGraph(graphId, entryId);
        if (!graph.contains(entryId)) {
            throw new EntriesOpException("entry_not_found", "no entry " + entryId + " in the " + graphId + " graph");
        }
        Map<String, Object> row = graph.byId(entryId).get(0);

        // The neighbourhood, banded by how each neighbour was reached.
        Set<String> citable = new LinkedHashSet<>();
        citable.add(entryId);
        List<Map<String, Object>> context = new ArrayList<>();
        for (Object rel : listAt(row, "relationships")) {
            if (rel instanceof Map<?, ?> m && m.get("target") instanceof String target) {
                push(citable, context, target, "typed-edge", String.valueOf(m.get("type")));
            }
        }
        for (Map<String, Object> b : graph.relatingTo(entryId, Optional.empty())) {
            push(citable, context, String.valueOf(b.get("id")), "reverse-edge", "relates-to");
        }
        for (Map<String, Object> b : graph.referencing(entryId)) {
            push(citable, context, String.valueOf(b.get("id")), "reverse-edge", "references");
        }
        // The entry's own `references` that resolve are banded `reverse-edge` / `referenced-by`,
        // although the list is outbound.
        for (Object ref : listAt(row, "references")) {
            if (ref instanceof String id && graph.contains(id)) {
                push(citable, context, id, "reverse-edge", "referenced-by");
            }
        }

        String requestId = "ask_" + newId.get();
        Map<String, Object> pack = new LinkedHashMap<>();
        pack.put("request_id", requestId);
        pack.put("workflow_id", args.get("workflow_id").asText());
        pack.put("graph", graphId);
        pack.put("entry_id", entryId);
        pack.put("question", args.get("question").asText());
        pack.put("entry", groundingEntry(row));
        pack.put("context", context);

        Object completion;
        try {
            completion = askSender.request(pack, properties.getAskTimeoutMs(), properties.getAskMaxConcurrent());
        } catch (AskRequestSender.AgentUnavailableException e) {
            throw new EntriesOpException("agent_unavailable", e.getMessage());
        }
        if (completion == null) {
            throw new EntriesOpException("agent_unavailable", "no agent answered the question within the timeout");
        }
        JsonNode answer = MAPPER.valueToTree(asMap(completion).get("answer"));
        List<String> bad = contract.validateResult("entries.ask", answer);
        if (!bad.isEmpty()) {
            throw new EntriesOpException("ask_invalid", "agent answer failed AskAnswer validation",
                    Map.of("violations", bad));
        }
        List<String> ungrounded = new ArrayList<>();
        for (JsonNode citation : answer.path("citations")) {
            if (!citable.contains(citation.asText())) {
                ungrounded.add(citation.asText());
            }
        }
        if (!ungrounded.isEmpty()) {
            throw new EntriesOpException("ask_invalid", "agent cited ids that were not in the grounding pack",
                    Map.of("ungrounded", ungrounded));
        }
        return MAPPER.convertValue(answer, Map.class);
    }

    /**
     * The five row fields sent in the pack. The full index row would broadcast more of the graph
     * to every session than the question needs.
     */
    private static Map<String, Object> groundingEntry(Map<String, Object> row) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("id", row.get("id"));
        entry.put("type", row.get("type"));
        entry.put("status", row.get("status"));
        entry.put("content", row.get("content"));
        entry.put("relationships", listAt(row, "relationships"));
        return entry;
    }

    private static void push(Set<String> citable, List<Map<String, Object>> context, String id, String band, String rel) {
        if (!citable.add(id)) {
            return;
        }
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("id", id);
        entry.put("band", band);
        entry.put("rel", rel);
        context.add(entry);
    }

    private static List<?> listAt(Map<String, Object> row, String field) {
        return row.get(field) instanceof List<?> l ? l : List.of();
    }

    /**
     * The graph the call named. Another graph's index is built out of band; when it is not on disk
     * the entry cannot be grounded.
     */
    private EntryGraph groundingGraph(String graphId, String entryId) {
        if (graphId.equals(store.graph().id())) {
            return store.entryGraph();
        }
        return otherGraphIndex(graphId)
                .map(IndexStore::load)
                .orElseThrow(() -> new EntriesOpException("entry_not_found",
                        "no " + graphId + " graph wired to ground " + entryId));
    }

    /** Releases the parked {@code entries.ask}. Unknown ids are ignored. */
    private Object askComplete(JsonNode args) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("answer", MAPPER.convertValue(args.get("answer"), Map.class));
        askSender.complete(args.get("request_id").asText(), payload);
        return Map.of("ok", true);
    }

    /**
     * {@code entries.ask.complete}'s argument schema. The op is internal and not in the contract;
     * its {@code answer} uses the {@code entries.ask} result schema.
     */
    private JsonNode askCompleteArgsSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("request_id", Map.of("type", "string", "minLength", 1));
        properties.put("answer", MAPPER.convertValue(contract.op("entries.ask").resultSchema(), Map.class));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", List.of("request_id", "answer"));
        schema.put("additionalProperties", false);
        return MAPPER.valueToTree(schema);
    }

    private List<String> validateAskComplete(JsonNode args) {
        if (!args.hasNonNull("request_id") || args.get("request_id").asText().isEmpty()) {
            return List.of("request_id: must be a non-empty string");
        }
        if (!args.hasNonNull("answer")) {
            return List.of("answer: is required");
        }
        return contract.validateResult("entries.ask", args.get("answer"));
    }

    // -- helpers -------------------------------------------------------------------------------

    /**
     * Publishes a frame on the contract's {@code entries/graph} channel, one channel for the whole
     * repo (sent as a logging notification, see McpNotifications).
     */
    private void publish(String type, Map<String, Object> summary) {
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("channel", "entries/graph");
        frame.put("type", type);
        frame.put("summary", summary);
        try {
            publisher.accept(frame);
        } catch (RuntimeException e) {
            log.debug("[entries] publish dropped: {}", e.toString());
        }
    }

    private static String require(JsonNode args, String field, String subcommand) {
        if (!args.hasNonNull(field)) {
            throw new EntriesOpException("invalid_args", subcommand + " requires " + field);
        }
        return args.get(field).asText();
    }

    private static String text(JsonNode args, String field) {
        return args.hasNonNull(field) ? args.get(field).asText() : "";
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }
}
