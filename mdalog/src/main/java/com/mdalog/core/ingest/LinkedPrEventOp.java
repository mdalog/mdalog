package com.mdalog.core.ingest;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.grammar.Ids;
import com.mdalog.core.identity.Sha256Identity;
import com.mdalog.core.identity.SidecarSequence;
import com.mdalog.core.inputs.IdentitySidecar;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.io.FileSink;
import com.mdalog.core.io.GitFacade;
import com.mdalog.core.io.Json;
import com.mdalog.core.mint.LegacyNumberMinter;
import com.mdalog.core.mint.NumberMinter;
import com.mdalog.core.model.Entry;
import com.mdalog.core.model.Edge;
import com.mdalog.core.model.EdgeType;
import com.mdalog.core.store.GraphStore;
import com.mdalog.core.write.AddRequest;
import com.mdalog.core.write.EntryWriter;
import com.mdalog.core.write.Ulids;
import com.mdalog.core.write.WritePreflight;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Writes a {@link LinkedPrEvent} straight through {@link IngestWriter}, with no segmenting,
 * ranking or {@link Reranker} call.
 *
 * <p>Replays are detected by a marker file holding the {@code (reference, sourceRevision)} pair
 * last written under a workflow id. The workflow id alone is not enough, because its hash suffix
 * can collide between revisions. The marker is checked after {@link WritePreflight#plan}, so a
 * replay with an invalid payload is still rejected.
 *
 * <p>The check and the write are not atomic: two concurrent replays of the same event can both
 * write. Sequential replay is safe.
 */
public final class LinkedPrEventOp {

    /** @param anchorEntryId the validated {@link LinkedPrEvent#reference()}, always present here */
    public record Written(String id, String identity, String type, String anchorEntryId) {
    }

    /** @param written empty means the {@code (reference, sourceRevision)} pair was already written: a no-op */
    public record Result(String workflowId, Optional<Written> written) {
    }

    private final GraphStore store;

    public LinkedPrEventOp(GraphStore store) {
        this.store = store;
    }

    public Result run(LinkedPrEvent event) {
        store.ensureLoaded();
        GraphDef graph = store.graph();
        List<Entry> entries = store.snapshot().map(env -> env.entries()).orElse(List.of());
        String reference = Ids.normalize(event.reference());
        if (!exists(entries, reference)) {
            throw new IllegalArgumentException(
                    "reference does not name an existing entry: " + event.reference());
        }

        String workflowId = WorkflowIds.forPrEvent(reference, event.sourceRevision());
        Edge anchor = Edge.of(EdgeType.REFERENCES.wire(), reference);

        // Validate before the replay check so an invalid replay is rejected, not reported as already processed.
        AddRequest req = AddRequest.of(event.type(), event.content(), workflowId)
                .withRelationships(anchor.type() + ":" + anchor.target());
        WritePreflight.plan(req, graph, isFromConfig());

        FileSink sink = new FileSink(store.repoRoot());
        String markerPath = replayMarkerPath(workflowId);
        String marker = replayMarker(reference, event.sourceRevision());
        if (sink.read(markerPath).filter(marker::equals).isPresent()) {
            // Already written for this (reference, sourceRevision) pair.
            return new Result(workflowId, Optional.empty());
        }

        IngestDecision decision = new IngestDecision(event.type(), event.content(), Optional.empty(), Optional.of(anchor));
        IngestWriter writer = newWriter(graph);
        EntryWriter.Result r = writer.write(decision, workflowId);
        sink.write(markerPath, marker);
        store.reload();
        return new Result(workflowId, Optional.of(new Written(r.id(), r.identity(), event.type(), reference)));
    }

    /**
     * A non-{@code .jsonl} name under the identity sidecar directory, so {@link IdentitySidecar#load}
     * never scans it as a sidecar record.
     */
    private static String replayMarkerPath(String workflowId) {
        return IdentitySidecar.dir() + "/" + workflowId + ".pr-event-replay";
    }

    /** The replay key stored in a marker file: the canonical reference and the source revision. */
    private static String replayMarker(String reference, String sourceRevision) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("reference", reference);
        m.put("source_revision", sourceRevision);
        return Json.compact(m);
    }

    private static boolean exists(List<Entry> entries, String reference) {
        String canonical = Ids.normalize(reference);
        for (Entry b : entries) {
            if (b.id().equals(reference) || b.id().equals(canonical)) {
                return true;
            }
        }
        return false;
    }

    private boolean isFromConfig() {
        return new FileCorpus(store.repoRoot()).isFile(GraphRegistry.CONFIG_FILE);
    }

    private IngestWriter newWriter(GraphDef graph) {
        return new IngestWriter(entryWriter(graph), graph, isFromConfig());
    }

    /** Same construction as {@code IngestOp.entryWriter}, duplicated so the two classes can change independently. */
    private EntryWriter entryWriter(GraphDef graph) {
        Path root = store.repoRoot();
        FileCorpus corpus = new FileCorpus(root);
        FileSink sink = new FileSink(root);
        GitFacade git = new GitFacade(root);
        Path coordDir = LegacyNumberMinter.coordDirFor(git);
        LegacyNumberMinter legacy = new LegacyNumberMinter(corpus, git, System.getenv(), msg -> { }, coordDir);
        if (git.isShallow() && !EntryWriter.keyedByAddress(graph)) {
            legacy.refuseIfShallow();
        }
        NumberMinter minter = (g, letter) -> {
            String id = legacy.nextId(g, letter);
            legacy.reserve(g, letter, Integer.parseInt(id.substring(id.lastIndexOf('-') + 1)));
            return id;
        };
        return new EntryWriter(corpus, sink, new Sha256Identity(), new SidecarSequence(corpus), minter,
                Ulids.system(), Clock.systemUTC(), Optional.of(coordDir));
    }
}
