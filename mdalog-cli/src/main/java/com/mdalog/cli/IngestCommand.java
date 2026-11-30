package com.mdalog.cli;

import com.mdalog.cli.ingest.ExternalReranker;
import com.mdalog.core.config.ConfigException;
import com.mdalog.core.ingest.AnchorCandidates;
import com.mdalog.core.ingest.IngestOp;
import com.mdalog.core.ingest.ConfirmQueue;
import com.mdalog.core.ingest.TypeCandidates;
import com.mdalog.core.io.Json;
import com.mdalog.core.store.GraphStore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * {@code mdalog ingest --corpus-id <slug> --reranker-cmd <cmd> [<file>]}: the CLI entry point onto
 * {@link IngestOp} for use without an MCP client. mdalog-cli stays free of the Anthropic SDK (root
 * pom.xml), so {@code --reranker-cmd} names an external program that {@link ExternalReranker} runs
 * once per decision.
 *
 * <p>The confirm queue is fresh per invocation, so a segment that needs review comes back in
 * {@code pending} and is not tracked further; confirming or rejecting one is MCP-only
 * (entries.ingest_confirm / entries.ingest_reject).
 */
@Command(name = "ingest",
        mixinStandardHelpOptions = true,
        description = "Segment a corpus document, type+anchor each segment via an external reranker, and write what's confident.")
public final class IngestCommand implements Callable<Integer> {

    @Parameters(index = "0", arity = "0..1", paramLabel = "<file>", description = "The corpus document to ingest (default: stdin).")
    Path file;

    @Option(names = "--corpus-id", paramLabel = "<slug>",
            description = "A slug identifying the corpus; seeds the ingest-<corpus-id>-<suffix> workflow id.")
    String corpusId;

    @Option(names = "--reranker-cmd", paramLabel = "<cmd>",
            description = "Shell command run once per type/anchor decision; see ExternalReranker's javadoc for its stdin/stdout JSON contract.")
    String rerankerCmd;

    @Option(names = "--reranker-timeout", paramLabel = "<seconds>", defaultValue = "30",
            description = "Seconds to wait for one --reranker-cmd call (default 30).")
    long rerankerTimeout;

    @Option(names = "--graph", paramLabel = "<id>",
            description = "Graph id from <scope>/mdalog.config.json (default: the single or default graph).")
    String graph;

    @Option(names = "--samples", paramLabel = "<n>", defaultValue = "3", description = "Self-consistency samples per decision (default 3).")
    int samples;

    @Option(names = "--min-score", paramLabel = "<0..1>", defaultValue = "0.5", description = "Confidence floor for auto-accept (default 0.5).")
    double minScore;

    @Option(names = "--min-margin", paramLabel = "<0..1>", defaultValue = "0.2",
            description = "Required margin over the runner-up for auto-accept (default 0.2).")
    double minMargin;

    @Option(names = "--top-k", paramLabel = "<n>", defaultValue = "5", description = "Anchor candidate shortlist size (default 5).")
    int topK;

    @Option(names = "--scope", paramLabel = "<root>", description = "Repo root (default: current directory).")
    Path scope;

    @Override
    public Integer call() {
        if (corpusId == null || corpusId.isBlank()) {
            System.err.println("{\"error\":\"--corpus-id required\"}");
            return 2;
        }
        if (rerankerCmd == null || rerankerCmd.isBlank()) {
            System.err.println("{\"error\":\"--reranker-cmd required\"}");
            return 2;
        }
        Path root = (scope == null ? Path.of("") : scope).toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            System.err.println("{\"error\":\"scope does not exist\",\"details\":{\"scope\":" + Json.compact(root.toString()) + "}}");
            return 2;
        }

        String text;
        try {
            text = file == null ? new String(System.in.readAllBytes(), StandardCharsets.UTF_8) : Files.readString(file);
        } catch (IOException e) {
            System.err.println("{\"error\":" + Json.compact("cannot read input: " + e.getMessage()) + "}");
            return 2;
        }
        if (text.isBlank()) {
            System.err.println("{\"error\":\"no input text (empty file or stdin)\"}");
            return 2;
        }

        try {
            GraphStore store = new GraphStore(root, Optional.ofNullable(graph));
            ExternalReranker reranker = new ExternalReranker(rerankerCmd, rerankerTimeout);
            IngestOp op = new IngestOp(store, reranker, new Random(), new ConfirmQueue<>());
            IngestOp.Request req = new IngestOp.Request(graph == null ? "" : graph, corpusId, text, samples, minScore, minMargin, topK);
            IngestOp.Result result = op.run(req);
            System.out.println(Json.compact(resultTree(result)));
            return 0;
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

    private static Map<String, Object> resultTree(IngestOp.Result result) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("workflow_id", result.workflowId());
        List<Object> written = new ArrayList<>();
        for (IngestOp.Written w : result.written()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", w.id());
            m.put("identity", w.identity());
            m.put("type", w.type());
            w.anchorEntryId().ifPresent(id -> m.put("anchor_entry_id", id));
            written.add(m);
        }
        out.put("written", written);
        List<Object> pending = new ArrayList<>();
        for (IngestOp.Pending p : result.pending()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("segment_text", p.segmentText());
            m.put("reason", p.reason());
            List<Object> types = new ArrayList<>();
            for (TypeCandidates.Candidate c : p.typeCandidates()) {
                types.add(Map.of("type", c.type(), "score", c.score()));
            }
            m.put("type_candidates", types);
            List<Object> anchors = new ArrayList<>();
            for (AnchorCandidates.Candidate c : p.anchorCandidates()) {
                anchors.add(Map.of("entry_id", c.entryId(), "score", c.score()));
            }
            m.put("anchor_candidates", anchors);
            pending.add(m);
        }
        out.put("pending", pending);
        return out;
    }
}
