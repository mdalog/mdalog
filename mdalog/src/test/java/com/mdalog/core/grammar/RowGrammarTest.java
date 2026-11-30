package com.mdalog.core.grammar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.model.Entry;
import com.mdalog.core.model.Edge;
import com.mdalog.core.model.Status;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class RowGrammarTest {

    private final RowGrammar grammar = new RowGrammar(GraphRegistry.sdlcFallback());

    private Entry parse(String line) {
        return grammar.parse("docs/log.md", 7, line).orElseThrow();
    }

    @Test
    void canonicalRowWithEscapedPipe() {
        Entry b = parse("| D-7 | queued\\|working states | §8 | @refines(D-13) |");
        assertEquals("D-07", b.id());
        assertEquals("decision", b.type());
        assertEquals(Optional.of(Status.SETTLED), b.status());
        assertEquals("queued|working states", b.content());
        assertEquals("queued-working-states", b.slug());
        assertEquals(List.of("D-13"), b.references());
        assertEquals(List.of(Edge.of("refines", "D-13")), b.relationships());
        assertEquals("docs/log.md", b.source().file());
        assertEquals(7, b.source().line());
    }

    @Test
    void boldWrappedIdAndSingleTokenAnnotation() {
        assertEquals("D-07", parse("| **D-07** | bold head | s |").id());
        assertEquals("D-07", parse("| D-07 (superseded) | tagged | s |").id());
        assertEquals("tagged", parse("| D-07 (superseded) | tagged | s |").content());
        assertTrue(grammar.parse("f", 1, "| D-07 (a multi word title) | open | index row |").isEmpty());
        assertTrue(grammar.parse("f", 1, "| D-07 (\"quoted\") | prose | x |").isEmpty());
        assertTrue(grammar.parse("f", 1, "| **D-07 escalated** | prose |").isEmpty());
    }

    @Test
    void questionStatusFromACellElseOpen() {
        assertEquals(Optional.of(Status.OPEN), parse("| Q-01 | An open question | — |").status());
        assertEquals(Optional.of(Status.OPEN), parse("| Q-01 | Q with status cell | open | — |").status());
        assertEquals(Optional.of(Status.RESOLVED), parse("| Q-02 | resolved one | resolved | by D-03 |").status());
        assertEquals(Optional.of(Status.PARTIALLY_RESOLVED), parse("| Q-03 | partial | partial | x |").status());
        assertEquals(Optional.of(Status.PARTIALLY_RESOLVED), parse("| Q-03 | x | partially resolved | x |").status());
        assertEquals(Optional.of(Status.REVERSED), parse("| Q-03 | x | reversed | x |").status());
        // The status cell scan is not confined to questions.
        assertEquals(Optional.of(Status.OPEN), parse("| D-03 | decision | open | x |").status());
        assertEquals(Optional.of(Status.SETTLED), parse("| F-03 | finding |").status());
        assertEquals(Optional.of(Status.SETTLED), parse("| O-03 | observation |").status());
    }

    @Test
    void principleThreeShapes() {
        Entry design = parse("| P-01 | `first-principle` | First principle statement, references D-01. | D-01 |");
        assertEquals(Optional.of("first-principle"), design.name());
        assertEquals("first-principle", design.slug());
        assertEquals("First principle statement, references D-01.", design.content());
        assertEquals(List.of(Edge.of("derived-from", "D-01")), design.relationships());
        assertEquals(List.of("D-01"), design.references());

        Entry spec = parse("| P-01 | first-principle | architecture |");
        assertEquals(Optional.of("first-principle"), spec.name());
        assertEquals("architecture", spec.content());
        assertEquals(List.of(), spec.relationships());

        Entry shard = parse("| P-31 | corpus-entries-cross-the-ratify-gate — no corpus-derived entry. | — | @derived-from(D-159) @derived-from(D-160) |");
        assertEquals(Optional.of("corpus-entries-cross-the-ratify-gate"), shard.name());
        assertEquals("corpus-entries-cross-the-ratify-gate — no corpus-derived entry.", shard.content());
        assertEquals(List.of(Edge.of("derived-from", "D-159"), Edge.of("derived-from", "D-160")), shard.relationships());

        Entry unnamed = parse("| P-32 | Prefer the right way. | Ways of working | @references(D-168) |");
        assertEquals(Optional.empty(), unnamed.name());
        assertEquals("prefer-the-right-way", unnamed.slug());
        assertEquals(List.of(Edge.of("references", "D-168")), unnamed.relationships());
    }

    @Test
    void bulletAndParagraphForms() {
        Entry bullet = parse("- D-01 — The scope is fictional. Bullet-form paragraph definition.");
        assertEquals("D-01", bullet.id());
        assertEquals("The scope is fictional. Bullet-form paragraph definition.", bullet.content());
        assertEquals("the-scope-is-fictional", bullet.slug());
        assertEquals(List.of(), bullet.relationships());

        assertEquals("plain hyphen separator", parse("D-02 - plain hyphen separator").content());
        assertEquals("tagged bullet", parse("- **Q-53** (pinned) — tagged bullet").content());
        assertEquals("Q-53", parse("- **Q-53** (pinned) — tagged bullet").id());
        assertEquals("multi word tag ok here", parse("D-05 (any unquoted words) — multi word tag ok here").content());
        assertEquals(Optional.of(Status.OPEN), parse("- Q-07 — an open question").status());

        // A quoted parenthetical is prose, not a tag; a bare id mid-line or without separator is nothing.
        assertTrue(grammar.parse("f", 1, "- **D-26** (\"Tech stack fixed\") — narrowed").isEmpty());
        assertTrue(grammar.parse("f", 1, "- D-01 / D-02 — two ids").isEmpty());
        assertTrue(grammar.parse("f", 1, "D-01 has no separator").isEmpty());
        assertTrue(grammar.parse("f", 1, "A mid-line citation such as D-06 stays prose.").isEmpty());
    }

    @Test
    void addressKeyedFormsAreTypedFromTheSidecar() {
        RowGrammar typed = new RowGrammar(GraphRegistry.sdlcFallback(),
                java.util.Map.of("entry_9f2c1ab40e75", "question"));
        Entry table = typed.parse("f", 3, "| entry_9f2c1ab40e75 | address keyed | s | @resolves(Q-01) |").orElseThrow();
        assertEquals("entry_9f2c1ab40e75", table.id());
        assertEquals("question", table.type());
        assertEquals(Optional.of(Status.OPEN), table.status());
        assertEquals(List.of(Edge.of("resolves", "Q-01")), table.relationships());
        assertEquals(List.of("Q-01"), table.references());

        Entry bullet = typed.parse("f", 4, "- entry_9f2c1ab40e75 (tag) — bullet address").orElseThrow();
        assertEquals("bullet address", bullet.content());
        Entry para = typed.parse("f", 5, "entry_9f2c1ab40e75 — paragraph address").orElseThrow();
        assertEquals("paragraph address", para.content());

        // No sidecar record: type "unknown", status settled, never guessed.
        Entry unknown = typed.parse("f", 6, "| entry_deadbeefcafe | unrecorded | s |").orElseThrow();
        assertEquals("unknown", unknown.type());
        assertEquals(Optional.of(Status.SETTLED), unknown.status());
        // Not 12 hex digits: not an address at all.
        assertTrue(typed.parse("f", 7, "| entry_deadbeefcafe99 | too long | s |").isEmpty());
        assertTrue(typed.parse("f", 8, "| entry_dead | too short | s |").isEmpty());
    }

    @Test
    void nearMissFollowsTheMinterRule() {
        assertEquals("D-03", grammar.nearMiss("f", 1, "| D-03 (a multi word title) | open | x |").orElseThrow().id());
        assertEquals("D-04", grammar.nearMiss("f", 1, "- **D-4** in bold with prose after").orElseThrow().id());
        assertTrue(grammar.nearMiss("f", 1, "D-12abc glued").isEmpty());
        assertTrue(grammar.nearMiss("f", 1, "| D-999 | sentinel |").isEmpty());
        assertTrue(grammar.nearMiss("f", 1, "prose citing D-06").isEmpty());
        assertTrue(grammar.nearMiss("f", 1, "| entry_9f2c1ab40e75 | not numbered |").isEmpty());
        NearMiss tabbed = grammar.nearMiss("f", 9, "| D-05\tx").orElseThrow();
        assertEquals("| D-05 x", tabbed.text());
        // Cut at 200 bytes, not characters; a split multibyte char decodes to U+FFFD.
        String longLine = "| D-06 " + "é".repeat(120);
        byte[] bytes = longLine.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(new String(bytes, 0, 200, java.nio.charset.StandardCharsets.UTF_8),
                grammar.nearMiss("f", 1, longLine).orElseThrow().text());
    }
}
