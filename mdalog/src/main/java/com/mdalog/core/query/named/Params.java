package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import com.mdalog.core.identity.JqCompactJson;
import com.mdalog.core.query.EntryId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The named-query param loop: {@code key=value} parsing, id normalisation and the content-address
 * swap, in argument order. A malformed pair is exit 2 when reached; an ambiguous address is exit 3.
 */
public final class Params {

    /** {@code ^[a-zA-Z_][a-zA-Z0-9_]*=.*}, where {@code .} does not cross a newline. */
    static final Pattern KEY_VALUE = Pattern.compile("^[a-zA-Z_][a-zA-Z0-9_]*=.*");

    /** The entry id shape: an entry-type letter (or the {@code PD-} form) then {@code -<digits>}. */
    static final Pattern ENTRY_ID_SHAPE = Pattern.compile("^([DPQTFO]|PD-[DHFRQPU])-[0-9]+$");

    private Params() {
    }

    /**
     * The parsed params in two forms. {@code envelope} is the envelope's {@code params} object (a
     * repeated key keeps its first position and takes the last value); {@code bindings} is what the
     * program sees (jq binds a repeated {@code --arg} to its first value). Same keys, same order.
     */
    public record Parsed(Map<String, String> envelope, Map<String, String> bindings) {
    }

    /**
     * Parses and normalises {@code key=value} arguments in order. {@code index} is the document
     * addresses resolve against ({@code .entries[]? | select(.identity == $h) | .id}); a document
     * with no {@code .entries} array resolves nothing, and an unresolved address passes through.
     */
    public static Parsed parse(List<String> args, IndexView index) {
        Map<String, String> params = new LinkedHashMap<>();
        Map<String, String> bindings = new LinkedHashMap<>();
        for (String kv : args) {
            if (!KEY_VALUE.matcher(kv).matches()) {
                throw new QueryExit(2, "{\"error\":\"malformed param (expected key=value)\",\"details\":{\"got\":\"" + kv + "\"}}");
            }
            int eq = kv.indexOf('=');
            String k = kv.substring(0, eq);
            String v = kv.substring(eq + 1);
            if (ENTRY_ID_SHAPE.matcher(v).matches()) {
                v = EntryId.normalize(v);
            }
            if (EntryId.isAddress(v)) {
                v = resolveEntryAddress(v, index);
            }
            params.put(k, v);
            bindings.putIfAbsent(k, v);
        }
        return new Parsed(params, bindings);
    }

    /** The numeric id a content-address denotes in this index, or the address itself when it resolves to nothing. */
    public static String resolveEntryAddress(String raw, IndexView index) {
        if (!EntryId.isAddress(raw)) {
            return raw;
        }
        List<String> hits = new ArrayList<>();
        JsonNode entries = JqValues.field(index.root(), "entries");
        if (entries.isArray() || entries.isObject()) { // `.entries[]?`: an error is an empty stream
            JsonNode h = JqValues.text(raw);
            for (JsonNode b : JqValues.iterate(entries)) {
                if (!b.isObject()) {
                    break; // .identity on a scalar row errors; `?` swallows it and ends the stream
                }
                if (JqValues.eq(JqValues.field(b, "identity"), h)) {
                    hits.add(JqValues.tostring(JqValues.field(b, "id"))); // jq -r
                }
            }
        }
        if (hits.size() > 1) {
            StringBuilder ids = new StringBuilder("[");
            for (int i = 0; i < hits.size(); i++) {
                if (i > 0) {
                    ids.append(',');
                }
                ids.append(JqCompactJson.string(hits.get(i)));
            }
            ids.append(']');
            throw new QueryExit(3, "{\"error\":\"content-address resolves to more than one entry\",\"details\":{\"identity\":\""
                    + raw + "\",\"ids\":" + ids + "}}");
        }
        return hits.size() == 1 ? hits.get(0) : raw;
    }
}
