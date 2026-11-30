package com.mdalog.core.model;

import java.util.Objects;
import java.util.Optional;

/**
 * A typed edge declared on an entry's row (schema {@code relationships[]}).
 *
 * @param type      wire type token ({@code [a-z][a-z-]*}); see {@link #ratified()} for the enum view
 * @param target    the target entry id, zero-padded canonical form
 * @param amendedBy set only on an edge relocated by an {@code @amends} fold
 * @param entry     only on {@code retracts} edges: the entry whose edge is tombstoned
 * @param edgeType  only on {@code retracts} edges: the edge type being tombstoned
 */
public record Edge(String type, String target, Optional<String> amendedBy, Optional<String> entry,
                   Optional<String> edgeType) {

    public Edge {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(target, "target");
        amendedBy = amendedBy == null ? Optional.empty() : amendedBy;
        entry = entry == null ? Optional.empty() : entry;
        edgeType = edgeType == null ? Optional.empty() : edgeType;
    }

    public static Edge of(String type, String target) {
        return new Edge(type, target, Optional.empty(), Optional.empty(), Optional.empty());
    }

    public static Edge of(EdgeType type, String target) {
        return of(type.wire(), target);
    }

    /** The {@code @retracts(entry,edgeType,target)} triple. */
    public static Edge retracts(String entry, String edgeType, String target) {
        return new Edge(EdgeType.RETRACTS.wire(), target, Optional.empty(), Optional.of(entry), Optional.of(edgeType));
    }

    public Optional<EdgeType> ratified() {
        return EdgeType.fromString(type);
    }

    public boolean is(EdgeType t) {
        return t.wire().equals(type);
    }

    public Edge withAmendedBy(String amender) {
        return new Edge(type, target, Optional.of(amender), entry, edgeType);
    }
}
