package com.mdalog.core.model;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Where an entry appears (schema {@code occurrences[]}): a {@code code} surface has a path and
 * line, {@code doc} a path and optional section, {@code conversation} a path and optional turn.
 * Merged from {@code index/annotations.json}, never scanned here; sdlc only.
 */
public record Occurrence(String type, String path, OptionalInt line, Optional<String> section, OptionalInt turn) {
    public Occurrence {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(path, "path");
        line = line == null ? OptionalInt.empty() : line;
        section = section == null ? Optional.empty() : section;
        turn = turn == null ? OptionalInt.empty() : turn;
    }

    public static Occurrence code(String path, int line) {
        return new Occurrence("code", path, OptionalInt.of(line), Optional.empty(), OptionalInt.empty());
    }
}
