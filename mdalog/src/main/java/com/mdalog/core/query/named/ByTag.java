package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/**
 * {@code entries.by-tag}: {@code [.entries[] | select((.tags // []) | index($tag))]}. jq's
 * {@code index} makes a position of 0 a hit (0 is truthy) and a string {@code tags} a substring
 * match; see {@link JqValues#indexFound}.
 */
final class ByTag implements NamedQuery {

    @Override
    public String name() {
        return "entries.by-tag";
    }

    @Override
    public List<String> params() {
        return List.of("tag");
    }

    @Override
    public String missingParamMessage() {
        return "jq: error: $tag is not defined at <top-level>, line 12:\n"
                + "[.entries[] | select((.tags // []) | index($tag))]                                        \n"
                + "jq: 1 compile error";
    }

    @Override
    public JsonNode run(IndexView index, Map<String, String> params) {
        JsonNode tag = JqValues.text(params.get("tag"));
        JsonNode empty = JqValues.F.arrayNode();
        return JqValues.array(index.entries().stream()
                .filter(b -> JqValues.indexFound(JqValues.alt(JqValues.field(b, "tags"), empty), tag))
                .toList());
    }
}
