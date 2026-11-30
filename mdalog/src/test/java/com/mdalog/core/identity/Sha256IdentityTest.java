package com.mdalog.core.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

/** Known-answer addresses for fixed (workflow, sequence, content) inputs. */
class Sha256IdentityTest {

    private final IdentityEncoder encoder = new Sha256Identity();

    @Test
    void matchesIdentityShForTheLegacyEmptyWorkflowSalt() {
        assertEquals("entry_c8cf080b4cc0", encoder.address("", 1, "x\n"));
    }

    @Test
    void matchesIdentityShForAWorkflowSaltedEntry() {
        assertEquals("entry_92c614d4343a", encoder.address("wf-1", 2, "hello"));
        assertEquals("entry_34c2adbc866f", encoder.address("wf-1", 1, ""));
    }

    @Test
    void everyPartOfTheSaltChangesTheAddress() {
        String base = encoder.address("wf-1", 2, "hello");
        assertNotEquals(base, encoder.address("wf-2", 2, "hello"));
        assertNotEquals(base, encoder.address("wf-1", 3, "hello"));
        assertNotEquals(base, encoder.address("wf-1", 2, "hello\n"));
        assertEquals(18, base.length());
    }
}
