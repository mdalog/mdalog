package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NullNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The jq operators the catalogue programs use, with jq 1.7's semantics over Jackson trees:
 * {@code .[]}, {@code .field}, {@code //}, {@code ==}, truthiness, {@code index($x)},
 * {@code tostring}, {@code INDEX(.id)}. Each follows jq's own definition (builtin.jq, jv.c)
 * because the behaviour on odd input (a string {@code tags}, a null {@code .entries}) is part of
 * the query contract.
 *
 * <p>JSON null is {@link NullNode}; a Java {@code null} never stands for a JSON value here.
 */
public final class JqValues {

    public static final JsonNodeFactory F = JsonNodeFactory.instance;

    private JqValues() {
    }

    /** jq's {@code .[]}: an array's elements, an object's values, an error for anything else. */
    public static List<JsonNode> iterate(JsonNode v) {
        if (v == null || v.isNull()) {
            throw new JqError("Cannot iterate over null (null)");
        }
        if (v.isArray()) {
            List<JsonNode> out = new ArrayList<>(v.size());
            v.forEach(out::add);
            return out;
        }
        if (v.isObject()) {
            List<JsonNode> out = new ArrayList<>(v.size());
            v.elements().forEachRemaining(out::add);
            return out;
        }
        throw new JqError("Cannot iterate over " + typeName(v) + " (" + truncatedDump(v) + ")");
    }

    /** jq's {@code .name}: null on null, the member (or null) on an object, an error otherwise. */
    public static JsonNode field(JsonNode v, String name) {
        if (v == null || v.isNull()) {
            return NullNode.getInstance();
        }
        if (v.isObject()) {
            JsonNode m = v.get(name);
            return m == null ? NullNode.getInstance() : m;
        }
        throw new JqError("Cannot index " + typeName(v) + " with string \"" + name + "\"");
    }

    /** jq's {@code .[$key]} with a {@code --arg} (string) key; {@code $idx[$id]} and {@code .by_entry[$entry]} are this. */
    public static JsonNode index(JsonNode v, JsonNode key) {
        if (key.isTextual()) {
            return field(v, key.asText());
        }
        if (v == null || v.isNull()) {
            return NullNode.getInstance();
        }
        throw new JqError("Cannot index " + typeName(v) + " with " + typeName(key));
    }

    /** jq's {@code a // b} for a single-valued {@code a}. */
    public static JsonNode alt(JsonNode a, JsonNode b) {
        return truthy(a) ? a : b;
    }

    /** jq truthiness: everything but {@code null} and {@code false}, including 0 and "". */
    public static boolean truthy(JsonNode v) {
        return v != null && !v.isNull() && !(v.isBoolean() && !v.booleanValue());
    }

    /** jq's {@code ==}: structural equality; numbers compare by value across int/float. */
    public static boolean eq(JsonNode a, JsonNode b) {
        JsonNode x = a == null ? NullNode.getInstance() : a;
        JsonNode y = b == null ? NullNode.getInstance() : b;
        if (x.isNumber() && y.isNumber()) {
            return x.decimalValue().compareTo(y.decimalValue()) == 0;
        }
        return x.equals(y);
    }

    public static JsonNode text(String s) {
        return F.textNode(s);
    }

    /**
     * jq's {@code index($i)} ({@code indices($i) | .[0]}) as the queries use it, tested for
     * truthiness inside {@code select}. True when jq would yield a non-null value: a position
     * (0 is truthy in jq) for an array or string haystack, or the head of the member for an object
     * haystack.
     *
     * <pre>
     * def indices($i): if type == "array" and ($i|type) == "array" then .[$i]
     *   elif type == "array" then .[[$i]]
     *   elif type == "string" and ($i|type) == "string" then _strindices($i)
     *   else .[$i] end;
     * </pre>
     */
    public static boolean indexFound(JsonNode haystack, JsonNode needle) {
        if (haystack == null || haystack.isNull()) {
            return false;
        }
        if (haystack.isArray()) {
            List<JsonNode> sub = needle.isArray() ? iterate(needle) : List.of(needle);
            if (sub.isEmpty()) {
                return false; // .[[]] is null in jq
            }
            outer:
            for (int i = 0; i + sub.size() <= haystack.size(); i++) {
                for (int j = 0; j < sub.size(); j++) {
                    if (!eq(haystack.get(i + j), sub.get(j))) {
                        continue outer;
                    }
                }
                return true;
            }
            return false;
        }
        if (haystack.isTextual() && needle.isTextual()) {
            String n = needle.asText();
            return !n.isEmpty() && haystack.asText().contains(n);
        }
        if (haystack.isObject() && needle.isTextual()) {
            JsonNode member = field(haystack, needle.asText());
            if (member.isNull()) {
                return false;
            }
            if (member.isArray()) {
                return member.size() > 0 && truthy(member.get(0));
            }
            throw new JqError("Cannot index " + typeName(member) + " with number");
        }
        if (needle.isTextual()) {
            throw new JqError("Cannot index " + typeName(haystack) + " with string \"" + needle.asText() + "\"");
        }
        throw new JqError("Cannot index " + typeName(haystack) + " with " + typeName(needle));
    }

    /** jq's {@code tostring}: a string is itself, anything else is its compact JSON. */
    public static String tostring(JsonNode v) {
        return v.isTextual() ? v.asText() : JqJson.compact(v);
    }

    /**
     * {@code INDEX(.id)} = {@code reduce .[] as $row ({}; .[$row|.id|tostring] |= $row)}: keyed by the
     * stringified id, last row wins on a duplicate.
     */
    public static Map<String, JsonNode> indexById(JsonNode entries) {
        Map<String, JsonNode> idx = new LinkedHashMap<>();
        for (JsonNode row : iterate(entries)) {
            idx.put(tostring(field(row, "id")), row);
        }
        return idx;
    }

    public static ArrayNode array(List<JsonNode> items) {
        ArrayNode a = F.arrayNode(items.size());
        items.forEach(a::add);
        return a;
    }

    public static String typeName(JsonNode v) {
        if (v == null || v.isNull()) {
            return "null";
        }
        if (v.isBoolean()) {
            return "boolean";
        }
        if (v.isNumber()) {
            return "number";
        }
        if (v.isTextual()) {
            return "string";
        }
        if (v.isArray()) {
            return "array";
        }
        return "object";
    }

    /** jv_dump_string_trunc as jq's error messages use it: at most 11 bytes of the dump, then "...". */
    private static String truncatedDump(JsonNode v) {
        String dump = JqJson.compact(v);
        return dump.length() > 14 ? dump.substring(0, 11) + "..." : dump;
    }
}
