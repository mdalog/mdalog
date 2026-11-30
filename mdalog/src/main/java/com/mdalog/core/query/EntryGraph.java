package com.mdalog.core.query;

import com.mdalog.core.io.JqPretty;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The in-memory graph over one index document (or the union of several): the stored entries as
 * plain trees in document order, indexed by id, identity, type, status and in-edge target, plus
 * the id-to-target lookup used for out-links.
 *
 * <p>Entries stay as the file's trees rather than {@code model.Entry} because queries re-emit
 * stored rows unchanged and accept documents the schema rejects. All indexes are built on
 * construction.
 */
public final class EntryGraph {

    /** An out-link target: its slug and its {@code <file>:<line>} source, as jq renders them. */
    public record LinkTarget(Object slug, String source) {
    }

    private final Optional<Object> root;
    private final List<Map<String, Object>> entries;
    private final Map<String, List<Map<String, Object>>> byId = new HashMap<>();
    private final Map<String, List<Map<String, Object>>> byIdentity = new HashMap<>();
    private final Map<Object, List<Map<String, Object>>> byType = new HashMap<>();
    private final Map<Object, List<Map<String, Object>>> byStatus = new HashMap<>();
    private final Map<Object, List<Map<String, Object>>> referencing = new HashMap<>();
    private final Map<Object, List<Map<String, Object>>> relatingTo = new HashMap<>();
    private final Map<String, LinkTarget> dir = new HashMap<>();

    /** A jq runtime error over the rows (exit 5) that the dispatcher re-raises with the file it was reading. */
    public abstract static class RowException extends QueryException {
        public final int line;

        RowException(int line, String message) {
            super(5, "jq: error: " + message);
            this.line = line;
        }

        /** The same error located as jq prints it: {@code jq: error (at <file>:<line>): <message>}. */
        public QueryException at(String fileLabel) {
            return new QueryException(5, "jq: error (at " + fileLabel + ":" + line + "): " + getMessage().substring("jq: error: ".length()));
        }
    }

    /** jq's "Cannot iterate over null" for a document with no {@code .entries[]}. */
    public static final class NoEntriesException extends RowException {
        NoEntriesException(int line) {
            super(line, "Cannot iterate over null (null)");
        }
    }

    /**
     * jq's error on a {@code .entries[]} row that is not an object: the program's first field access
     * on it fails ({@code Cannot index string with string "id"}), so the field named is the one
     * the sub-command reads first, passed to {@link #requireObjectRows}.
     */
    public static final class BadRowException extends RowException {
        BadRowException(int line, String rowType, String field) {
            super(line, "Cannot index " + rowType + " with string \"" + field + "\"");
        }
    }

    /** Over a parsed index document ({@code .entries[]} may be absent: see {@link #hasEntries()}). */
    public static EntryGraph of(Object document) {
        return of(document, 0);
    }

    /**
     * @param jqLine the line jq would name in a runtime error over this document ({@code IndexStore.jqLine})
     * @throws BadRowException never here; a non-object row is recorded and raised by the first
     *                         accessor, as jq fails on it only once the program reads it
     */
    public static EntryGraph of(Object document, int jqLine) {
        Object entriesNode = document instanceof Map<?, ?> m ? m.get("entries") : null;
        if (entriesNode instanceof List<?> l) {
            return new EntryGraph(Optional.of(document), l, jqLine, false);
        }
        return new EntryGraph(Optional.of(document), null, jqLine, false);
    }

    /**
     * A file with no JSON value in it (empty or whitespace only): jq reads no input and runs the
     * program zero times, so a list form prints nothing and {@code by-id} is a miss. No rows, no
     * document, and {@link #noInput()} true for the dispatcher to print nothing.
     */
    public static EntryGraph empty() {
        return new EntryGraph(Optional.empty(), List.of(), 0, true);
    }

    /** The entries of several documents, in the order given (a part's bad row is carried along). */
    public static EntryGraph union(List<EntryGraph> parts) {
        List<Object> all = new ArrayList<>();
        for (EntryGraph g : parts) {
            if (g.entries != null) {
                all.addAll(g.entries);
                if (g.badRow != null) {
                    all.add(g.badRowValue);
                    break;
                }
            }
        }
        return new EntryGraph(Optional.empty(), all, 0, false);
    }

    private final int jqLine;
    private final boolean noInput;
    /** jq's type name of the first row that is not an object (null rows are skipped: {@code null.id} is null), else null. */
    private final String badRow;
    private final Object badRowValue;

    private EntryGraph(Optional<Object> root, List<?> rows, int jqLine, boolean noInput) {
        this.root = root;
        this.jqLine = jqLine;
        this.noInput = noInput;
        if (rows == null) {
            this.entries = null;
            this.badRow = null;
            this.badRowValue = null;
            return;
        }
        // As jq streams `.entries[]`: rows before a non-object row are indexed, that row is
        // remembered, and nothing after it is seen.
        List<Map<String, Object>> objects = new ArrayList<>(rows.size());
        String bad = null;
        Object badValue = null;
        for (Object r : rows) {
            if (r instanceof Map<?, ?> m) {
                @SuppressWarnings("unchecked")
                Map<String, Object> row = (Map<String, Object>) m;
                objects.add(row);
            } else if (r != null) {
                bad = jqType(r);
                badValue = r;
                break;
            }
        }
        this.entries = List.copyOf(objects);
        this.badRow = bad;
        this.badRowValue = badValue;
        for (Map<String, Object> b : this.entries) {
            Object id = b.get("id");
            if (id instanceof String s) {
                byId.computeIfAbsent(s, k -> new ArrayList<>()).add(b);
            }
            if (b.get("identity") instanceof String h) {
                byIdentity.computeIfAbsent(h, k -> new ArrayList<>()).add(b);
            }
            byType.computeIfAbsent(b.get("type"), k -> new ArrayList<>()).add(b);
            byStatus.computeIfAbsent(b.get("status"), k -> new ArrayList<>()).add(b);
            if (b.get("references") instanceof List<?> refs) {
                List<Object> seen = new ArrayList<>();
                for (Object r : refs) {
                    if (!seen.contains(r)) {
                        seen.add(r);
                        referencing.computeIfAbsent(r, k -> new ArrayList<>()).add(b);
                    }
                }
            }
            if (b.get("relationships") instanceof List<?> rels) {
                List<Object> seen = new ArrayList<>();
                for (Object e : rels) {
                    Object target = e instanceof Map<?, ?> em ? em.get("target") : null;
                    if (!seen.contains(target)) {
                        seen.add(target);
                        relatingTo.computeIfAbsent(target, k -> new ArrayList<>()).add(b);
                    }
                }
            }
            // A non-string id is keyed by its JSON text; a later duplicate wins.
            String key = id instanceof String s ? s : JqPretty.compact(id);
            dir.put(key, new LinkTarget(b.get("slug"), flattenedSource(b.get("source"))));
        }
    }

    /**
     * {@code (.source.file + ":" + (.source.line | tostring))} with jq's null arithmetic: a
     * missing file renders as {@code ":3"}, a missing source as {@code ":null"}.
     */
    static String flattenedSource(Object source) {
        Object file = source instanceof Map<?, ?> m ? m.get("file") : null;
        Object line = source instanceof Map<?, ?> m ? m.get("line") : null;
        return (file == null ? "" : tostring(file)) + ":" + tostring(line);
    }

    /** jq {@code tostring}: strings verbatim, everything else its JSON text. */
    static String tostring(Object v) {
        return v instanceof String s ? s : JqPretty.compact(v);
    }

    /** True for an empty file: jq ran the program zero times, so a list form prints nothing at all. */
    public boolean noInput() {
        return noInput;
    }

    /** False when the document has no {@code .entries} array (jq's "Cannot iterate over null"). */
    public boolean hasEntries() {
        return entries != null;
    }

    /** The parsed document; absent for a union graph. */
    public Optional<Object> document() {
        return root;
    }

    private List<Map<String, Object>> requireEntries() {
        if (entries == null) {
            throw new NoEntriesException(jqLine);
        }
        return entries;
    }

    /**
     * jq's failure on a row that is not an object, raised as the program would raise it: on the
     * first field it reads ({@code field}). Call before a sub-command reads rows.
     *
     * @throws NoEntriesException  when the document has no {@code .entries} array
     * @throws BadRowException when a row is a string, number, boolean or array
     */
    public void requireObjectRows(String field) {
        requireEntries();
        if (badRow != null) {
            throw new BadRowException(jqLine, badRow, field);
        }
    }

    /** jq's {@code type} for the plain-tree values {@code Json.parseExact} yields. */
    static String jqType(Object v) {
        if (v == null) {
            return "null";
        }
        if (v instanceof String) {
            return "string";
        }
        if (v instanceof Boolean) {
            return "boolean";
        }
        if (v instanceof Number) {
            return "number";
        }
        if (v instanceof List<?>) {
            return "array";
        }
        return "object";
    }

    /** Every stored entry in document order. */
    public List<Map<String, Object>> entries() {
        return requireEntries();
    }

    /** {@code .entries[] | select(.id == $id)}, in order (a duplicated id yields every row). */
    public List<Map<String, Object>> byId(String id) {
        requireEntries();
        return byId.getOrDefault(id, List.of());
    }

    /** {@code .entries[]? | select(.identity == $h) | .id}: the ids carrying a content-address. */
    public List<Object> idsForIdentity(String address) {
        if (entries == null) {
            return List.of();
        }
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> b : byIdentity.getOrDefault(address, List.of())) {
            out.add(b.get("id"));
        }
        return out;
    }

    public boolean contains(String id) {
        return entries != null && byId.containsKey(id);
    }

    public List<Map<String, Object>> byType(String type) {
        requireEntries();
        return byType.getOrDefault(type, List.of());
    }

    public List<Map<String, Object>> byStatus(String status) {
        requireEntries();
        return byStatus.getOrDefault(status, List.of());
    }

    /** {@code select((.references // []) | index($id))}: entries whose references contain the id. */
    public List<Map<String, Object>> referencing(String id) {
        requireEntries();
        return referencing.getOrDefault(id, List.of());
    }

    /** {@code select((.relationships // []) | any(.target == $id [and .type == $edge]))}. */
    public List<Map<String, Object>> relatingTo(String id, Optional<String> edgeType) {
        requireEntries();
        List<Map<String, Object>> candidates = relatingTo.getOrDefault(id, List.of());
        if (edgeType.isEmpty()) {
            return candidates;
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> b : candidates) {
            for (Object e : (List<?>) b.get("relationships")) {
                if (e instanceof Map<?, ?> em && id.equals(em.get("target")) && edgeType.get().equals(em.get("type"))) {
                    out.add(b);
                    break;
                }
            }
        }
        return out;
    }

    /** {@code select(.id as $id | $refs | index($id))}: entries whose id is one of the given references. */
    public List<Map<String, Object>> withIdIn(List<?> ids) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> b : requireEntries()) {
            if (ids.contains(b.get("id"))) {
                out.add(b);
            }
        }
        return out;
    }

    /** The out-link target for an id; empty when this graph does not hold it. */
    public Optional<LinkTarget> target(Object id) {
        String key = id instanceof String s ? s : JqPretty.compact(id);
        return Optional.ofNullable(dir.get(key));
    }

    /** The stored rows re-keyed for callers that need a copy they may extend (never the cached tree). */
    public static Map<String, Object> copy(Map<String, Object> entry) {
        return new LinkedHashMap<>(entry);
    }
}
