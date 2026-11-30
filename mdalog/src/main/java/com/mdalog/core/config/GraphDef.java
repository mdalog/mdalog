package com.mdalog.core.config;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One graph from {@code mdalog.config.json}. {@code types} maps the type name to its id letter(s)
 * in declaration order ({@code "decision": "D"}); the letters are what the row grammar recognises
 * after {@code idPrefix}.
 *
 * @param extractor {@code "programme"} for the research graphs (the lenient programme grammar);
 *                  {@code "row"} / {@code "lenient-row"} or absent for the two built-in row grammars
 *                  (prefix-dispatched); any other value is a fully qualified {@code Grammar}
 *                  class name, resolved by {@code GrammarSelector}
 */
public record GraphDef(String id,
                       String idPrefix,
                       Map<String, String> types,
                       List<String> sources,
                       String shardDir,
                       String index,
                       Optional<String> extractor) {

    public GraphDef {
        Objects.requireNonNull(id, "id");
        idPrefix = idPrefix == null ? "" : idPrefix;
        types = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(types, "types")));
        sources = List.copyOf(Objects.requireNonNull(sources, "sources"));
        Objects.requireNonNull(shardDir, "shardDir");
        Objects.requireNonNull(index, "index");
        extractor = extractor == null ? Optional.empty() : extractor;
    }

    /** Prefixed graphs (pdlc, the programmes) carry {@code graph} in the envelope; sdlc does not. */
    public boolean isPrefixed() {
        return !idPrefix.isEmpty();
    }

    /** The type name for an id letter ({@code "D"} to {@code "decision"}), empty when undeclared. */
    public Optional<String> typeForLetter(String letter) {
        for (Map.Entry<String, String> e : types.entrySet()) {
            if (e.getValue().equals(letter)) {
                return Optional.of(e.getKey());
            }
        }
        return Optional.empty();
    }

    /** Declared type names, sorted: the order {@code counts} keys take. */
    public List<String> typeNamesSorted() {
        return types.keySet().stream().sorted().toList();
    }
}
