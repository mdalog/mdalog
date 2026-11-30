package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;

/**
 * The response envelope every named-query result is wrapped in:
 * {@code {schema_version:1, query, params, ok, data, diagnostics}}, compact, newline-terminated.
 */
public final class Envelope {

    private Envelope() {
    }

    public static ObjectNode ok(String query, Map<String, String> params, JsonNode data) {
        ObjectNode env = head(query, params);
        env.put("ok", true);
        env.set("data", data == null ? JqValues.F.nullNode() : data);
        env.set("diagnostics", JqValues.F.arrayNode());
        return env;
    }

    public static ObjectNode error(String query, Map<String, String> params, String message) {
        ObjectNode env = head(query, params);
        env.put("ok", false);
        env.set("data", JqValues.F.nullNode());
        ArrayNode diagnostics = JqValues.F.arrayNode();
        ObjectNode d = JqValues.F.objectNode();
        d.put("level", "error");
        d.put("message", message);
        diagnostics.add(d);
        env.set("diagnostics", diagnostics);
        return env;
    }

    /** {@code jq -c} plus the newline jq prints after each output. */
    public static String render(JsonNode envelope) {
        return JqJson.compact(envelope) + "\n";
    }

    private static ObjectNode head(String query, Map<String, String> params) {
        ObjectNode env = JqValues.F.objectNode();
        env.put("schema_version", 1);
        env.put("query", query);
        ObjectNode p = JqValues.F.objectNode();
        params.forEach(p::put);
        env.set("params", p);
        return env;
    }
}
