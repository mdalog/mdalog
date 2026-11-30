package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import com.mdalog.core.io.JqPretty;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code jq -c} output for a Jackson tree, via {@link JqPretty#compact} so named queries and
 * sub-commands share one printer: jq's string escaping, keys in input order, and jq 1.7's number
 * rendering (a float literal in {@code BigDecimal} canonical form: {@code 0.1}, {@code 1E+100}).
 */
public final class JqJson {

    private JqJson() {
    }

    public static String compact(JsonNode v) {
        return JqPretty.compact(tree(v));
    }

    /** The plain-tree shape {@link JqPretty} prints: maps in key order, lists, strings, booleans, numbers, null. */
    static Object tree(JsonNode v) {
        if (v == null || v.isNull() || v.isMissingNode()) {
            return null;
        }
        if (v.isBoolean()) {
            return v.booleanValue();
        }
        if (v.isNumber()) {
            return v.isIntegralNumber() ? (v.canConvertToLong() ? (Object) v.longValue() : v.bigIntegerValue())
                    : v.isBigDecimal() ? v.decimalValue() : (Object) v.doubleValue();
        }
        if (v.isTextual()) {
            return v.asText();
        }
        if (v.isArray()) {
            List<Object> out = new ArrayList<>(v.size());
            for (JsonNode e : v) {
                out.add(tree(e));
            }
            return out;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> it = v.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            out.put(e.getKey(), tree(e.getValue()));
        }
        return out;
    }
}
