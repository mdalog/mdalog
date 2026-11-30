package com.mdalog.core.grammar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class PrincipleNameTest {

    @Test
    void backtickedNameCell() {
        String body = "`vertical-slice` | Slices are bounded contexts. | D-18 |";
        assertEquals("vertical-slice", PrincipleName.extract(body));
        assertEquals(Optional.of("Slices are bounded contexts. | D-18 |"), PrincipleName.stripNameCell(body));
    }

    @Test
    void bareNameBeforeBar() {
        String body = "vertical-slice | architecture |";
        assertEquals("vertical-slice", PrincipleName.extract(body));
        assertEquals(Optional.of("architecture |"), PrincipleName.stripNameCell(body));
    }

    @Test
    void bareKebabBeforeEmDashIsShardFormAndStripsNothing() {
        String body = "corpus-entries-cross-the-ratify-gate — no corpus-derived entry reaches the index. | — | @derived-from(D-159) |";
        assertEquals("corpus-entries-cross-the-ratify-gate", PrincipleName.extract(body));
        assertTrue(PrincipleName.stripNameCell(body).isEmpty());
    }

    @Test
    void singleSegmentOrEnglishOpeningIsNotAName() {
        assertEquals("", PrincipleName.extract("prefer — the right way | s |"));
        assertEquals("", PrincipleName.extract("Prefer the architecturally-correct solution. | s |"));
        assertEquals("", PrincipleName.extract("one-id-minting - coordinator | s |"));
    }
}
