package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/** {@code clusters.members}: {@code .by_cluster[$cluster] // []}. */
final class ClustersMembers implements NamedQuery {

    @Override
    public String name() {
        return "clusters.members";
    }

    @Override
    public List<String> params() {
        return List.of("cluster");
    }

    @Override
    public String missingParamMessage() {
        return "jq: error: $cluster is not defined at <top-level>, line 10:\n"
                + "(.by_cluster[$cluster] // [])             \n"
                + "jq: 1 compile error";
    }

    @Override
    public JsonNode run(IndexView index, Map<String, String> params) {
        return JqValues.alt(JqValues.index(index.field("by_cluster"), JqValues.text(params.get("cluster"))),
                JqValues.F.arrayNode());
    }
}
