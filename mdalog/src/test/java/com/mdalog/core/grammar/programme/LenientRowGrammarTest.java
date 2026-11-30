package com.mdalog.core.grammar.programme;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.Fixtures.MemoryCorpus;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.grammar.NearMiss;
import com.mdalog.core.model.Entry;
import com.mdalog.core.model.Edge;
import com.mdalog.core.model.Status;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** {@link LenientRowGrammar} with the {@code PD-} prefix (the pdlc graph), point by point. */
class LenientRowGrammarTest {

    static GraphDef pdlc() {
        Map<String, String> types = new LinkedHashMap<>();
        types.put("decision", "D");
        types.put("hypothesis", "H");
        types.put("finding", "F");
        types.put("risk", "R");
        types.put("question", "Q");
        types.put("principle", "P");
        types.put("unsorted", "U");
        return new GraphDef("pdlc", "PD-", types, List.of("docs/pdlc.md"), "docs/product/log", "index/entries.pdlc.json",
                Optional.empty());
    }

    static final GraphDef PDLC = pdlc();

    static List<Entry> extract(String text) {
        return new LenientRowGrammar(PDLC).parse(new MemoryCorpus().put("docs/pdlc.md", text), List.of("docs/pdlc.md"));
    }

    static Entry one(String line) {
        List<Entry> entries = extract(line + "\n");
        assertEquals(1, entries.size(), "expected one entry from: " + line);
        return entries.get(0);
    }

    @Test
    void canonicalRowWithEdgesAndReferences() {
        Entry b = one("| PD-D-01 | Content citing PD-H-2 and D-7. | §1 | @references(PD-H-02) @supports(D-7) |");
        assertEquals("decision", b.type());
        assertEquals(Optional.of(Status.SETTLED), b.status());
        assertEquals("Content citing PD-H-2 and D-7.", b.content());
        assertEquals("content-citing-pd-h-2-and-d-7", b.slug());
        assertEquals(List.of("PD-H-02", "D-07"), b.references(), "references are zero-padded");
        assertEquals(List.of(Edge.of("references", "PD-H-02"), Edge.of("supports", "D-7")), b.relationships(),
                "edge targets are not padded by the lenient grammar");
        assertEquals(1, b.source().line());
    }

    @Test
    void statusDefaultsFollowTheType() {
        assertEquals(Optional.of(Status.OPEN), one("| PD-H-01 | hypothesis | §1 |").status());
        assertEquals(Optional.of(Status.OPEN), one("| PD-R-01 | risk | §1 |").status());
        assertEquals(Optional.of(Status.OPEN), one("| PD-U-01 | unsorted | §1 |").status());
        assertEquals(Optional.of(Status.OPEN), one("| PD-Q-01 | question | §1 |").status());
        assertEquals(Optional.of(Status.SETTLED), one("| PD-F-01 | finding | §1 |").status());
    }

    @Test
    void explicitStatusCellsWinInPriorityOrder() {
        assertEquals(Optional.of(Status.RESOLVED), one("| PD-Q-01 | q | resolved |").status());
        assertEquals(Optional.of(Status.PARTIALLY_RESOLVED), one("| PD-Q-02 | q | partial |").status());
        assertEquals(Optional.of(Status.RESOLVED), one("| PD-Q-03 | q | open | resolved |").status());
        assertEquals(Optional.of(Status.OPEN), one("| PD-D-01 | d | open |").status(), "applies to every type");
        assertEquals(Optional.of(Status.SETTLED), one("| PD-D-02 | is resolved in prose | §1 |").status(), "cell-exact only");
    }

    @Test
    void headAcceptsASingleTokenTagAndNothingLooser() {
        assertEquals("PD-D-02", one("| PD-D-02 (superseded) | text | §1 |").id());
        assertTrue(extract("| PD-D-03 (two words) | text | §1 |\n").isEmpty());
        assertTrue(extract("| **PD-D-04** | bold head is a near-miss here | §1 |\n").isEmpty());
        assertTrue(extract("|  PD-D-05 | two spaces | §1 |\n").isEmpty());
        assertTrue(extract("- PD-D-06 — bullet form is row-grammar only\n").isEmpty());
    }

    @Test
    void escapedPipesDecodeAndRawPipesRightAnchor() {
        Entry escaped = one("| PD-D-03 | a \\| b | §1 | @references(PD-D-01) |");
        assertEquals("a | b", escaped.content());
        assertEquals(List.of(Edge.of("references", "PD-D-01")), escaped.relationships());
        Entry raw = one("| PD-D-04 | lane: a|b | §1 | @references(PD-D-01) |");
        assertEquals("lane: a|b", raw.content());
        assertEquals(List.of(Edge.of("references", "PD-D-01")), raw.relationships());
        // A raw bar in a 3-cell row leaves it at canonical width (3 fields), so the grammar stays on
        // the positional path and reads the truncated content.
        Entry rawNoEdges = one("| PD-D-05 | lane: a|b | §1 |");
        assertEquals("lane: a", rawNoEdges.content());
        assertTrue(rawNoEdges.relationships().isEmpty());
        Entry emptyEdges = one("| PD-D-06 | text | §1 | |");
        assertTrue(emptyEdges.relationships().isEmpty());
        assertEquals("text", emptyEdges.content());
    }

    @Test
    void retractionTriplesAndNoUnderscoreAliases() {
        Entry r = one("| PD-D-06 | t | §1 | @retracts(PD-D-01,supersedes,PD-D-02) @resolves(PD-Q-1) |");
        assertEquals(List.of(Edge.retracts("PD-D-01", "supersedes", "PD-D-02"), Edge.of("resolves", "PD-Q-1")),
                r.relationships());
        Entry u = one("| PD-D-07 | t | §1 | @derived_from(PD-D-01) |");
        assertTrue(u.relationships().isEmpty(), "only hyphenated edge types are read");
        assertEquals(List.of("PD-D-01"), u.references(), "the id still counts as a reference");
    }

    @Test
    void principleOwnCellNameAndBareDerivedFromList() {
        Entry p = one("| PD-P-01 | `vertical-slice` | Statement text | PD-D-01, D-02 |");
        assertEquals(Optional.of("vertical-slice"), p.name());
        assertEquals("vertical-slice", p.slug());
        assertEquals("Statement text", p.content());
        assertEquals(List.of(Edge.of("derived-from", "PD-D-01"), Edge.of("derived-from", "D-02")), p.relationships());
        Entry bare = one("| PD-P-02 | plain-name | Statement | @implements(PD-D-01) |");
        assertEquals(Optional.of("plain-name"), bare.name());
        assertEquals(List.of(Edge.of("implements", "PD-D-01")), bare.relationships());
    }

    @Test
    void principleShardFormKeepsTheFusedNameInContent() {
        Entry p = one("| PD-P-03 | two-words — statement | §1 | |");
        assertEquals(Optional.of("two-words"), p.name());
        assertEquals("two-words — statement", p.content());
        Entry bt = one("| PD-P-04 | `ticked` — statement | §1 | |");
        assertEquals(Optional.of("ticked"), bt.name());
        Entry none = one("| PD-P-05 | single — statement | §1 | |");
        assertTrue(none.name().isEmpty(), "one bare word before the dash is not a kebab name");
    }

    @Test
    void addressHeadsTypeThroughTheSidecarMap() {
        String line = "| entry_0123456789ab | text | §1 |\n";
        MemoryCorpus corpus = new MemoryCorpus().put("docs/pdlc.md", line);
        assertEquals("unknown", new LenientRowGrammar(PDLC).parse(corpus, List.of("docs/pdlc.md")).get(0).type());
        assertEquals("decision", new LenientRowGrammar(PDLC, Map.of("entry_0123456789ab", "decision"))
                .parse(corpus, List.of("docs/pdlc.md")).get(0).type());
    }

    @Test
    void fencedRowsAreIgnoredAndLineNumbersKept() {
        List<Entry> entries = extract("```\n| PD-D-01 | fenced | §1 |\n```\n| PD-D-02 | real | §1 |\n");
        assertEquals(1, entries.size());
        assertEquals("PD-D-02", entries.get(0).id());
        assertEquals(4, entries.get(0).source().line());
    }

    @Test
    void nearMissesAreTheMinterShapedLinesTheHeadRejects() {
        String text = "| **PD-D-01** | bold | §1 |\n"
                + "| PD-D-02 (two words) | index row | open |\n"
                + "- PD-D-03 — bullet\n"
                + "| PD-D-04 | captured | §1 |\n"
                + "| PD-D-999 | sentinel | §1 |\n"
                + "as noted in PD-D-05, mid-line\n";
        MemoryCorpus corpus = new MemoryCorpus().put("docs/pdlc.md", text);
        List<NearMiss> near = new LenientRowGrammar(PDLC).nearMisses(corpus, List.of("docs/pdlc.md"));
        List<String> ids = new ArrayList<>();
        near.forEach(n -> ids.add(n.id()));
        assertEquals(List.of("PD-D-01", "PD-D-02", "PD-D-03"), ids);
        assertEquals(2, near.get(1).line());
        assertEquals("| PD-D-02 (two words) | index row | open |", near.get(1).text());
    }
}
