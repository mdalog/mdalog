package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/**
 * {@code entries.references-of}:
 * <pre>
 * (.entries[] | select(.id == $id) | (.references // [])) as $refs
 * | [.entries[] | select(.id as $bid | $refs | index($bid))]
 * </pre>
 * The binding is a stream: an unknown id binds nothing, so the program outputs nothing and
 * the envelope carries {@code data: null}, not {@code []}.
 */
final class ReferencesOf implements NamedQuery {

    @Override
    public String name() {
        return "entries.references-of";
    }

    @Override
    public List<String> params() {
        return List.of("id");
    }

    @Override
    public String missingParamMessage() {
        return "jq: error: $id is not defined at <top-level>, line 15:\n"
                + "(.entries[] | select(.id == $id) | (.references // [])) as $refs                         \n"
                + "jq: 1 compile error";
    }

    @Override
    public JsonNode run(IndexView index, Map<String, String> params) {
        JsonNode id = JqValues.text(params.get("id"));
        List<JsonNode> entries = index.entries();
        JsonNode refs = null;
        for (JsonNode b : entries) {
            if (JqValues.eq(JqValues.field(b, "id"), id)) {
                refs = JqValues.alt(JqValues.field(b, "references"), JqValues.F.arrayNode());
                break;
            }
        }
        if (refs == null) {
            return null;
        }
        JsonNode haystack = refs;
        return JqValues.array(index.entries().stream()
                .filter(b -> JqValues.indexFound(haystack, JqValues.field(b, "id")))
                .toList());
    }
}
