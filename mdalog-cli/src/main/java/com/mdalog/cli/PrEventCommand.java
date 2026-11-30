package com.mdalog.cli;

import com.mdalog.core.config.ConfigException;
import com.mdalog.core.ingest.LinkedPrEvent;
import com.mdalog.core.ingest.LinkedPrEventOp;
import com.mdalog.core.io.Json;
import com.mdalog.core.store.GraphStore;
import com.mdalog.core.write.WriteException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * {@code mdalog pr-event --type <t> --content <text> --reference <entry-id> --source-revision <rev>}:
 * the CLI entry point onto {@link LinkedPrEventOp}. A consumer that already knows an event's type,
 * target entry and source revision writes it through the same write path as {@code mdalog add},
 * with no reranker or LLM credential. Replaying the same
 * {@code --reference}/{@code --source-revision} pair is a no-op.
 */
@Command(name = "pr-event",
        mixinStandardHelpOptions = true,
        description = "Write an explicitly-linked PR event straight through the deterministic write path (no model call).")
public final class PrEventCommand implements Callable<Integer> {

    @Option(names = "--type", paramLabel = "<t>", description = "The graph's declared type for the new entry.")
    String type;

    @Option(names = "--content", paramLabel = "<text>", description = "The row body.")
    String content;

    @Option(names = "--reference", paramLabel = "<entry-id>",
            description = "The existing entry id this event links to; becomes a references edge.")
    String reference;

    @Option(names = "--source-revision", paramLabel = "<rev>",
            description = "A stable revision key for the external event (e.g. a commit SHA); the replay/idempotency key together with --reference.")
    String sourceRevision;

    @Option(names = "--graph", paramLabel = "<id>",
            description = "Graph id from <scope>/mdalog.config.json (default: the single or default graph).")
    String graph;

    @Option(names = "--scope", paramLabel = "<root>", description = "Repo root (default: current directory).")
    Path scope;

    @Override
    public Integer call() {
        Path root = (scope == null ? Path.of("") : scope).toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            System.err.println("{\"error\":\"scope does not exist\",\"details\":{\"scope\":" + Json.compact(root.toString()) + "}}");
            return 2;
        }

        try {
            LinkedPrEvent event = new LinkedPrEvent(type, content, reference, sourceRevision);
            GraphStore store = new GraphStore(root, Optional.ofNullable(graph));
            LinkedPrEventOp op = new LinkedPrEventOp(store);
            LinkedPrEventOp.Result result = op.run(event);
            System.out.println(Json.compact(resultTree(result)));
            return 0;
        } catch (WriteException e) {
            for (String line : e.stderrLines()) {
                System.err.println(line);
            }
            return e.exitCode();
        } catch (ConfigException e) {
            System.err.println(e.envelope());
            return 2;
        } catch (IllegalArgumentException e) {
            System.err.println("{\"error\":" + Json.compact(e.getMessage()) + "}");
            return 2;
        } catch (RuntimeException e) {
            System.err.println("{\"error\":" + Json.compact(e.getMessage() == null ? e.toString() : e.getMessage()) + "}");
            return 3;
        }
    }

    private static Map<String, Object> resultTree(LinkedPrEventOp.Result result) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("workflow_id", result.workflowId());
        if (result.written().isPresent()) {
            LinkedPrEventOp.Written w = result.written().get();
            out.put("status", "written");
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", w.id());
            entry.put("identity", w.identity());
            entry.put("type", w.type());
            entry.put("anchor_entry_id", w.anchorEntryId());
            out.put("entry", entry);
        } else {
            out.put("status", "already_processed");
        }
        return out;
    }
}
