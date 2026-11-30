package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import com.mdalog.core.query.QueryArgs;
import com.mdalog.core.query.QueryDispatcher;
import com.mdalog.core.query.QueryException;
import com.mdalog.core.query.QueryRegistry;
import com.mdalog.core.query.QueryResult;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Runs a named query after {@link QueryDispatcher} has parsed flags, resolved the index and
 * checked it exists. In order: the cross-graph union for {@code entries.retractions}, the param
 * loop (exit 2 or 3), the program (a jq error becomes an {@code ok:false} envelope, exit 2), the
 * summary projection unless {@code --full}, and the envelope (exit 0).
 */
public final class NamedQueryRunner {

    /**
     * @param args     the raw {@code key=value} arguments in order
     * @param display  the index path as the caller wrote it (jq names it in a runtime error)
     * @param file     the same path resolved; an existing regular file
     * @param explicit {@code --entries} or {@code --graph} was given, so no cross-graph union
     * @param full     {@code --full}: skip the summary projection
     * @param registry the dispatcher's registry, loaded on first use; unreadable is a {@link QueryException}
     */
    public record Request(NamedQuery query, List<String> args, String display, Path file, boolean explicit, boolean full,
                          Supplier<QueryRegistry> registry) {
    }

    private NamedQueryRunner() {
    }

    /**
     * The {@link QueryDispatcher.NamedQueryHook}: a catalogue name runs, anything else stays empty
     * so the dispatcher answers with its {@code unknown named query} envelope.
     */
    public static Optional<QueryResult> dispatch(String name, List<String> params, QueryArgs args, String entriesFile, Path file,
                                                 Supplier<QueryRegistry> registry) {
        return NamedQueryCatalogue.byName(name)
                .map(q -> run(new Request(q, params, entriesFile, file, args.graphExplicit, args.full, registry)));
    }

    /** What the process would have written: exit code, stdout and stderr. */
    public static QueryResult run(Request req) {
        StringBuilder err = new StringBuilder();
        try {
            QueryResult r = dispatch(req, err);
            return new QueryResult(r.exitCode(), r.stdout(), err.toString());
        } catch (QueryExit e) {
            return new QueryResult(e.code(), "", err + e.stderr());
        }
    }

    /** An {@code ok:false} envelope on stdout, with exit 2. */
    private static QueryResult failed(NamedQuery query, Map<String, String> params, String message) {
        return new QueryResult(2, Envelope.render(Envelope.error(query.name(), params, message)), "");
    }

    private static QueryResult dispatch(Request req, StringBuilder err) {
        NamedQuery query = req.query();
        IndexView index;
        try {
            index = IndexLoader.load(req.file(), req.display());
        } catch (JqError e) {
            // Report the parse failure only after the params are checked; an empty view stands in
            // for the unreadable index during address resolution.
            index = IndexView.empty(req.display());
            Map<String, String> params = Params.parse(req.args(), index).envelope();
            for (String p : query.params()) {
                if (!params.containsKey(p)) { // jq compiles before it reads: the missing param is what it reports
                    return failed(query, params, query.missingParamMessage());
                }
            }
            return failed(query, params, e.getMessage());
        }
        if (!req.explicit() && NamedQueryCatalogue.isCrossGraph(query.name())) {
            Optional<IndexView> merged = mergeAllGraphs(req.registry(), err);
            if (merged.isPresent()) {
                index = merged.get();
            }
        }

        Params.Parsed parsed = Params.parse(req.args(), index);
        Map<String, String> params = parsed.envelope();
        for (String p : query.params()) {
            if (!params.containsKey(p)) {
                return failed(query, params, query.missingParamMessage());
            }
        }
        JsonNode data;
        if (index.isEmpty()) {
            data = null; // no input: the program runs zero times, so data is null
        } else {
            try {
                data = query.run(index, parsed.bindings());
            } catch (JqError e) {
                String message = e.located() ? e.getMessage()
                        : "jq: error (at " + index.displayPath() + ":" + index.line() + "): " + e.getMessage();
                return failed(query, params, message);
            }
            if (!req.full()) {
                data = SummaryProjection.apply(data);
            }
        }
        return new QueryResult(0, Envelope.render(Envelope.ok(query.name(), params, data)), "");
    }

    /**
     * The union of every registered graph's index that exists on disk, in sorted graph-id order.
     * Empty when no index is built, a part does not load, or the registry cannot be read (its error
     * goes to stderr); the caller then keeps the default file.
     */
    static Optional<IndexView> mergeAllGraphs(Supplier<QueryRegistry> registry, StringBuilder err) {
        List<Path> files;
        try {
            files = registry.get().existingIndexes();
        } catch (QueryException e) {
            err.append(e.stderr()).append('\n');
            return Optional.empty();
        }
        List<IndexView> parts = new ArrayList<>();
        for (Path f : files) {
            try {
                parts.add(IndexLoader.load(f, f.toString()));
            } catch (RuntimeException e) {
                return Optional.empty(); // a part that does not load: the default index is kept
            }
        }
        return parts.isEmpty() ? Optional.empty() : Optional.of(IndexLoader.merged(parts));
    }
}
