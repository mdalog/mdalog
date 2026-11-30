package com.mdalog.core.write;

import com.mdalog.core.io.Json;
import com.mdalog.core.io.Sink;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The write path's journal under {@code .workflow/<id>/}: {@code workflow-events.jsonl}, where each
 * event names the one before it, plus {@code last_ulid.txt}, {@code intents/} and {@code payloads/}.
 *
 * <p>An event line has eight fields in this order, nulls explicit, at most 256 bytes:
 * {@code {id, ts, type, schema_version:1, caused_by, entry_ref, slice_ref, payload_ref}}.
 */
public final class EventJournal {

    public static final int EVENT_LINE_MAX = 256;
    static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private final Sink sink;
    private final Ulids ulids;
    private final Clock clock;
    private final String workflowDir;

    public EventJournal(Sink sink, Ulids ulids, Clock clock, String workflowDir) {
        this.sink = sink;
        this.ulids = ulids;
        this.clock = clock;
        this.workflowDir = workflowDir;
    }

    public String workflowDir() {
        return workflowDir;
    }

    public String eventsLog() {
        return workflowDir + "/workflow-events.jsonl";
    }

    public String lastUlidFile() {
        return workflowDir + "/last_ulid.txt";
    }

    public String intentsDir() {
        return workflowDir + "/intents";
    }

    public String payloadsDir() {
        return workflowDir + "/payloads";
    }

    /** The current instant in UTC with millisecond precision, {@code 2026-01-31T12:00:00.000Z}. */
    public String now() {
        return TS.format(clock.instant());
    }

    /** A monotonic ULID against this workflow's {@code last_ulid.txt}. */
    public String nextUlid() {
        return ulids.next(sink, lastUlidFile());
    }

    /**
     * Creates {@code payloads/} and {@code phases/} beside the log and, when the log is empty or
     * absent, emits the {@code workflow.started} genesis event.
     */
    public void ensureGenesis() {
        sink.mkdirs(payloadsDir());
        sink.mkdirs(workflowDir + "/phases");
        Optional<String> log = sink.read(eventsLog());
        if (log.isPresent() && !log.get().isEmpty()) {
            return;
        }
        String line = eventLine(nextUlid(), now(), "workflow.started", null, null);
        sink.appendLine(eventsLog(), line);
    }

    /**
     * The id of the log's last non-empty line, the prior event of the chain.
     *
     * @throws WriteException exit 3 when the log has no readable last id
     */
    public String lastEventId() {
        Optional<String> log = sink.read(eventsLog());
        String last = "";
        if (log.isPresent()) {
            String[] lines = log.get().split("\n", -1);
            for (int i = lines.length - 1; i >= 0; i--) {
                if (!lines[i].isEmpty()) {
                    last = lines[i];
                    break;
                }
            }
        }
        String id = "";
        if (!last.isEmpty()) {
            try {
                Object tree = Json.parse(last);
                if (tree instanceof Map<?, ?> m && m.get("id") instanceof String s) {
                    id = s;
                }
            } catch (IllegalArgumentException e) {
                throw WriteException.infra("failed to read prior event id for causality chain");
            }
        }
        if (id.isEmpty()) {
            throw WriteException.infra("could not resolve prior event id (empty events log after genesis)");
        }
        return id;
    }

    /** The compact event line; {@code null} for an absent ref. */
    public static String eventLine(String id, String ts, String type, String causedBy, String entryRef) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("id", id);
        e.put("ts", ts);
        e.put("type", type);
        e.put("schema_version", 1);
        e.put("caused_by", causedBy);
        e.put("entry_ref", entryRef);
        e.put("slice_ref", null);
        e.put("payload_ref", null);
        return Json.compact(e);
    }

    public static int byteLength(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }
}
