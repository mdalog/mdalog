package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/** {@code clusters.get}: {@code .clusters[] | select(.id == $id)}; a stream, nothing on a miss. */
final class ClustersGet implements NamedQuery {

    @Override
    public String name() {
        return "clusters.get";
    }

    @Override
    public List<String> params() {
        return List.of("id");
    }

    @Override
    public String missingParamMessage() {
        return "jq: error: $id is not defined at <top-level>, line 10:\n"
                + "(.clusters[] | select(.id == $id))                             \n"
                + "jq: 1 compile error";
    }

    @Override
    public JsonNode run(IndexView index, Map<String, String> params) {
        JsonNode id = JqValues.text(params.get("id"));
        for (JsonNode c : JqValues.iterate(index.field("clusters"))) {
            if (JqValues.eq(JqValues.field(c, "id"), id)) {
                return c;
            }
        }
        return null;
    }
}
