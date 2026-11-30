package com.mdalog.core.ingest;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.identity.Sha256Identity;
import com.mdalog.core.identity.SidecarSequence;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.io.FileSink;
import com.mdalog.core.io.GitFacade;
import com.mdalog.core.mint.LegacyNumberMinter;
import com.mdalog.core.mint.NumberMinter;
import com.mdalog.core.model.Entry;
import com.mdalog.core.model.Edge;
import com.mdalog.core.store.GraphStore;
import com.mdalog.core.write.EntryWriter;
import com.mdalog.core.write.Ulids;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Random;

/**
 * Runs the {@code ingest} pipeline (segment, type and anchor, connect, confirm) over one document
 * against one graph. Confident results are written through {@link IngestWriter}; the rest wait in
 * a {@link ConfirmQueue} for {@link #confirm} or {@link #reject}. It sits outside the
 * {@code entries.*} contract because no pinned spec covers it. The only model dependency is the
 * {@link Reranker} interface; concrete rerankers live in mdalog-mcp and mdalog-cli.
 */
public final class IngestOp {

    public record Request(String graphId, String corpusId, String text, int samples, double minScore,
                          double minMargin, int topK) {
        public Request {
            if (samples < 1) {
                throw new IllegalArgumentException("samples must be at least 1, got " + samples);
            }
        }
    }

    /** @param anchorEntryId empty means either no anchor or none was written for it (see {@link Pending}) */
    public record Written(String id, String identity, String type, Optional<String> anchorEntryId) {
    }

    /** @param queueId the id {@link #confirm}/{@link #reject} take to act on this entry later */
    public record Pending(String queueId, String segmentText, String reason,
                          List<TypeCandidates.Candidate> typeCandidates,
                          List<AnchorCandidates.Candidate> anchorCandidates) {
    }

    public record Result(String workflowId, List<Written> written, List<Pending> pending) {
    }

    private final GraphStore store;
    private final Reranker reranker;
    private final Random random;
    private final ConfirmQueue<PendingIngest> confirmQueue;

    public IngestOp(GraphStore store, Reranker reranker, Random random, ConfirmQueue<PendingIngest> confirmQueue) {
        this.store = store;
        this.reranker = reranker;
        this.random = random;
        this.confirmQueue = confirmQueue;
    }

    public Result run(Request req) {
        store.ensureLoaded();
        GraphDef graph = store.graph();
        List<Entry> corpusEntries = store.snapshot().map(env -> env.entries()).orElse(List.of());
        String workflowId = WorkflowIds.forCorpus(req.corpusId(), random);
        IngestWriter writer = newWriter(graph);

        List<Written> written = new ArrayList<>();
        List<Pending> pending = new ArrayList<>();
        for (Segmenter.Segment segment : Segmenter.segment(req.text())) {
            List<TypeCandidates.Candidate> typeRanked = TypeCandidates.rank(segment.text(), graph);
            SelfConsistency.Result typeResult = SelfConsistency.sample(reranker, segment.text(),
                    typeRanked.stream().map(c -> new Reranker.Candidate(c.type(), c.type())).toList(), req.samples());

            List<AnchorCandidates.Candidate> anchorRanked = AnchorCandidates.rank(segment.text(), corpusEntries, req.topK());
            SelfConsistency.Result anchorResult = SelfConsistency.sample(reranker, segment.text(),
                    anchorRanked.stream().map(c -> new Reranker.Candidate(c.entryId(), contentOf(corpusEntries, c.entryId())))
                            .toList(), req.samples());

            if (typeResult.candidateId().isEmpty()
                    || Confidence.classify(typeResult.voteShares(), req.minScore(), req.minMargin()) == Confidence.Decision.NEEDS_REVIEW) {
                pending.add(park(workflowId, segment.text(), "type undetermined or ambiguous", typeRanked, anchorRanked));
                continue;
            }
            if (Confidence.classify(anchorResult.voteShares(), req.minScore(), req.minMargin()) == Confidence.Decision.NEEDS_REVIEW) {
                pending.add(park(workflowId, segment.text(), "anchor ambiguous", typeRanked, anchorRanked));
                continue;
            }

            Optional<Edge> anchorEdge = anchorResult.candidateId().map(id -> Edge.of("references", id));
            IngestDecision decision = new IngestDecision(typeResult.candidateId().get(), segment.text(),
                    Optional.empty(), anchorEdge);
            EntryWriter.Result r = writer.write(decision, workflowId);
            written.add(new Written(r.id(), r.identity(), decision.type(), anchorEdge.map(Edge::target)));
        }
        if (!written.isEmpty()) {
            store.reload();
        }
        return new Result(workflowId, List.copyOf(written), List.copyOf(pending));
    }

    /**
     * Writes the human's type and anchor for a parked segment, then marks it {@code APPROVED}.
     * They need not match the reranker's suggestion; the write path validates the type as
     * {@code mdalog add} does.
     */
    public Written confirm(String queueId, String type, Optional<String> anchorEntryId, String note) {
        ConfirmQueue.Entry<PendingIngest> entry = confirmQueue.find(queueId)
                .orElseThrow(() -> new NoSuchElementException(queueId));
        if (entry.status() != ConfirmQueue.Status.PENDING_REVIEW) {
            throw new IllegalStateException(queueId + " is " + entry.status() + ", not pending review");
        }

        GraphDef graph = store.graph();
        IngestWriter writer = newWriter(graph);
        Optional<Edge> anchorEdge = anchorEntryId.map(id -> Edge.of("references", id));
        IngestDecision decision = new IngestDecision(type, entry.payload().segmentText(), Optional.empty(), anchorEdge);
        EntryWriter.Result r = writer.write(decision, entry.payload().workflowId());

        confirmQueue.approve(queueId, note);
        store.reload();
        return new Written(r.id(), r.identity(), type, anchorEdge.map(Edge::target));
    }

    /** Marks a parked segment {@code REJECTED} without writing anything. */
    public ConfirmQueue.Entry<PendingIngest> reject(String queueId, String note) {
        return confirmQueue.reject(queueId, note);
    }

    /** Segments still awaiting {@link #confirm} or {@link #reject}, across every {@link #run} call. */
    public List<Pending> pendingReviews() {
        List<Pending> out = new ArrayList<>();
        for (ConfirmQueue.Entry<PendingIngest> entry : confirmQueue.pending()) {
            out.add(toPending(entry));
        }
        return out;
    }

    private Pending park(String workflowId, String segmentText, String reason,
                         List<TypeCandidates.Candidate> typeCandidates, List<AnchorCandidates.Candidate> anchorCandidates) {
        PendingIngest payload = new PendingIngest(workflowId, segmentText, reason, typeCandidates, anchorCandidates);
        ConfirmQueue.Entry<PendingIngest> entry = confirmQueue.submit(payload, Confidence.Decision.NEEDS_REVIEW);
        return toPending(entry);
    }

    private static Pending toPending(ConfirmQueue.Entry<PendingIngest> entry) {
        PendingIngest p = entry.payload();
        return new Pending(entry.id(), p.segmentText(), p.reason(), p.typeCandidates(), p.anchorCandidates());
    }

    private static String contentOf(List<Entry> entries, String id) {
        for (Entry b : entries) {
            if (b.id().equals(id)) {
                return b.content();
            }
        }
        return "";
    }

    private boolean isFromConfig() {
        return new FileCorpus(store.repoRoot()).isFile(GraphRegistry.CONFIG_FILE);
    }

    private IngestWriter newWriter(GraphDef graph) {
        return new IngestWriter(entryWriter(graph), graph, isFromConfig());
    }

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
