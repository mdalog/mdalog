package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/** {@code clusters.list}: {@code .clusters}; JSON null on an entries index, no error. */
final class ClustersList implements NamedQuery {

    @Override
    public String name() {
        return "clusters.list";
    }

    @Override
    public List<String> params() {
        return List.of();
    }

    @Override
    public String missingParamMessage() {
        return "";
    }

    @Override
    public JsonNode run(IndexView index, Map<String, String> params) {
        return index.field("clusters");
    }
}
