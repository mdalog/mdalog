package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/**
 * {@code entries.retractions}: {@code [.entries[] | select(.status == "reversed")]}. Without
 * {@code --entries}/{@code --graph} it runs over the union of every registered graph's index,
 * which {@link NamedQueryRunner} builds.
 */
final class Retractions implements NamedQuery {

    private static final JsonNode REVERSED = JqValues.text("reversed");

    @Override
    public String name() {
        return "entries.retractions";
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
                .filter(b -> JqValues.eq(JqValues.field(b, "status"), REVERSED))
                .toList());
    }
}
