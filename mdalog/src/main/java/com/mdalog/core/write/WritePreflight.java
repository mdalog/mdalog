package com.mdalog.core.write;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.grammar.Ids;
import com.mdalog.core.model.Entry;
import com.mdalog.core.model.Edge;
import com.mdalog.core.model.EdgeType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The checks {@code mdalog add} runs before it writes, all exit 2. {@link #checkFlags} looks at
 * the flags alone and runs before the shallow-clone guard; {@link #plan} resolves the type and
 * assembles the edges before any file is touched; {@link #check} runs inside the lock against a
 * snapshot of the folded entries.
 *
 * <p>A relationship type is any {@code [a-z][a-z-]*} token here; the enum ratifies types at read time.
 */
public final class WritePreflight {

    /** An entry id in either keying: a numbered id or a content address. */
    static final Pattern ENTRY_ID = Pattern.compile("^(([DPQTFO]|PD-[DHFRQPU])-[0-9]+|entry_[0-9a-f]{12})$");
    static final String ENTRY_ID_HINT = "^([DPQTFO]|PD-[DHFRQPU])-[0-9]+$ or ^entry_[0-9a-f]{12}$";
    static final Pattern EDGE_TYPE = Pattern.compile("^[a-z][a-z-]*$");
    static final Pattern RELATIONSHIP = Pattern.compile("^([a-z][a-z-]*):(([DPQTFO]|PD-[DHFRQPU])-[0-9]+|entry_[0-9a-f]{12})$");
    /** Compound workflow id, {@code <slug>-<6-char Crockford suffix>}. */
    static final Pattern WORKFLOW_ID = Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*-[0-9A-HJKMNP-TV-Z]{6}$");

    static final List<String> SDLC_TYPES = List.of("decision", "principle", "question", "finding", "thesis", "observation");

    /**
     * The validated write: what the row, the record and the identity are computed from.
     *
     * @param typeName    the graph's type name
     * @param typeLetter  its id letter(s)
     * @param content     spliced (supersede prefix) and trimmed
     * @param edges       fourth-cell edges in cell order: amends, relationships, supersedes, retracts
     * @param hasTypedEdge whether an edge flag was given, tested on the raw flags (an all-blank {@code --relationships} counts)
     * @param needsSnapshot whether {@link #check} has anything to look up
     */
    public record Plan(String typeName, String typeLetter, String content, String section, List<Edge> edges,
                       boolean hasTypedEdge, boolean needsSnapshot,
                       String supersede, String amends, Optional<Edge> retracts) {
    }

    private WritePreflight() {
    }

    /**
     * The checks that need only the flags. Idempotent; {@link #plan} runs it again.
     *
     * @throws WriteException exit 2
     */
    public static void checkFlags(AddRequest req) {
        if (req.type().isEmpty()) {
            throw WriteException.invocation("--type required");
        }
        if (req.content().isEmpty()) {
            throw WriteException.invocation("--content required");
        }
        if (req.workflowId().isEmpty()) {
            throw WriteException.invocation("--workflow-id required (or WORKFLOW_ID env)");
        }

        // MarkdownRow escapes only pipes, so a line break in --section would let a caller (also
        // through the MCP server) append forged rows and edges. A lone \r counts too, because
        // shard readers split lines the way BufferedReader does.
        rejectRowBreaks("--section", req.section(), "(single table row only)");

        String supersede = req.supersede();
        String justification = req.justification();
        if (!supersede.isEmpty()) {
            if (!ENTRY_ID.matcher(supersede).matches()) {
                throw WriteException.invocation("--supersede target must be an entry id: " + ENTRY_ID_HINT, details("got", supersede));
            }
            if (justification.isEmpty()) {
                throw WriteException.invocation("--justification required when --supersede is set");
            }
            rejectRowBreaks("--justification", justification, "(single-row only)");
        }
        if (!justification.isEmpty() && supersede.isEmpty()) {
            throw WriteException.invocation("--justification given without --supersede");
        }

        String amends = req.amends();
        if (!amends.isEmpty()) {
            if (!ENTRY_ID.matcher(amends).matches()) {
                throw WriteException.invocation("--amends target must be an entry id: " + ENTRY_ID_HINT, details("got", amends));
            }
            if (amends.equals(supersede)) {
                throw WriteException.invocation(
                        "--amends and --supersede name the same entry — amending an entry does not supersede it (D-232 is additive-only)");
            }
        }

        Optional<Edge> retracts = Optional.empty();
        if (!req.retracts().isEmpty()) {
            String[] parts = req.retracts().split(",", -1);
            String b = parts.length > 0 ? parts[0] : "";
            String t = parts.length > 1 ? parts[1] : "";
            String x = parts.length > 2 ? parts[2] : "";
            if (b.isEmpty() || t.isEmpty() || x.isEmpty()
                    || !ENTRY_ID.matcher(b).matches() || !EDGE_TYPE.matcher(t).matches() || !ENTRY_ID.matcher(x).matches()) {
                throw WriteException.invocation("--retracts must be <entry>,<type>,<target> (e.g. D-104,supersedes,Q-64)",
                        details("got", req.retracts()));
            }
        }
    }

    /**
     * @param fromConfig whether the graph came from {@code mdalog.config.json}; decides which
     *                   rejection message an unknown type gets
     * @throws WriteException exit 2
     */
    public static Plan plan(AddRequest req, GraphDef graph, boolean fromConfig) {
        checkFlags(req);
        String supersede = req.supersede();
        String justification = req.justification();
        String amends = req.amends();
        Optional<Edge> retracts = Optional.empty();
        if (!req.retracts().isEmpty()) {
            String[] parts = req.retracts().split(",", -1);
            retracts = Optional.of(Edge.retracts(parts[0], parts[1], parts[2]));
        }

        String letter = graph.types().get(req.type());
        if (letter == null) {
            if (!fromConfig && GraphRegistry.SDLC.equals(graph.id())) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("got", req.type());
                d.put("valid", SDLC_TYPES);
                throw WriteException.invocation("invalid --type", d);
            }
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("graph", graph.id());
            d.put("type", req.type());
            throw WriteException.invocation("invalid --graph or --type (or invalid mdalog.config.json)", d);
        }

        rejectRowBreaks("--content", req.content(), "(single table row only)");
        if (!WORKFLOW_ID.matcher(req.workflowId()).matches()) {
            throw WriteException.invocation("invalid workflow_id (expected compound <slug>-<6-char-ULID-suffix>)",
                    details("got", req.workflowId()));
        }

        List<Edge> edges = new ArrayList<>();
        if (!req.relationships().isEmpty()) {
            for (String raw : req.relationships().split(",", -1)) {
                String rel = raw.strip();
                if (rel.isEmpty()) {
                    continue;
                }
                var m = RELATIONSHIP.matcher(rel);
                if (!m.matches()) {
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("got", rel);
                    d.put("expected", "type:target (e.g. supports:D-12 or realized-by:PD-D-01)");
                    throw WriteException.invocation("malformed relationship", d);
                }
                edges.add(Edge.of(m.group(1), m.group(2)));
            }
        }
        String content = req.content();
        if (!supersede.isEmpty()) {
            edges.add(Edge.of(EdgeType.SUPERSEDES, supersede));
            content = "supersedes " + supersede + ": " + justification + ". " + content;
        }
        if (!amends.isEmpty()) {
            edges.add(0, Edge.of(EdgeType.AMENDS, amends));
        }
        retracts.ifPresent(edges::add);

        boolean typed = !req.relationships().isEmpty() || !supersede.isEmpty() || !amends.isEmpty() || !req.retracts().isEmpty();
        boolean needsSnapshot = !supersede.isEmpty() || !amends.isEmpty() || retracts.isPresent();
        return new Plan(req.type(), letter, trimSpace(content), req.section(), edges, typed, needsSnapshot,
                supersede, amends, retracts);
    }

    /**
     * The checks against the snapshot: supersede, amends and retract targets exist, a target is not
     * superseded twice, and a retracted edge is declared by some entry (the fold matches it by value,
     * so it need not be the named entry's own edge).
     *
     * @throws WriteException exit 2
     */
    public static void check(Plan plan, List<Entry> snapshot) {
        if (!plan.supersede().isEmpty()) {
            if (!exists(snapshot, plan.supersede())) {
                throw WriteException.invocation("--supersede target not found in docs/", details("target", plan.supersede()));
            }
            if (declares(snapshot, EdgeType.SUPERSEDES.wire(), plan.supersede())) {
                throw WriteException.invocation("double-supersede: target already superseded", details("target", plan.supersede()));
            }
        }
        if (!plan.amends().isEmpty() && !exists(snapshot, plan.amends())) {
            throw WriteException.invocation("--amends target not found in docs/", details("target", plan.amends()));
        }
        if (plan.retracts().isPresent()) {
            Edge r = plan.retracts().get();
            String entry = r.entry().orElse("");
            String type = r.edgeType().orElse("");
            if (!exists(snapshot, entry)) {
                throw WriteException.invocation("--retracts entry not found in docs/", details("entry", entry));
            }
            if (!exists(snapshot, r.target())) {
                throw WriteException.invocation("--retracts target not found in docs/", details("target", r.target()));
            }
            if (!declares(snapshot, type, r.target())) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("entry", entry);
                d.put("type", type);
                d.put("target", r.target());
                throw WriteException.invocation("--retracts names an edge nobody declared", d);
            }
        }
    }

    /** Whether an entry has {@code id}, as typed or in the zero-padded canonical form. */
    static boolean exists(List<Entry> snapshot, String id) {
        String canonical = Ids.normalize(id);
        for (Entry b : snapshot) {
            if (b.id().equals(id) || b.id().equals(canonical)) {
                return true;
            }
        }
        return false;
    }

    /** Some entry's {@code relationships[]} carries an edge of {@code type} to {@code target}. */
    static boolean declares(List<Entry> snapshot, String type, String target) {
        String canonical = Ids.normalize(target);
        for (Entry b : snapshot) {
            for (Edge e : b.relationships()) {
                if (e.type().equals(type) && (e.target().equals(target) || e.target().equals(canonical))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The row-break check for the free-text flags. Id and relationship flags are matched whole
     * against anchored patterns, which a value with a line break cannot satisfy.
     */
    static void rejectRowBreaks(String flag, String value, String suffix) {
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw WriteException.invocation(flag + " must not contain newlines " + suffix);
        }
    }

    /** Trims ASCII whitespace (space, tab, LF, CR, form feed, vertical tab) at both ends. */
    static String trimSpace(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isSpace(s.charAt(start))) {
            start++;
        }
        while (end > start && isSpace(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f' || c == 0x0B;
    }

    private static Map<String, Object> details(String key, Object value) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put(key, value);
        return d;
    }
}
