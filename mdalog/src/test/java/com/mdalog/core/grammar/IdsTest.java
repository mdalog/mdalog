package com.mdalog.core.grammar;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class IdsTest {

    @Test
    void paddingIsTwoDigitsMinimum() {
        assertEquals("D-01", Ids.padded("D", 1));
        assertEquals("D-123", Ids.padded("D", 123));
        assertEquals("D-07", Ids.normalize("D-7"));
        assertEquals("D-07", Ids.normalize("D-007"));
        assertEquals("PD-D-06", Ids.normalize("PD-D-6"));
        assertEquals("entry_9f2c1ab40e75", Ids.normalize("entry_9f2c1ab40e75"));
    }

    @Test
    void referencesAreNormalisedDedupedAndExcludeSelf() {
        assertEquals(List.of("D-04", "PD-D-06", "F-07"),
                Ids.references("see D-4, then PD-D-06 and D-04 again, F-7; self D-12", "D-12"));
    }

    @Test
    void prefixedIdIsNeverNibbledIntoABareOne() {
        assertEquals(List.of("PD-D-06"), Ids.references("realizing PD-D-06", "D-08"));
    }

    @Test
    void leftBoundaryGuardSkipsSubstringsOfLongerTokens() {
        assertEquals(List.of(), Ids.references("PEP-668 is a Python thing", "D-62"));
        // A hyphen is not a letter, so "-D-06" style neighbours still match.
        assertEquals(List.of("D-06"), Ids.references("x-D-06", "D-01"));
        // Matching resumes right after each id, so back-to-back ids both count.
        assertEquals(List.of("D-01", "D-02"), Ids.references("D-01D-02", "D-99"));
    }

    @Test
    void addressesAreReferencesToo() {
        assertEquals(List.of("entry_bd45d8f1bc03", "Q-105"), Ids.references("entry_bd45d8f1bc03 answers Q-105", "D-01"));
    }
}
