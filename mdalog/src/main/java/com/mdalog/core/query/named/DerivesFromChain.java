package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code entries.derives-from-chain}: depth-first along the first {@code derived-from} edge of each
 * entry, cycle-guarded by {@code $seen | index($cur.id)}.
 *
 * <pre>
 * (.entries | INDEX(.id)) as $idx
 * | def derive($cur; $seen):
 *     if $cur == null or ($seen | index($cur.id)) then []
 *     else [$cur] + (($cur.relationships // []) | map(select(.type == "derived-from"))[0] as $next
 *          | if $next == null then [] else derive($idx[$next.target]; $seen + [$cur.id]) end)
 *     end;
 *   derive($idx[$id]; [])
 * </pre>
 */
final class DerivesFromChain implements NamedQuery {

    @Override
    public String name() {
        return "entries.derives-from-chain";
    }

    @Override
    public List<String> params() {
        return List.of("id");
    }

    @Override
    public String missingParamMessage() {
        return "jq: error: $id is not defined at <top-level>, line 30:\n"
                + "  derive($idx[$id]; [])              \n"
                + "jq: 1 compile error";
    }

    @Override
    public JsonNode run(IndexView index, Map<String, String> params) {
        Map<String, JsonNode> idx = JqValues.indexById(index.field("entries"));
        List<JsonNode> out = new ArrayList<>();
        List<JsonNode> seen = new ArrayList<>();
        JsonNode cur = idx.get(params.get("id"));
        JsonNode empty = JqValues.F.arrayNode();
        JsonNode derivedFrom = JqValues.text("derived-from");
        while (cur != null && !cur.isNull() && !JqValues.indexFound(JqValues.array(seen), JqValues.field(cur, "id"))) {
            out.add(cur);
            JsonNode next = null;
            for (JsonNode rel : JqValues.iterate(JqValues.alt(JqValues.field(cur, "relationships"), empty))) {
                if (JqValues.eq(JqValues.field(rel, "type"), derivedFrom)) {
                    next = rel;
                    break;
                }
            }
            if (next == null) {
                break;
            }
            seen.add(JqValues.field(cur, "id"));
            cur = lookup(idx, JqValues.field(next, "target"));
        }
        return JqValues.array(out);
    }

    /** {@code $idx[$key]}: a string key looks up, null yields null, anything else is jq's index error. */
    static JsonNode lookup(Map<String, JsonNode> idx, JsonNode key) {
        if (key.isTextual()) {
            return idx.get(key.asText());
        }
        if (key.isNull()) {
            return null;
        }
        throw new JqError("Cannot index object with " + JqValues.typeName(key));
    }
}
