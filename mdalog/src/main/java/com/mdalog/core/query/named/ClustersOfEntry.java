package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/** {@code clusters.of-entry}: {@code .by_entry[$entry] // []}. */
final class ClustersOfEntry implements NamedQuery {

    @Override
    public String name() {
        return "clusters.of-entry";
    }

    @Override
    public List<String> params() {
        return List.of("entry");
    }

    @Override
    public String missingParamMessage() {
        return "jq: error: $entry is not defined at <top-level>, line 12:\n"
                + "(.by_entry[$entry] // [])         \n"
                + "jq: 1 compile error";
    }

    @Override
    public JsonNode run(IndexView index, Map<String, String> params) {
        return JqValues.alt(JqValues.index(index.field("by_entry"), JqValues.text(params.get("entry"))),
                JqValues.F.arrayNode());
    }
}
