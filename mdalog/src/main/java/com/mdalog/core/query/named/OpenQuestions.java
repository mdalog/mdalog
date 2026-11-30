package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/** {@code entries.open-questions}: questions whose status is {@code open} or {@code partially-resolved}. */
final class OpenQuestions implements NamedQuery {

    private static final JsonNode QUESTION = JqValues.text("question");
    private static final JsonNode OPEN = JqValues.text("open");
    private static final JsonNode PARTIAL = JqValues.text("partially-resolved");

    @Override
    public String name() {
        return "entries.open-questions";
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
        return JqValues.array(index.entries().stream()
                .filter(b -> JqValues.eq(JqValues.field(b, "type"), QUESTION))
                .filter(b -> {
                    JsonNode s = JqValues.field(b, "status");
                    return JqValues.eq(s, OPEN) || JqValues.eq(s, PARTIAL);
                })
                .toList());
    }
}
