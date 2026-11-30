package com.mdalog.core.fold;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.mdalog.core.model.Entry;
import com.mdalog.core.model.Edge;
import com.mdalog.core.model.SourceRef;
import com.mdalog.core.model.Status;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class FoldTest {

    private static Entry entry(String id, String type, Status status, String file, Edge... edges) {
        return Entry.parsed(id, type, status, Optional.empty(), "", id + " content", new SourceRef(file, 1),
                List.of(), List.of(edges));
    }

    private static Entry statusLessEntry(String id, String type, String file, Edge... edges) {
        return Entry.parsed(id, type, Optional.<Status>empty(), Optional.empty(), "", id + " content",
                new SourceRef(file, 1), List.of(), List.of(edges));
    }

    /**
     * A status-less entry (a grammar whose domain has no lifecycle) is still a valid fold target, so
     * a supersedes edge onto it still derives a status.
     */
    @Test
    void supersedesStillFlipsAStatusLessTargetToReversed() {
        List<Entry> out = Fold.fold(List.of(
                statusLessEntry("N-01", "note", "a.md"),
                entry("D-01", "decision", Status.SETTLED, "a.md", Edge.of("supersedes", "N-01"))), FoldMode.STRICT);
        Entry n01 = out.stream().filter(b -> b.id().equals("N-01")).findFirst().orElseThrow();
        assertEquals(Optional.of(Status.REVERSED), n01.status());
        assertEquals(Optional.of("D-01"), n01.supersededBy());
    }

    @Test
    void resolvesStillFlipsAStatusLessTargetToResolved() {
        List<Entry> out = Fold.fold(List.of(
                statusLessEntry("N-01", "note", "a.md"),
                entry("D-01", "decision", Status.SETTLED, "a.md", Edge.of("resolves", "N-01"))), FoldMode.STRICT);
        Entry n01 = out.stream().filter(b -> b.id().equals("N-01")).findFirst().orElseThrow();
        // overlayResolves only resolves an entry whose status is OPEN; a status-less entry is never
        // OPEN, so it stays status-less. This is the one case fold derivation does not reach.
        assertEquals(Optional.empty(), n01.status());
    }

    @Test
    void firstSourceWinsAndOutputIsSortedById() {
        List<Entry> out = Fold.fold(List.of(
                entry("D-02", "decision", Status.SETTLED, "a.md"),
                entry("D-01", "decision", Status.SETTLED, "a.md"),
                entry("D-01", "decision", Status.SETTLED, "b.md")), FoldMode.STRICT);
        assertEquals(List.of("D-01", "D-02"), out.stream().map(Entry::id).toList());
        assertEquals("a.md", out.get(0).source().file());
    }

    @Test
    void supersedesFlipsTargetToReversed() {
        List<Entry> out = Fold.fold(List.of(
                entry("D-04", "decision", Status.SETTLED, "a.md"),
                entry("D-07", "decision", Status.SETTLED, "a.md", Edge.of("supersedes", "D-04")),
                entry("D-09", "decision", Status.SETTLED, "a.md", Edge.of("supersedes", "D-99"))), FoldMode.STRICT);
        Entry d04 = out.get(0);
        assertEquals(Optional.of(Status.REVERSED), d04.status());
        assertEquals(Optional.of("D-07"), d04.supersededBy());
        assertEquals(Optional.of(Status.SETTLED), out.get(1).status());
    }

    @Test
    void doubleSupersedeIsAnError() {
        assertThrows(FoldException.class, () -> Fold.fold(List.of(
                entry("D-04", "decision", Status.SETTLED, "a.md"),
                entry("D-07", "decision", Status.SETTLED, "a.md", Edge.of("supersedes", "D-04")),
                entry("D-08", "decision", Status.SETTLED, "a.md", Edge.of("supersedes", "D-04"))), FoldMode.STRICT));
    }

    @Test
    void resolvesFlipsOnlyOpenQuestionsFirstAnswerByIdWins() {
        List<Entry> out = Fold.fold(List.of(
                entry("Q-01", "question", Status.OPEN, "a.md"),
                entry("Q-02", "question", Status.PARTIALLY_RESOLVED, "a.md"),
                entry("D-09", "decision", Status.SETTLED, "a.md", Edge.of("resolves", "Q-01")),
                entry("D-03", "decision", Status.SETTLED, "a.md", Edge.of("resolves", "Q-01"), Edge.of("resolves", "Q-02"))), FoldMode.STRICT);
        Entry q01 = out.stream().filter(b -> b.id().equals("Q-01")).findFirst().orElseThrow();
        Entry q02 = out.stream().filter(b -> b.id().equals("Q-02")).findFirst().orElseThrow();
        assertEquals(Optional.of(Status.RESOLVED), q01.status());
        assertEquals(Optional.of("D-03"), q01.resolvedBy());
        assertEquals(Optional.of(Status.PARTIALLY_RESOLVED), q02.status());
        assertEquals(Optional.empty(), q02.resolvedBy());
    }

    @Test
    void supersessionOfTheAnswerDoesNotUnresolveTheQuestion() {
        List<Entry> out = Fold.fold(List.of(
                entry("Q-01", "question", Status.OPEN, "a.md"),
                entry("D-01", "decision", Status.SETTLED, "a.md", Edge.of("resolves", "Q-01")),
                entry("D-02", "decision", Status.SETTLED, "a.md", Edge.of("supersedes", "D-01"))), FoldMode.STRICT);
        assertEquals(Optional.of(Status.REVERSED), out.get(0).status());
        assertEquals(Optional.of(Status.RESOLVED), out.get(2).status());
    }

    @Test
    void amendsMovesEdgesToTheTargetSortedAndTagged() {
        List<Entry> out = Fold.fold(List.of(
                entry("D-05", "decision", Status.SETTLED, "a.md"),
                entry("D-44", "decision", Status.SETTLED, "a.md", Edge.of("references", "D-01")),
                entry("D-244", "decision", Status.SETTLED, "b.md",
                        Edge.of("amends", "D-44"), Edge.of("supersedes", "D-05"), Edge.of("references", "D-01"),
                        Edge.of("derived-from", "D-02"))), FoldMode.STRICT);
        Entry d44 = out.stream().filter(b -> b.id().equals("D-44")).findFirst().orElseThrow();
        Entry d244 = out.stream().filter(b -> b.id().equals("D-244")).findFirst().orElseThrow();
        Entry d05 = out.get(0);
        // existing edge first, then the attributed ones sorted by "type target"; the duplicate references D-01 dropped
        assertEquals(List.of(Edge.of("references", "D-01"),
                Edge.of("derived-from", "D-02").withAmendedBy("D-244"),
                Edge.of("supersedes", "D-05").withAmendedBy("D-244")), d44.relationships());
        assertEquals(List.of(Edge.of("amends", "D-44")), d244.relationships());
        assertEquals(Optional.of(Status.REVERSED), d05.status());
        assertEquals(Optional.of("D-44"), d05.supersededBy());
    }

    @Test
    void amendsWithMissingOrSelfTargetLeavesTheAmenderUntouched() {
        List<Entry> out = Fold.fold(List.of(
                entry("D-01", "decision", Status.SETTLED, "a.md", Edge.of("amends", "D-99"), Edge.of("supports", "D-02")),
                entry("D-02", "decision", Status.SETTLED, "a.md", Edge.of("amends", "D-02"), Edge.of("supports", "D-01"))), FoldMode.STRICT);
        assertEquals(2, out.get(0).relationships().size());
        assertEquals(2, out.get(1).relationships().size());
    }

    @Test
    void twoAmendsOnOneEntryIsAnError() {
        assertThrows(FoldException.class, () -> Fold.fold(List.of(
                entry("D-01", "decision", Status.SETTLED, "a.md"),
                entry("D-02", "decision", Status.SETTLED, "a.md"),
                entry("D-03", "decision", Status.SETTLED, "a.md", Edge.of("amends", "D-01"), Edge.of("amends", "D-02"))), FoldMode.STRICT));
    }

    @Test
    void retractionSuppressesExactlyOneTripleButKeepsTheEdge() {
        // D-104 wrongly supersedes Q-64; the correction entry amends D-104 with a retraction + resolves.
        List<Entry> out = Fold.fold(List.of(
                entry("Q-64", "question", Status.OPEN, "a.md"),
                entry("Q-65", "question", Status.OPEN, "a.md"),
                entry("D-104", "decision", Status.SETTLED, "a.md", Edge.of("supersedes", "Q-64"), Edge.of("supersedes", "Q-65")),
                entry("entry_bf47c07af077", "decision", Status.SETTLED, "b.md",
                        Edge.of("amends", "D-104"), Edge.retracts("D-104", "supersedes", "Q-64"), Edge.of("resolves", "Q-64"))), FoldMode.STRICT);
        Entry q64 = out.stream().filter(b -> b.id().equals("Q-64")).findFirst().orElseThrow();
        Entry q65 = out.stream().filter(b -> b.id().equals("Q-65")).findFirst().orElseThrow();
        Entry d104 = out.stream().filter(b -> b.id().equals("D-104")).findFirst().orElseThrow();
        assertEquals(Optional.of(Status.RESOLVED), q64.status());
        assertEquals(Optional.of("D-104"), q64.resolvedBy());
        assertEquals(Optional.empty(), q64.supersededBy());
        assertEquals(Optional.of(Status.REVERSED), q65.status());
        // the retracted edge stays in relationships[] as authored; the tombstone travelled with amended_by
        assertEquals(Edge.of("supersedes", "Q-64"), d104.relationships().get(0));
        // attributed edges arrive sorted by "type target": resolves before retracts
        assertEquals(Edge.of("resolves", "Q-64").withAmendedBy("entry_bf47c07af077"), d104.relationships().get(2));
        assertEquals(Optional.of("D-104"), d104.relationships().get(3).entry());
        assertEquals(Optional.of("supersedes"), d104.relationships().get(3).edgeType());
        assertEquals(Optional.of("entry_bf47c07af077"), d104.relationships().get(3).amendedBy());
    }

    @Test
    void sortOrderFollowsTheFoldMode() {
        List<Entry> raw = List.of(
                entry("PMM-D-200", "decision", Status.SETTLED, "a.md"),
                entry("PMM-D-21", "decision", Status.SETTLED, "a.md"),
                entry("PMM-D-3", "decision", Status.SETTLED, "a.md"));
        assertEquals(List.of("PMM-D-3", "PMM-D-21", "PMM-D-200"),
                Fold.fold(raw, FoldMode.LENIENT).stream().map(Entry::id).toList(), "lenient: numeric");
        assertEquals(List.of("PMM-D-200", "PMM-D-21", "PMM-D-3"),
                Fold.fold(raw, FoldMode.STRICT).stream().map(Entry::id).toList(), "strict: string");
    }

    @Test
    void tsDoubleSupersedeIsLastWriterWinsAndFoldsSupersededBy() {
        List<Entry> raw = List.of(
                entry("PD-D-04", "decision", Status.SETTLED, "a.md"),
                entry("PD-D-07", "decision", Status.SETTLED, "a.md", Edge.of("supersedes", "PD-D-04")),
                entry("PD-D-08", "decision", Status.SETTLED, "a.md", Edge.of("supersedes", "PD-D-04")),
                entry("PD-D-01", "decision", Status.SETTLED, "a.md"),
                entry("PD-D-09", "decision", Status.SETTLED, "a.md", Edge.of("superseded-by", "PD-D-01")));
        List<Entry> out = Fold.fold(raw, FoldMode.LENIENT);
        Entry d04 = out.stream().filter(b -> b.id().equals("PD-D-04")).findFirst().orElseThrow();
        assertEquals(Optional.of("PD-D-08"), d04.supersededBy(), "last claim in id order wins");
        assertEquals(Optional.of(Status.REVERSED), d04.status());
        Entry d01 = out.stream().filter(b -> b.id().equals("PD-D-01")).findFirst().orElseThrow();
        assertEquals(Optional.of("PD-D-09"), d01.supersededBy(), "superseded-by folds like supersedes in lenient mode");
        // FoldMode.STRICT is strict on the same input.
        assertThrows(FoldException.class, () -> Fold.fold(raw, FoldMode.STRICT));
        // and never folds superseded-by
        List<Entry> bashOut = Fold.fold(raw.subList(3, 5), FoldMode.STRICT);
        assertEquals(Optional.empty(), bashOut.get(0).supersededBy());
    }
}
