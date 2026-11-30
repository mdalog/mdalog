package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;

/**
 * Narrows an entry-bearing array result to the summary shape; the runner applies it unless
 * {@code --full} was passed. The guard is {@code (type == "array") and (length > 0) and
 * all(.[]; (type == "object") and has("id") and has("content"))}; anything else passes through
 * untouched. The projection:
 * <pre>
 * map({id,type,status,slug,name,
 *      source: (.source | if type == "object" then (.file | tostring) + ":" + (.line | tostring) else . end),
 *      superseded_by,resolved_by} | with_entries(select(.value != null)))
 * </pre>
 */
public final class SummaryProjection {

    private static final List<String> KEYS = List.of("id", "type", "status", "slug", "name", "source", "superseded_by", "resolved_by");

    private SummaryProjection() {
    }

    public static JsonNode apply(JsonNode data) {
        if (data == null || !data.isArray() || data.isEmpty()) {
            return data;
        }
        for (JsonNode row : data) {
            if (!row.isObject() || !row.has("id") || !row.has("content")) {
                return data;
            }
        }
        ArrayNode out = JqValues.F.arrayNode(data.size());
        for (JsonNode row : data) {
            ObjectNode summary = JqValues.F.objectNode();
            for (String key : KEYS) {
                JsonNode value = key.equals("source") ? flattenSource(row.get("source")) : row.get(key);
                if (value != null && !value.isNull()) {
                    summary.set(key, value);
                }
            }
            out.add(summary);
        }
        return out;
    }

    private static JsonNode flattenSource(JsonNode source) {
        if (source == null || !source.isObject()) {
            return source;
        }
        return JqValues.text(JqValues.tostring(JqValues.field(source, "file")) + ":" + JqValues.tostring(JqValues.field(source, "line")));
    }
}
