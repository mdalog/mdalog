package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/** {@code entries.by-type}: {@code [.entries[] | select(.type == $type)]}. */
final class ByType implements NamedQuery {

    @Override
    public String name() {
        return "entries.by-type";
    }

    @Override
    public List<String> params() {
        return List.of("type");
    }

    @Override
    public String missingParamMessage() {
        return "jq: error: $type is not defined at <top-level>, line 13:\n"
                + "[.entries[] | select(.type == $type)]                           \n"
                + "jq: 1 compile error";
    }

    @Override
    public JsonNode run(IndexView index, Map<String, String> params) {
        JsonNode type = JqValues.text(params.get("type"));
        return JqValues.array(index.entries().stream()
                .filter(b -> JqValues.eq(JqValues.field(b, "type"), type))
                .toList());
    }
}
