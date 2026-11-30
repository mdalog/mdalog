package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code entries.supersession-chain}: oldest-to-newest through {@code supersedes} edges (backwards)
 * and {@code superseded_by} (forwards), each walk cycle-guarded by {@code $seen | index($cur.id)}.
 *
 * <pre>
 * walk_back($cur; $seen):    older = first non-null $idx[.target] over supersedes edges
 *                            (older == null ? [] : walk_back(older; seen + [cur.id])) + [cur]
 * walk_forward($cur; $seen): [cur] + (superseded_by == null ? [] : walk_forward($idx[it]; seen + [cur.id]))
 * result: if $idx[$id] == null then [] else walk_back + (walk_forward | .[1:])
 * </pre>
 */
final class SupersessionChain implements NamedQuery {

    private static final JsonNode SUPERSEDES = JqValues.text("supersedes");

    @Override
    public String name() {
        return "entries.supersession-chain";
    }

    @Override
    public List<String> params() {
        return List.of("id");
    }

    @Override
    public String missingParamMessage() {
        return "jq: error: $id is not defined at <top-level>, line 43:\n"
                + "  if $idx[$id] == null then []          \n"
                + "jq: 1 compile error";
    }

    @Override
    public JsonNode run(IndexView index, Map<String, String> params) {
        Map<String, JsonNode> idx = JqValues.indexById(index.field("entries"));
        JsonNode start = idx.get(params.get("id"));
        if (start == null || start.isNull()) {
            return JqValues.array(List.of());
        }
        List<JsonNode> out = new ArrayList<>(walkBack(idx, start, new ArrayList<>()));
        List<JsonNode> forward = walkForward(idx, start, new ArrayList<>());
        out.addAll(forward.subList(Math.min(1, forward.size()), forward.size()));
        return JqValues.array(out);
    }

    private static List<JsonNode> walkBack(Map<String, JsonNode> idx, JsonNode cur, List<JsonNode> seen) {
        if (cur == null || cur.isNull() || JqValues.indexFound(JqValues.array(seen), JqValues.field(cur, "id"))) {
            return List.of();
        }
        JsonNode older = null;
        for (JsonNode rel : JqValues.iterate(JqValues.alt(JqValues.field(cur, "relationships"), JqValues.F.arrayNode()))) {
            if (JqValues.eq(JqValues.field(rel, "type"), SUPERSEDES)) {
                JsonNode target = DerivesFromChain.lookup(idx, JqValues.field(rel, "target"));
                if (target != null && !target.isNull()) {
                    older = target;
                    break;
                }
            }
        }
        List<JsonNode> out = new ArrayList<>();
        if (older != null) {
            List<JsonNode> next = new ArrayList<>(seen);
            next.add(JqValues.field(cur, "id"));
            out.addAll(walkBack(idx, older, next));
        }
        out.add(cur);
        return out;
    }

    private static List<JsonNode> walkForward(Map<String, JsonNode> idx, JsonNode cur, List<JsonNode> seen) {
        if (cur == null || cur.isNull() || JqValues.indexFound(JqValues.array(seen), JqValues.field(cur, "id"))) {
            return List.of();
        }
        List<JsonNode> out = new ArrayList<>();
        out.add(cur);
        JsonNode nextId = JqValues.alt(JqValues.field(cur, "superseded_by"), JqValues.F.nullNode());
        if (!nextId.isNull()) {
            List<JsonNode> next = new ArrayList<>(seen);
            next.add(JqValues.field(cur, "id"));
            out.addAll(walkForward(idx, DerivesFromChain.lookup(idx, nextId), next));
        }
        return out;
    }
}
