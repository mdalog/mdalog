package com.mdalog.core.grammar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SlugTest {

    @Test
    void authoredNameWins() {
        assertEquals("vertical-slice", Slug.derive("Slices are bounded contexts.", "vertical-slice"));
    }

    @Test
    void firstClauseLowercasedAndHyphenated() {
        assertEquals("the-scope-is-fictional", Slug.derive("The scope is fictional. Bullet-form paragraph definition.", ""));
        assertEquals("a-cross-graph-decision-realizing-pd-d-06-from-the",
                Slug.derive("A cross-graph decision realizing PD-D-06 from the PDLC graph", ""));
    }

    @Test
    void clauseCutsOnlyAtPunctuationFollowedBySpaceOrEnd() {
        // "v1.2" is not a clause boundary; ": " is.
        assertEquals("release-v1-2-ships-now", Slug.derive("Release v1.2 ships now: with notes", ""));
        assertEquals("ends-here", Slug.derive("Ends here.", ""));
    }

    @Test
    void markdownEmphasisIsStrippedBeforeSplitting() {
        assertEquals("append-only-edge-amendment-via-amends",
                Slug.derive("**Append-only edge amendment via @amends.** An entry may", ""));
        assertEquals("one-id-minting-coordinator-scoped", Slug.derive("`one-id-minting-coordinator` — scoped", ""));
    }

    @Test
    void cappedAtTenWordsThenSixtyBytesOnAWordBoundary() {
        assertEquals("one-two-three-four-five-six-seven-eight-nine-ten",
                Slug.derive("one two three four five six seven eight nine ten eleven twelve", ""));
        String longWords = "supercalifragilistic expialidocious antidisestablishmentarianism floccinaucinihilipilification";
        String slug = Slug.derive(longWords, "");
        assertTrue(slug.length() <= 60, slug);
        assertEquals("supercalifragilistic-expialidocious", slug);
        String single = "a".repeat(70);
        assertEquals("a".repeat(60), Slug.derive(single, ""));
    }

    @Test
    void nonAsciiCollapsesToOneHyphenAndAsciiOnlyLowercasing() {
        assertEquals("caf-au-lait", Slug.derive("Café au lait", ""));
        assertEquals("a-b", Slug.derive("A — B", ""));
        // U+0130 lowercases to "i" + combining dot in Unicode; lowercasing here is ASCII-only and leaves it alone.
        assertEquals("x-y", Slug.derive("XİY", ""));
        assertEquals("", Slug.derive("—", ""));
    }
}
