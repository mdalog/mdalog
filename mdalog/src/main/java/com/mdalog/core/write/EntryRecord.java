package com.mdalog.core.write;

import com.mdalog.core.model.Edge;
import com.mdalog.core.model.EdgeType;
import com.mdalog.core.model.Status;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What {@code mdalog add} knows about a new entry at write time, before any fold or alias. The
 * markdown row is rendered from it ({@link MarkdownRow#render}); under {@code --native} it is also
 * appended to {@code <shardDir>/<workflow>.jsonl} as one line of {@link #toJson()}.
 *
 * <p>JSONL shape, keys in this order:
 * <pre>
 * {"id":"entry_&lt;12 hex&gt;",           the content address
 *  "type":"decision",              the graph's type name
 *  "status":"settled",             questions open, everything else settled
 *  "content":"...",                as authored: pipes unescaped, supersede prefix kept
 *  "section":"...",                as authored ("—" by default)
 *  "edges":[{"type":"supports","target":"D-03"},
 *           {"type":"retracts","entry":"D-104","edgeType":"supersedes","target":"Q-64"}]}
 * </pre>
 * There is no {@code alias}, {@code source}, {@code workflow_id} or {@code seq}; the identity
 * sidecar carries the last two. {@code edges} is present even when empty.
 *
 * @param id      the address on an address-keyed graph, the minted number elsewhere
 * @param content trimmed content, supersede prefix included
 * @param section section cell as authored
 * @param edges   fourth-cell edges in cell order
 */
public record EntryRecord(String id, String type, Status status, String content, String section, List<Edge> edges) {

    public EntryRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(section, "section");
        edges = edges == null ? List.of() : List.copyOf(edges);
    }

    /** The status a fresh row of this type reads as: questions open, else settled. */
    public static Status statusFor(String type) {
        return "question".equals(type) ? Status.OPEN : Status.SETTLED;
    }

    /** The plain-tree form of the JSONL record documented on the class. */
    public Map<String, Object> toJson() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("type", type);
        out.put("status", status.wire());
        out.put("content", content);
        out.put("section", section);
        List<Map<String, Object>> es = new ArrayList<>();
        for (Edge e : edges) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", e.type());
            if (e.is(EdgeType.RETRACTS)) {
                m.put("entry", e.entry().orElse(""));
                m.put("edgeType", e.edgeType().orElse(""));
            }
            m.put("target", e.target());
            es.add(m);
        }
        out.put("edges", es);
        return out;
    }
}
