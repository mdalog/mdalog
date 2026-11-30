package com.mdalog.core.write;

import com.mdalog.core.config.ConfigException;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.identity.IdentityEncoder;
import com.mdalog.core.identity.SequenceSource;
import com.mdalog.core.index.IndexBuilder;
import com.mdalog.core.inputs.IdentitySidecar;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.io.Json;
import com.mdalog.core.io.Sink;
import com.mdalog.core.mint.NumberMinter;
import com.mdalog.core.model.Entry;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * {@code mdalog add}: the write path. Flag checks, the caller's staleness guard and the plan run
 * first and fail with exit 2 before anything is written. The shard header is seeded before the
 * {@link AssignLock} is taken, so a refused pre-check can still leave a header-only shard. Under
 * the lock: the snapshot check, the content address (which is the row id on the sdlc graph), the
 * intent envelope, the row, the event line, and last the identity sidecar record.
 */
public final class EntryWriter {

    /** The stdout result and the advisory stderr lines (never an exit code). */
    public record Result(String id, String intentId, String identity, List<String> warnings) {

        /** The stdout line: {@code {"id","intent_id","status":"committed","identity"}}. */
        public String stdoutJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("intent_id", intentId);
            m.put("status", "committed");
            m.put("identity", identity);
            return Json.compact(m);
        }
    }

    public static final int CHUNK_MAX = 4096;

    private final Corpus corpus;
    private final Sink sink;
    private final IdentityEncoder encoder;
    private final SequenceSource sequences;
    private final NumberMinter minter;
    private final Ulids ulids;
    private final Clock clock;
    private final Optional<Path> coordDir;

    /**
     * @param coordDir where the mutex lives ({@code <git common dir>/mdalog}, else {@code docs});
     *                 empty runs unlocked (tests)
     */
    public EntryWriter(Corpus corpus, Sink sink, IdentityEncoder encoder, SequenceSource sequences, NumberMinter minter,
                     Ulids ulids, Clock clock, Optional<Path> coordDir) {
        this.corpus = corpus;
        this.sink = sink;
        this.encoder = encoder;
        this.sequences = sequences;
        this.minter = minter;
        this.ulids = ulids;
        this.clock = clock;
        this.coordDir = coordDir;
    }

    /** Whether rows are keyed by content address instead of a minted number (only the sdlc graph). */
    public static boolean keyedByAddress(GraphDef graph) {
        return GraphRegistry.SDLC.equals(graph.id());
    }

    /**
     * @param fromConfig whether {@code graph} came from {@code mdalog.config.json}
     * @throws WriteException with the exit code and stderr lines to print
     * @throws com.mdalog.core.mint.MintException when a numbered graph cannot mint (exit 3)
     */
    public Result write(GraphDef graph, boolean fromConfig, AddRequest req) {
        return write(graph, fromConfig, req, () -> { });
    }

    /**
     * @param stalenessGuard the shallow-clone guard, run after the flag checks; a
     *                       {@link com.mdalog.core.mint.MintException} from it is exit 3
     */
    public Result write(GraphDef graph, boolean fromConfig, AddRequest req, Runnable stalenessGuard) {
        WritePreflight.checkFlags(req);
        stalenessGuard.run();
        WritePreflight.Plan plan = WritePreflight.plan(req, graph, fromConfig);
        boolean addressKeyed = keyedByAddress(graph);
        if (req.nativeRecord() && !addressKeyed) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("graph", graph.id());
            throw WriteException.invocation("--native requires an address-keyed graph (sdlc); this graph still mints numbered ids", d);
        }

        String workflowId = req.workflowId();
        String workflowDir = req.workflowDir().orElse(".workflow/" + workflowId);
        String shardFile = graph.shardDir() + "/" + workflowId + ".md";
        try {
            sink.mkdirs(graph.shardDir());
        } catch (RuntimeException e) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("path", sink.absolute(graph.shardDir()));
            throw WriteException.infra("could not create shard dir", d);
        }
        if (!sink.exists(shardFile)) {
            sink.write(shardFile, MarkdownRow.shardHeader(workflowId));
        }

        if (coordDir.isPresent()) {
            try (AssignLock lock = AssignLock.acquire(coordDir.get())) {
                return locked(graph, plan, req, workflowId, workflowDir, shardFile, addressKeyed);
            }
        }
        return locked(graph, plan, req, workflowId, workflowDir, shardFile, addressKeyed);
    }

    private Result locked(GraphDef graph, WritePreflight.Plan plan, AddRequest req, String workflowId,
                          String workflowDir, String shardFile, boolean addressKeyed) {
        if (plan.needsSnapshot()) {
            WritePreflight.check(plan, snapshot(graph));
        }

        int seq = sequences.nextSeq(workflowId);
        String identity = encoder.address(workflowId, seq, plan.content());
        Map<String, Object> sidecar = new LinkedHashMap<>();
        sidecar.put("hash", identity);
        sidecar.put("id", "");
        sidecar.put("workflow_id", workflowId);
        sidecar.put("seq", seq);
        sidecar.put("type", plan.typeName());
        String sidecarLine = Json.compact(sidecar);
        String sidecarFile = IdentitySidecar.dir() + "/" + workflowId + ".jsonl";

        String id = addressKeyed ? identity : minter.nextId(graph, plan.typeLetter());
        EntryRecord record = new EntryRecord(id, plan.typeName(), EntryRecord.statusFor(plan.typeName()),
                plan.content(), plan.section(), plan.edges());
        String row = MarkdownRow.render(record);

        EventJournal journal = new EventJournal(sink, ulids, clock, workflowDir);
        // Without the rollback a row could land while its sidecar line fails, and the next write
        // would reuse this sequence, giving two rows the same content address.
        Rollback rollback = Rollback.mark(sink, shardFile, journal.eventsLog(), sidecarFile);
        String intentUlid;
        try {
            journal.ensureGenesis();
            String causedBy = journal.lastEventId();
            intentUlid = emit(rollback, journal, record, row, shardFile, graph, workflowId, causedBy,
                    req.nativeRecord());
            // Sidecar after emit, so a failed emit never records an identity for a missing entry.
            try {
                sink.appendLine(sidecarFile, sidecarLine);
            } catch (RuntimeException e) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("sidecar", sink.absolute(sidecarFile));
                d.put("line", sidecarLine);
                throw WriteException.infra("entry " + id + " could not have its identity recorded; the row was rolled back", d);
            }
        } catch (RuntimeException e) {
            rollback.undo();
            throw e;
        }

        List<String> warnings = new ArrayList<>();
        if (!plan.hasTypedEdge() && !req.standalone()) {
            warnings.add("mdalog add: " + id + " was emitted with no typed edge and no --standalone marker — most entries cite or "
                    + "build on something; consider --relationships type:target[,...] "
                    + "(references/derived-from/refines/supports/relates-to), or pass --standalone if this one genuinely stands alone.");
        }
        return new Result(id, intentUlid, identity, warnings);
    }

    /** The sources and shards fold of this graph ({@link IndexBuilder#fold}); an empty graph gives an empty list. */
    private List<Entry> snapshot(GraphDef graph) {
        try {
            return IndexBuilder.fold(graph, corpus);
        } catch (ConfigException e) {
            return List.of();
        }
    }

    /** The emit step for one row. Its own error line is followed by a second {@code write failed} line, exit 3. */
    private String emit(Rollback rollback, EventJournal journal, EntryRecord record, String row, String shardFile,
                        GraphDef graph, String workflowId, String causedBy, boolean nativeRecord) {
        sink.mkdirs(journal.intentsDir());
        sink.mkdirs(journal.payloadsDir());
        String ulid = journal.nextUlid();

        int chunkSize = EventJournal.byteLength(row);
        if (chunkSize > CHUNK_MAX) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("size", chunkSize);
            throw emitFailed(WriteException.withDetails("log_md_chunk exceeds " + CHUNK_MAX + "-byte soft cap", d));
        }

        String ts = journal.now();
        String eventLine = EventJournal.eventLine(ulid, ts, "decision.recorded", causedBy, record.id());
        int size = EventJournal.byteLength(eventLine);
        if (size > EventJournal.EVENT_LINE_MAX) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("size", size);
            d.put("line_preview", eventLine);
            throw emitFailed(WriteException.withDetails("event line exceeds " + EventJournal.EVENT_LINE_MAX + "-byte cap", d));
        }

        String intent = journal.intentsDir() + "/" + ulid + ".intent.json";
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("ulid", ulid);
        envelope.put("schema_version", 1);
        envelope.put("entry_id", record.id());
        envelope.put("log_md_chunk", row);
        envelope.put("event_jsonl_line", eventLine);
        envelope.put("payload_json", null);
        Map<String, Object> targets = new LinkedHashMap<>();
        targets.put("log", sink.absolute(shardFile));
        targets.put("events", sink.absolute(journal.eventsLog()));
        envelope.put("targets", targets);
        try {
            sink.write(intent, Json.compact(envelope) + "\n");
            rollback.intent(intent);
        } catch (RuntimeException e) {
            throw emitFailed("{\"error\":\"failed to write intent tmp\"}");
        }
        // From here a crash is recoverable from the intent file.

        if (nativeRecord) {
            sink.appendLine(graph.shardDir() + "/" + workflowId + ".jsonl", Json.compact(record.toJson()));
        }
        try {
            sink.appendRow(shardFile, row);
        } catch (RuntimeException e) {
            throw emitFailed("{\"error\":\"failed to rename log tmp into place\"}");
        }
        sink.appendLine(journal.eventsLog(), eventLine);
        sink.delete(intent);
        return ulid;
    }

    /**
     * Replaces the {@code #N} placeholders in a bundle's specs, given the ids of all specs in order.
     * Called once before any row is rendered, so a spec may reference any sibling.
     */
    @FunctionalInterface
    public interface SiblingBinder {
        List<AddRequest> bind(List<String> ids);
    }

    /**
     * Writes N rows under one lock, all or nothing. The content address depends only on
     * {@code (workflow_id, seq, content)}, so every id is known before any row is written and
     * specs can reference each other. The sequence is read once and offset per slot, because it
     * counts sidecar lines and none are recorded until every row has landed. On failure the
     * shard, event journal and sidecar are truncated back to their previous sizes.
     *
     * @throws WriteException with the exit code and stderr lines to print
     */
    public List<Result> writeBundle(GraphDef graph, boolean fromConfig, List<AddRequest> specs,
                                    Runnable stalenessGuard, SiblingBinder binder) {
        if (specs.isEmpty()) {
            throw WriteException.invocation("a bundle must contain at least one spec");
        }
        for (AddRequest spec : specs) {
            WritePreflight.checkFlags(spec);
        }
        stalenessGuard.run();
        String workflowId = specs.get(0).workflowId();
        for (AddRequest spec : specs) {
            if (!spec.workflowId().equals(workflowId)) {
                throw WriteException.invocation("a bundle is one workflow: every spec must carry the same --workflow-id");
            }
        }
        String workflowDir = specs.get(0).workflowDir().orElse(".workflow/" + workflowId);
        String shardFile = graph.shardDir() + "/" + workflowId + ".md";
        try {
            sink.mkdirs(graph.shardDir());
        } catch (RuntimeException e) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("path", sink.absolute(graph.shardDir()));
            throw WriteException.infra("could not create shard dir", d);
        }
        if (!sink.exists(shardFile)) {
            sink.write(shardFile, MarkdownRow.shardHeader(workflowId));
        }
        if (coordDir.isPresent()) {
            try (AssignLock lock = AssignLock.acquire(coordDir.get())) {
                return lockedBundle(graph, fromConfig, specs, workflowId, workflowDir, shardFile, binder);
            }
        }
        return lockedBundle(graph, fromConfig, specs, workflowId, workflowDir, shardFile, binder);
    }

    private List<Result> lockedBundle(GraphDef graph, boolean fromConfig, List<AddRequest> specs, String workflowId,
                                      String workflowDir, String shardFile, SiblingBinder binder) {
        boolean addressKeyed = keyedByAddress(graph);
        int base = sequences.nextSeq(workflowId);
        List<String> contents = new ArrayList<>();
        List<String> identities = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < specs.size(); i++) {
            AddRequest spec = specs.get(i);
            // The address covers only the trimmed content, so an unresolved `#N` edge cannot change it.
            String content = WritePreflight.trimSpace(spec.content());
            String identity = encoder.address(workflowId, base + i, content);
            contents.add(content);
            identities.add(identity);
            ids.add(addressKeyed ? identity : minter.nextId(graph, typeLetter(graph, fromConfig, spec.type())));
        }

        List<AddRequest> resolved = binder.bind(List.copyOf(ids));
        if (resolved.size() != specs.size()) {
            throw WriteException.infra("bundle resolution returned " + resolved.size() + " specs for " + specs.size());
        }
        List<String> rows = new ArrayList<>();
        List<String> sidecarLines = new ArrayList<>();
        List<EntryRecord> records = new ArrayList<>();
        for (int i = 0; i < resolved.size(); i++) {
            WritePreflight.Plan plan = WritePreflight.plan(resolved.get(i), graph, fromConfig);
            if (!plan.content().equals(contents.get(i))) {
                throw WriteException.infra("bundle resolution changed spec " + (i + 1) + "'s content; its address would not key its row");
            }
            if (plan.needsSnapshot()) {
                WritePreflight.check(plan, snapshot(graph));
            }
            EntryRecord record = new EntryRecord(ids.get(i), plan.typeName(), EntryRecord.statusFor(plan.typeName()),
                    plan.content(), plan.section(), plan.edges());
            records.add(record);
            rows.add(MarkdownRow.render(record));
            Map<String, Object> sidecar = new LinkedHashMap<>();
            sidecar.put("hash", identities.get(i));
            sidecar.put("id", "");
            sidecar.put("workflow_id", workflowId);
            sidecar.put("seq", base + i);
            sidecar.put("type", plan.typeName());
            sidecarLines.add(Json.compact(sidecar));
        }

        String sidecarFile = IdentitySidecar.dir() + "/" + workflowId + ".jsonl";
        EventJournal journal = new EventJournal(sink, ulids, clock, workflowDir);
        Rollback rollback = Rollback.mark(sink, shardFile, journal.eventsLog(), sidecarFile);
        try {
            sink.mkdirs(journal.intentsDir());
            sink.mkdirs(journal.payloadsDir());
            // The genesis comes after the rollback mark, so a rollback removes it too.
            journal.ensureGenesis();
            String causedBy = journal.lastEventId();
            List<String> eventLines = new ArrayList<>();
            List<String> intentUlids = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                String row = rows.get(i);
                int chunkSize = EventJournal.byteLength(row);
                if (chunkSize > CHUNK_MAX) {
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("size", chunkSize);
                    d.put("spec", i + 1);
                    throw emitFailed(WriteException.withDetails("log_md_chunk exceeds " + CHUNK_MAX + "-byte soft cap", d));
                }
                String ulid = journal.nextUlid();
                String eventLine = EventJournal.eventLine(ulid, journal.now(), "decision.recorded", causedBy,
                        records.get(i).id());
                int size = EventJournal.byteLength(eventLine);
                if (size > EventJournal.EVENT_LINE_MAX) {
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("size", size);
                    d.put("line_preview", eventLine);
                    throw emitFailed(WriteException.withDetails("event line exceeds " + EventJournal.EVENT_LINE_MAX + "-byte cap", d));
                }
                String intent = journal.intentsDir() + "/" + ulid + ".intent.json";
                Map<String, Object> envelope = new LinkedHashMap<>();
                envelope.put("ulid", ulid);
                envelope.put("schema_version", 1);
                envelope.put("entry_id", records.get(i).id());
                envelope.put("log_md_chunk", row);
                envelope.put("event_jsonl_line", eventLine);
                envelope.put("payload_json", null);
                Map<String, Object> targets = new LinkedHashMap<>();
                targets.put("log", sink.absolute(shardFile));
                targets.put("events", sink.absolute(journal.eventsLog()));
                envelope.put("targets", targets);
                try {
                    sink.write(intent, Json.compact(envelope) + "\n");
                    rollback.intent(intent);
                } catch (RuntimeException e) {
                    throw emitFailed("{\"error\":\"failed to write intent tmp\"}");
                }
                eventLines.add(eventLine);
                intentUlids.add(ulid);
                causedBy = ulid;
            }
            // One append for the whole bundle, so no reader sees half of it.
            try {
                sink.appendRows(shardFile, rows);
            } catch (RuntimeException e) {
                throw emitFailed("{\"error\":\"failed to rename log tmp into place\"}");
            }
            for (String line : eventLines) {
                sink.appendLine(journal.eventsLog(), line);
            }
            for (String line : sidecarLines) {
                sink.appendLine(sidecarFile, line);
            }
            for (String ulid : intentUlids) {
                sink.delete(journal.intentsDir() + "/" + ulid + ".intent.json");
            }
            List<Result> out = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                List<String> warnings = new ArrayList<>();
                WritePreflight.Plan plan = WritePreflight.plan(resolved.get(i), graph, fromConfig);
                if (!plan.hasTypedEdge() && !resolved.get(i).standalone()) {
                    warnings.add("mdalog add: " + ids.get(i) + " was emitted with no typed edge and no --standalone marker — most entries cite or "
                            + "build on something; consider --relationships type:target[,...] "
                            + "(references/derived-from/refines/supports/relates-to), or pass --standalone if this one genuinely stands alone.");
                }
                out.add(new Result(ids.get(i), intentUlids.get(i), identities.get(i), warnings));
            }
            return List.copyOf(out);
        } catch (RuntimeException e) {
            rollback.undo();
            throw e;
        }
    }

    private static String typeLetter(GraphDef graph, boolean fromConfig, String type) {
        String letter = graph.types().get(type);
        if (letter == null) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("graph", graph.id());
            d.put("type", type);
            throw WriteException.invocation(fromConfig || !GraphRegistry.SDLC.equals(graph.id())
                    ? "invalid --graph or --type (or invalid mdalog.config.json)" : "invalid --type", d);
        }
        return letter;
    }

    /**
     * The undo record of a write: each appended file's size before the first write, plus the intent
     * files created, so an unwind restores the prior bytes and leaves no intent to replay.
     */
    private static final class Rollback {

        private final Sink sink;
        private final List<String> paths = new ArrayList<>();
        private final List<Long> sizes = new ArrayList<>();
        private final List<String> intents = new ArrayList<>();

        private Rollback(Sink sink) {
            this.sink = sink;
        }

        static Rollback mark(Sink sink, String... paths) {
            Rollback rollback = new Rollback(sink);
            for (String path : paths) {
                rollback.paths.add(path);
                rollback.sizes.add(sink.size(path));
            }
            return rollback;
        }

        void intent(String path) {
            intents.add(path);
        }

        void undo() {
            for (int i = paths.size() - 1; i >= 0; i--) {
                try {
                    sink.truncate(paths.get(i), sizes.get(i));
                } catch (RuntimeException ignored) {
                    // best effort: one failed truncate does not stop the rest
                }
            }
            for (String intent : intents) {
                try {
                    sink.delete(intent);
                } catch (RuntimeException ignored) {
                    // an intent that cannot be deleted does not stop the rest
                }
            }
        }
    }

    private static WriteException emitFailed(String emitEntryStderr) {
        return new WriteException(3, List.of(emitEntryStderr, "{\"error\":\"write failed\"}"));
    }
}
