package com.mdalog.core.grammar;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mdalog.core.model.Edge;
import java.util.List;
import org.junit.jupiter.api.Test;

class EdgeCellTest {

    @Test
    void typedEdgesInCellOrderFromTheLastCellOfACanonicalRow() {
        List<Edge> edges = EdgeCell.extract("content | section | @supports(D-12) @derived-from(F-7) |", false);
        assertEquals(List.of(Edge.of("supports", "D-12"), Edge.of("derived-from", "F-07")), edges);
    }

    @Test
    void underscoreSpelledTypeIsProseInEveryPath() {
        // The underscore form is rejected everywhere, not canonicalised.
        // Canonical 3-cell row: the cell does not qualify as an edge cell, nothing is scanned.
        assertEquals(List.of(), EdgeCell.extract("content | section | @derived_from(D-01) |", false));
        // Name-stripped principle row: the cell is scanned, but the token is not an edge either.
        assertEquals(List.of(), EdgeCell.extract("statement | @derived_from(D-01) |", true));
    }

    @Test
    void retractionTriplesComeFirstAndAreExcised() {
        List<Edge> edges = EdgeCell.extract(
                "c | s | @amends(D-104) @retracts(D-104, supersedes, Q-64) @resolves(Q-64) |", false);
        assertEquals(List.of(
                Edge.retracts("D-104", "supersedes", "Q-64"),
                Edge.of("amends", "D-104"),
                Edge.of("resolves", "Q-64")), edges);
    }

    @Test
    void malformedRetractionIsDroppedSilently() {
        assertEquals(List.of(Edge.of("amends", "D-01")),
                EdgeCell.extract("c | s | @retracts(D-01,supersedes) @amends(D-01) |", false));
        assertEquals(List.of(), EdgeCell.extract("c | s | @retracts(D-01,supersedes,Q-1 |", false));
    }

    @Test
    void legacyPrincipleTableBareIdsAreDerivedFrom() {
        assertEquals(List.of(Edge.of("derived-from", "D-03"), Edge.of("derived-from", "D-04")),
                EdgeCell.extract("Second principle statement. | D-03, D-04 |", true));
        assertEquals(List.of(), EdgeCell.extract("Second principle statement. | D-03 and prose |", true));
        assertEquals(List.of(), EdgeCell.extract("content | D-03 |", false));
    }

    @Test
    void addressTargetsAreAccepted() {
        assertEquals(List.of(Edge.of("derived-from", "entry_bd45d8f1bc03")),
                EdgeCell.extract("c | s | @derived-from(entry_bd45d8f1bc03) |", false));
    }

    @Test
    void anchoredContentRejoinsRawBars() {
        // Four real fields: the last is an edge cell, so edges + section anchor from the right.
        assertEquals("a | b", EdgeCell.anchoredContent("a | b | section | @supports(D-01) |"));
        // Four real fields, no edge cell: only the section anchors.
        assertEquals("a | b | c", EdgeCell.anchoredContent("a | b | c | d |"));
        // Canonical width (three real fields) is positional: "b" is the section.
        assertEquals("a", EdgeCell.anchoredContent("a | b | section |"));
        assertEquals("a", EdgeCell.anchoredContent("a | section | edges |"));
        assertEquals("a", EdgeCell.anchoredContent("a |"));
        assertEquals("", EdgeCell.anchoredContent(""));
    }

    @Test
    void twoCellRowHasNoEdgeCell() {
        assertEquals(List.of(), EdgeCell.extract("content | @supports(D-01) |", false));
    }
}
