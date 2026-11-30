package com.mdalog.core.inputs;

import com.mdalog.core.io.Corpus;
import com.mdalog.core.io.Json;
import com.mdalog.core.model.Author;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What the index build reads from {@code .workflow/} for the author overlay and the
 * forward-reference scan.
 *
 * <ul>
 *   <li>{@code .workflow/<wf>/meta.json} gives {@code workstream_id} and {@code agent_role}.</li>
 *   <li>Tracked {@code .workflow/*}/workflow-events.jsonl} give the {@code ts} of the first event
 *       with a given {@code entry_ref}, keyed {@code wf::entry_ref}.</li>
 *   <li>Tracked {@code **}/workflow-events.jsonl} at any depth are scanned for {@code entry_ref}s of
 *       bare sdlc shape that no entry defines (forward references).</li>
 * </ul>
 * "Tracked" means {@code git ls-files}, so local builds and CI see the same set; outside a git
 * work tree a glob is used instead.
 */
public final class WorkflowInputs {

    private static final Pattern BARE_SDLC_ID = Pattern.compile("^[DPQTFO]-[0-9]+$");

    /** A forward reference occurrence: an undefined {@code entry_ref} at file:line. */
    public record ForwardRef(String id, String file, int line) {
    }

    private final Map<String, Map<String, Object>> meta;
    private final Map<String, String> ts;
    private final Corpus corpus;

    private WorkflowInputs(Map<String, Map<String, Object>> meta, Map<String, String> ts, Corpus corpus) {
        this.meta = meta;
        this.ts = ts;
        this.corpus = corpus;
    }

    public static WorkflowInputs load(Corpus corpus) {
        return new WorkflowInputs(loadMeta(corpus), loadTs(corpus), corpus);
    }

    private static Map<String, Map<String, Object>> loadMeta(Corpus corpus) {
        Map<String, Map<String, Object>> out = new HashMap<>();
        for (String wf : corpus.dirsIn(".workflow")) {
            String file = ".workflow/" + wf + "/meta.json";
            if (!corpus.isFile(file)) {
                continue;
            }
            try {
                Object tree = Json.parse(String.join("\n", corpus.lines(file)));
                if (tree instanceof Map<?, ?> m) {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("workstream_id", m.get("workstream_id"));
                    entry.put("agent_role", m.get("agent_role"));
                    out.put(wf, entry);
                }
            } catch (IllegalArgumentException e) {
                // a meta that is not valid JSON is skipped
            }
        }
        return out;
    }

    /** Tracked event logs under {@code .workflow/<wf>/}, or the glob fallback. */
    static List<String> workflowEventLogs(Corpus corpus) {
        Optional<List<String>> tracked = corpus.gitTracked(".workflow/*/workflow-events.jsonl");
        if (tracked.isPresent()) {
            return tracked.get();
        }
        List<String> out = new ArrayList<>();
        for (String wf : corpus.dirsIn(".workflow")) {
            String f = ".workflow/" + wf + "/workflow-events.jsonl";
            if (corpus.isFile(f)) {
                out.add(f);
            }
        }
        return out;
    }

    /** Tracked event logs at any depth, or the glob fallback (deduplicated). */
    static List<String> allEventLogs(Corpus corpus) {
        Optional<List<String>> tracked = corpus.gitTracked("*workflow-events.jsonl");
        if (tracked.isPresent()) {
            return tracked.get();
        }
        Set<String> out = new LinkedHashSet<>(workflowEventLogs(corpus));
        out.addAll(corpus.findNamed("workflow-events.jsonl"));
        return new ArrayList<>(out);
    }

    private static Map<String, String> loadTs(Corpus corpus) {
        Map<String, String> out = new HashMap<>();
        for (String log : workflowEventLogs(corpus)) {
            if (!corpus.isFile(log)) {
                continue;
            }
            String wf = log.replaceFirst("^\\.workflow/", "").replaceFirst("/workflow-events\\.jsonl$", "");
            for (String line : corpus.lines(log)) {
                if (line.isBlank()) {
                    continue;
                }
                Object ev;
                try {
                    ev = Json.parse(line);
                } catch (IllegalArgumentException e) {
                    break; // a log is read only up to its first unparseable line
                }
                if (!(ev instanceof Map<?, ?> m)) {
                    continue;
                }
                Object ref = m.get("entry_ref");
                if (!(ref instanceof String r) || r.isEmpty()) {
                    continue;
                }
                Object t = m.get("ts");
                // A missing ts is recorded as the string "null".
                out.putIfAbsent(wf + "::" + r, t == null ? "null" : String.valueOf(t));
            }
        }
        return out;
    }

    /** The author block for an entry defined in shard {@code <wf>.md}. */
    public Author authorFor(String workflowId, String entryId) {
        Map<String, Object> m = meta.get(workflowId);
        Object ws = m == null ? null : m.get("workstream_id");
        Object role = m == null ? null : m.get("agent_role");
        String t = ts.get(workflowId + "::" + entryId);
        return new Author(workflowId,
                ws == null ? Optional.empty() : Optional.of(String.valueOf(ws)),
                role == null ? Optional.empty() : Optional.of(String.valueOf(role)),
                Optional.ofNullable(t));
    }

    /**
     * Every tracked event log line whose {@code entry_ref} is a bare sdlc id missing from
     * {@code knownIds}. Ids are not normalised, so {@code D-5} does not match {@code D-05}. Line
     * numbers count blank lines.
     */
    public List<ForwardRef> forwardReferences(Set<String> knownIds) {
        List<ForwardRef> out = new ArrayList<>();
        for (String log : allEventLogs(corpus)) {
            if (!corpus.isFile(log)) {
                continue;
            }
            List<String> lines = corpus.lines(log);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                if (line.isEmpty()) {
                    continue;
                }
                Object ev;
                try {
                    ev = Json.parse(line);
                } catch (IllegalArgumentException e) {
                    continue;
                }
                if (!(ev instanceof Map<?, ?> m) || !(m.get("entry_ref") instanceof String ref) || ref.isEmpty()) {
                    continue;
                }
                if (!BARE_SDLC_ID.matcher(ref).matches() || knownIds.contains(ref)) {
                    continue;
                }
                out.add(new ForwardRef(ref, log, i + 1));
            }
        }
        return out;
    }
}
