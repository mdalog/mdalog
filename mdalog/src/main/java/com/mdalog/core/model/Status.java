package com.mdalog.core.model;

import java.util.Optional;

/** Lifecycle state, the {@code status} enum of the index schema. */
public enum Status {
    SETTLED("settled"),
    OPEN("open"),
    PARTIALLY_RESOLVED("partially-resolved"),
    REVERSED("reversed"),
    SPECULATIVE("speculative"),
    RESOLVED("resolved");

    private final String wire;

    Status(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }

    @Override
    public String toString() {
        return wire;
    }

    public static Optional<Status> fromString(String wire) {
        for (Status s : values()) {
            if (s.wire.equals(wire)) {
                return Optional.of(s);
            }
        }
        return Optional.empty();
    }
}
