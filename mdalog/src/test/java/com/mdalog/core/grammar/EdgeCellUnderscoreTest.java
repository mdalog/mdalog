package com.mdalog.core.grammar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.model.Edge;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * An underscore-spelled edge type is prose, never an edge.
 * {@code @derived_from(...)} is rejected in every path (a name-stripped row, a canonical
 * 3-cell row, a retraction argument) and never normalised to {@code derived-from}.
 */
class EdgeCellUnderscoreTest {

    @Test
    @DisplayName("an underscore-spelled type yields no typed edge, where the hyphen form does")
    void underscoreIsNotAnEdge() {
        List<Edge> hyphen = EdgeCell.extract("statement | @derived-from(D-01) |", true);
        assertEquals(1, hyphen.size(), "the hyphen form is an edge");
        assertEquals("derived-from", hyphen.get(0).type());

        assertTrue(EdgeCell.extract("statement | @derived_from(D-01) |", true).isEmpty(),
                "the underscore form is prose, not an edge");
    }

    @Test
    @DisplayName("an underscore-spelled type is no edge in a canonical 3-cell row either")
    void underscoreIsNotAnEdgeInACanonicalRow() {
        assertEquals(List.of(Edge.of("derived-from", "D-01")),
                EdgeCell.extract("content | section | @derived-from(D-01) |", false));
        assertEquals(List.of(), EdgeCell.extract("content | section | @derived_from(D-01) |", false));
    }

    @Test
    @DisplayName("an underscored type drops the whole retraction, as a malformed argument does")
    void underscoreInRetractsDropsTheRetraction() {
        assertEquals(1, EdgeCell.extract("statement | @retracts(D-01,supports,D-02) |", true).size());
        assertTrue(EdgeCell.extract("statement | @retracts(D-01,derived_from,D-02) |", true).isEmpty(),
                "an underscored retraction type is malformed, so the retraction is dropped");
    }
}
