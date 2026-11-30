package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/**
 * {@code entries.occurrences-of}: {@code .entries[] | select(.id == $id) | (.occurrences // [])}. A
 * stream: nothing when no entry matches (the envelope then carries {@code data: null}). An index can
 * hold an id once, so the first match is the whole stream.
 */
final class OccurrencesOf implements NamedQuery {

    @Override
    public String name() {
        return "entries.occurrences-of";
    }

    @Override
    public List<String> params() {
        return List.of("id");
    }

    @Override
    public String missingParamMessage() {
        return "jq: error: $id is not defined at <top-level>, line 17:\n"
                + ".entries[] | select(.id == $id) | (.occurrences // [])                        \n"
                + "jq: 1 compile error";
    }

    @Override
    public JsonNode run(IndexView index, Map<String, String> params) {
        JsonNode id = JqValues.text(params.get("id"));
        for (JsonNode b : index.entries()) {
            if (JqValues.eq(JqValues.field(b, "id"), id)) {
                return JqValues.alt(JqValues.field(b, "occurrences"), JqValues.F.arrayNode());
            }
        }
        return null;
    }
}
