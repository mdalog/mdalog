package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/** {@code entries.by-status}: {@code [.entries[] | select(.status == $status)]}. */
final class ByStatus implements NamedQuery {

    @Override
    public String name() {
        return "entries.by-status";
    }

    @Override
    public List<String> params() {
        return List.of("status");
    }

    @Override
    public String missingParamMessage() {
        return "jq: error: $status is not defined at <top-level>, line 12:\n"
                + "[.entries[] | select(.status == $status)]                             \n"
                + "jq: 1 compile error";
    }

    @Override
    public JsonNode run(IndexView index, Map<String, String> params) {
        JsonNode status = JqValues.text(params.get("status"));
        return JqValues.array(index.entries().stream()
                .filter(b -> JqValues.eq(JqValues.field(b, "status"), status))
                .toList());
    }
}
