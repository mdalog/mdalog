package com.mdalog.core.model;

/**
 * Programme-graph extraction-quality disclosure (schema {@code provenance}): {@code defined}
 * when one of the programme grammar's four head forms captured the entry's own row, {@code cited}
 * when the entry is a Pass-2 fallback stub whose content is the first citing line. Absent on sdlc
 * and pdlc entries, whose row extractors only capture real definitions.
 */
public enum Provenance {
    DEFINED("defined"),
    CITED("cited");

    private final String wire;

    Provenance(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }

    @Override
    public String toString() {
        return wire;
    }
}
