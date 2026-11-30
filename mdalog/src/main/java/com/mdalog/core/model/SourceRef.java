package com.mdalog.core.model;

/** Where an entry is defined:repo-relative file and 1-based line (schema {@code source}). */
public record SourceRef(String file, int line) {
    public SourceRef {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("source file must not be empty");
        }
        if (line < 1) {
            throw new IllegalArgumentException("source line is 1-based, got " + line);
        }
    }
}
