package com.mdalog.core.model;

import java.util.Optional;

/**
 * The ratified edge vocabulary: the 13 names in {@code edge-types.json}
 * ({@code ratified[].type}). The wire form is the hyphenated name.
 *
 * <p>Edges on the wire admit any {@code [a-z][a-z-]*} token ({@code relates-to}, {@code blocks},
 * ...), so {@link Edge#type()} is a string and this enum only classifies it; parsing does not
 * reject other tokens.
 */
public enum EdgeType {
    IMPLEMENTS("implements"),
    DERIVED_FROM("derived-from"),
    SUPPORTS("supports"),
    CONTRADICTS("contradicts"),
    REFERENCES("references"),
    SUPERSEDED_BY("superseded-by"),
    SUPERSEDES("supersedes"),
    ANCHOR("anchor"),
    AMENDS("amends"),
    REFINES("refines"),
    RESOLVES("resolves"),
    CLOSES("closes"),
    /** Wire form is the triple {@code @retracts(entry,type,target)} rather than a plain target. */
    RETRACTS("retracts");

    private final String wire;

    EdgeType(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }

    @Override
    public String toString() {
        return wire;
    }

    /** Parses a wire name; empty for anything outside the ratified vocabulary. */
    public static Optional<EdgeType> fromString(String wire) {
        for (EdgeType t : values()) {
            if (t.wire.equals(wire)) {
                return Optional.of(t);
            }
        }
        return Optional.empty();
    }
}
