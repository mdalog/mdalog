package com.mdalog.core.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Id normalisation: minimum width 2, final segment only, non-ids untouched. */
class EntryIdTest {

    @Test
    void padsToAMinimumOfTwo() {
        assertEquals("D-01", EntryId.normalize("D-1"));
        assertEquals("D-01", EntryId.normalize("D-01"));
        assertEquals("D-01", EntryId.normalize("D-001"));
        assertEquals("P-01", EntryId.normalize("P-1"));
        assertEquals("D-194", EntryId.normalize("D-194"));
        assertEquals("D-194", EntryId.normalize("D-0194"));
        assertEquals("D-100", EntryId.normalize("D-100"));
        assertEquals("D-99", EntryId.normalize("D-99"));
        assertEquals("D-00", EntryId.normalize("D-0"));
        assertEquals("D-00", EntryId.normalize("D-000"));
    }

    @Test
    void splitsOnTheFinalSegmentOnly() {
        assertEquals("PD-D-06", EntryId.normalize("PD-D-6"));
        assertEquals("CE-D-45", EntryId.normalize("CE-D-45"));
        assertEquals("kind-01", EntryId.normalize("kind-1"), "the rule pads ANY word-digits (the caller decides where to apply it)");
    }

    @Test
    void leavesNonIdsAlone() {
        assertEquals("decision", EntryId.normalize("decision"));
        assertEquals("entry_aaaaaaaaaaaa", EntryId.normalize("entry_aaaaaaaaaaaa"));
        assertEquals("", EntryId.normalize(""));
        assertEquals("D-", EntryId.normalize("D-"));
        assertEquals("D-99999999999999999999", EntryId.normalize("D-99999999999999999999"), "string padding, never arithmetic");
        assertEquals("D-01\" | halt_error(\"pwned\") | \"", EntryId.normalize("D-01\" | halt_error(\"pwned\") | \""));
    }

    @Test
    void addressShapeIsExact() {
        assertTrue(EntryId.isAddress("entry_9f2c1ab40e75"));
        assertFalse(EntryId.isAddress("entry_"));
        assertFalse(EntryId.isAddress("entry_aaaaaaaaaaa"));
        assertFalse(EntryId.isAddress("entry_aaaaaaaaaaaaa"));
        assertFalse(EntryId.isAddress("entry_AAAAAAAAAAAA"));
        assertFalse(EntryId.isAddress("entry_zzzzzzzzzzzz"));
    }
}
