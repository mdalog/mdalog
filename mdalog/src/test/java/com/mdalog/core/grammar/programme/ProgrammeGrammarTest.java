package com.mdalog.core.grammar.programme;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.Fixtures.MemoryCorpus;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.grammar.ProgrammeGrammar;
import com.mdalog.core.model.Entry;
import com.mdalog.core.model.Provenance;
import com.mdalog.core.model.Status;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The programme grammar, form by form, over an in-memory corpus. */
class ProgrammeGrammarTest {

    static GraphDef graph(String id, String prefix) {
        Map<String, String> types = new LinkedHashMap<>();
        types.put("decision", "D");
        types.put("question", "Q");
        return new GraphDef(id, prefix, types, List.of("docs/a.md", "docs/b.md"), "docs/log", "index/x.json",
                Optional.of("programme"));
    }

    static final GraphDef FX = graph("research-fx", "FX-");

    static List<Entry> extract(GraphDef g, String a, String b) {
        MemoryCorpus corpus = new MemoryCorpus().put("docs/a.md", a).put("docs/b.md", b);
        return new ProgrammeGrammar(g).parse(corpus,List.of("docs/a.md", "docs/b.md"));
    }

    static List<Entry> extract(String a) {
        return extract(FX, a, "");
    }

    static Entry only(List<Entry> entries, String id) {
        return entries.stream().filter(b -> b.id().equals(id)).findFirst().orElseThrow();
    }

    static List<String> ids(List<Entry> entries) {
        List<String> out = new ArrayList<>();
        entries.forEach(b -> out.add(b.id()));
        return out;
    }

    @Test
    void tableFormReadsTheContentCellOnlyAndAcceptsATag() {
        List<Entry> entries = extract("| **FX-D-01** (draft) | The content cell. | §1 | edges |\n"
                + "|  `FX-D-02`  |   spaced   |\n");
        assertEquals("The content cell.", only(entries, "FX-D-01").content());
        assertEquals("spaced", only(entries, "FX-D-02").content());
        assertEquals(Provenance.DEFINED, only(entries, "FX-D-01").provenance().orElseThrow());
    }

    @Test
    void headingFormTakesEmDashHyphenOrNoSeparator() {
        List<Entry> entries = extract("#### `FX-D-01` — Em dash title\n\n## FX-D-02 - Hyphen title\n\n# **FX-D-03** Bare title\n");
        assertEquals("Em dash title", only(entries, "FX-D-01").content());
        assertEquals("Hyphen title", only(entries, "FX-D-02").content());
        assertEquals("Bare title", only(entries, "FX-D-03").content());
        assertEquals(1, only(entries, "FX-D-01").source().line());
        assertEquals(5, only(entries, "FX-D-03").source().line());
    }

    @Test
    void bulletFormToleratesALateClosingBoldWrapperAndAnAnnotation() {
        List<Entry> entries = extract("- **FX-D-01 — Title.** Body after the wrapper closes.\n"
                + "- FX-D-02 (draft) — annotated body\n"
                + "- FX-D-03 no separator at all\n"
                + "- FX-D-04x is not this id\n");
        assertEquals("Title.** Body after the wrapper closes.", only(entries, "FX-D-01").content());
        assertEquals("annotated body", only(entries, "FX-D-02").content());
        assertEquals("no separator at all", only(entries, "FX-D-03").content());
        assertEquals(List.of("FX-D-01", "FX-D-02", "FX-D-03"), ids(entries), "FX-D-04x is neither defined nor cited");
    }

    @Test
    void paragraphFormNeedsASeparatorOtherwiseTheMentionIsOnlyCited() {
        List<Entry> entries = extract("FX-D-01 — a paragraph definition\n\nFX-D-02 without a separator is a citation\n");
        Entry defined = only(entries, "FX-D-01");
        Entry cited = only(entries, "FX-D-02");
        assertEquals("a paragraph definition", defined.content());
        assertEquals(Provenance.DEFINED, defined.provenance().orElseThrow());
        assertEquals("FX-D-02 without a separator is a citation", cited.content());
        assertEquals(Provenance.CITED, cited.provenance().orElseThrow());
        assertEquals(3, cited.source().line());
        assertTrue(cited.references().isEmpty(), "a cited stub carries no references");
    }

    @Test
    void continuationGatherStopsAtThreeLinesOrANewBlock() {
        List<Entry> entries = extract("FX-D-01 — first\n  second  \nthird\nfourth\nfifth\n"
                + "FX-D-02 — one\ntwo\n\nnot part\n"
                + "FX-D-03 — alpha\n## heading stops\n"
                + "FX-D-04 — beta\n| table stops |\n"
                + "FX-D-05 — gamma\n- bullet stops\n"
                + "FX-D-06 — delta\nFX-Q-01 next id stops\n");
        assertEquals("first second third fourth", only(entries, "FX-D-01").content());
        assertEquals("one two", only(entries, "FX-D-02").content());
        assertEquals("alpha", only(entries, "FX-D-03").content());
        assertEquals("beta", only(entries, "FX-D-04").content());
        assertEquals("gamma", only(entries, "FX-D-05").content());
        assertEquals("delta", only(entries, "FX-D-06").content());
        assertEquals("FX-Q-01 next id stops", only(entries, "FX-Q-01").content());
    }

    @Test
    void contentIsCappedWithAnEllipsis() {
        String longWord = "x".repeat(700);
        List<Entry> entries = extract("FX-D-01 — " + longWord + "\n\nsee FX-D-02 " + longWord + "\n");
        assertEquals(601, only(entries, "FX-D-01").content().length());
        assertTrue(only(entries, "FX-D-01").content().endsWith("…"));
        assertEquals(301, only(entries, "FX-D-02").content().length());
        assertTrue(only(entries, "FX-D-02").content().endsWith("…"));
    }

    @Test
    void referencesUseTheLiteralVocabulary() {
        // The bare sdlc branch also fires inside a sibling programme's id (CE-D-09 -> D-09): a
        // known quirk, pinned here as the expected behaviour.
        List<Entry> entries = extract("FX-D-01 — cites D-1, PD-D-2, FX-Q-03, CE-D-09, FX-D-01 itself and entry_0123456789ab.\n");
        assertEquals(List.of("D-01", "PD-D-02", "FX-Q-03", "D-09"), only(entries, "FX-D-01").references());
        assertEquals(Provenance.CITED, only(entries, "FX-Q-03").provenance().orElseThrow(), "the mention stubs FX-Q-03");
        assertEquals(List.of("FX-D-01", "FX-Q-03"), ids(entries));
    }

    @Test
    void aDefinitionInALaterFileBeatsACitationInAnEarlierOne() {
        List<Entry> entries = extract(FX, "The plan mentions FX-D-01 early.\n", "FX-D-01 — the real definition\n");
        Entry b = only(entries, "FX-D-01");
        assertEquals(Provenance.DEFINED, b.provenance().orElseThrow());
        assertEquals("docs/b.md", b.source().file());
    }

    @Test
    void firstDefinitionWinsAcrossFilesAndWithinOne() {
        List<Entry> entries = extract(FX, "FX-D-01 — first\nFX-D-01 — second\n", "FX-D-01 — third\n");
        assertEquals("first", only(entries, "FX-D-01").content());
        assertEquals(1, entries.size());
    }

    @Test
    void fencedBlocksAreInvisibleButKeepLineNumbers() {
        List<Entry> entries = extract("```md\nFX-D-01 — illustrative only\nsee FX-D-02\n```\nFX-D-03 — real\n");
        assertEquals(List.of("FX-D-03"), ids(entries));
        assertEquals(5, only(entries, "FX-D-03").source().line());
    }

    @Test
    void questionsOpenDecisionsSettle() {
        List<Entry> entries = extract("FX-Q-01 — asked\nFX-D-01 — decided\n");
        assertEquals(Optional.of(Status.OPEN), only(entries, "FX-Q-01").status());
        assertEquals(Optional.of(Status.SETTLED), only(entries, "FX-D-01").status());
        assertTrue(only(entries, "FX-D-01").name().isEmpty());
        assertTrue(only(entries, "FX-D-01").relationships().isEmpty(), "no typed edges in the programme grammar");
    }

    @Test
    void curatedRetractionsFlipStatusAndAttachTheNote() {
        List<Entry> entries = extract("FX-D-18 — the draft\nFX-D-19 — untouched\n");
        String note = "Retracted after review: the cited source does not say this. docs/log.md:12";
        List<Entry> overlaid = ProgrammeRetractions.apply(entries,
                List.of(new ProgrammeRetractions.Retraction("FX-D-18", note),
                        new ProgrammeRetractions.Retraction("FX-D-99", "names an id this build did not produce")));
        Entry retracted = only(overlaid, "FX-D-18");
        assertEquals(Optional.of(Status.REVERSED), retracted.status());
        assertEquals(note, retracted.retractionNote().orElseThrow());
        assertEquals(Optional.of(Status.SETTLED), only(overlaid, "FX-D-19").status());
        assertTrue(only(overlaid, "FX-D-19").retractionNote().isEmpty());
        // A retraction naming an id this build did not produce is a silent no-op.
        assertEquals(2, overlaid.size());
    }

    @Test
    void idsAreKeptAsWrittenAndSortedNumericallyByTheFold() {
        // The grammar reports scan order; the build's one sort is the fold's, numeric under FoldMode.LENIENT.
        List<Entry> entries = extract("FX-D-10 — ten\nFX-D-2 — two\nFX-Q-1 — q\n");
        assertEquals(List.of("FX-D-10", "FX-D-2", "FX-Q-1"), ids(entries));
        assertEquals(List.of("FX-D-2", "FX-D-10", "FX-Q-1"),
                ids(com.mdalog.core.fold.Fold.fold(entries, com.mdalog.core.fold.FoldMode.LENIENT)));
    }

    @Test
    void slugFollowsTheLenientRules() {
        List<Entry> entries = extract("FX-D-01 — **Three lenses, all deliverable.** Every topic answers.\n"
                + "FX-D-02 — Ünïcode Title: rest\n");
        assertEquals("three-lenses", only(entries, "FX-D-01").slug());
        assertEquals("n-code-title", only(entries, "FX-D-02").slug());
    }
}
