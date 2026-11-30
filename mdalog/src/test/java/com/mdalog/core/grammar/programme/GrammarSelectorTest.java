package com.mdalog.core.grammar.programme;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.Fixtures.MemoryCorpus;
import com.mdalog.core.config.ConfigException;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.grammar.Grammar;
import com.mdalog.core.grammar.GrammarSelector;
import com.mdalog.core.grammar.ProgrammeGrammar;
import com.mdalog.core.grammar.RowGrammar;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.model.Entry;
import com.mdalog.core.model.SourceRef;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Grammar dispatch per graph: {@code RowGrammar} for sdlc, {@code LenientRowGrammar} for pdlc,
 * {@code ProgrammeGrammar} for programmes, plus the extension point (an {@code extractor}
 * naming a class outside the three built-ins).
 */
class GrammarSelectorTest {

    /** A minimal non-built-in {@link Grammar}: public no-arg constructor, one entry per file. */
    public static final class OneEntryPerFileGrammar implements Grammar {
        @Override
        public List<Entry> parse(Corpus corpus, List<String> files) {
            List<Entry> out = new java.util.ArrayList<>();
            for (String file : files) {
                out.add(Entry.parsed(file, "external", Optional.<com.mdalog.core.model.Status>empty(),
                        Optional.empty(), "", String.join("\n", corpus.lines(file)), new SourceRef(file, 1),
                        List.of(), List.of()));
            }
            return out;
        }
    }

    /** No public no-arg constructor: must be rejected, not silently used. */
    public static final class NoPublicNoArgCtorGrammar implements Grammar {
        private NoPublicNoArgCtorGrammar() {
        }

        @Override
        public List<Entry> parse(Corpus corpus, List<String> files) {
            return List.of();
        }
    }

    /** Not a {@link Grammar} at all. */
    public static final class NotAGrammar {
    }

    static GraphDef withExtractor(String extractor) {
        return new GraphDef("custom", "CX-", Map.of("note", "N"), List.of("docs/a.md"),
                "docs/log", "index/custom.json", Optional.of(extractor));
    }

    @Test
    void anExternalGrammarClassNameResolvesAndRuns() {
        Grammar g = GrammarSelector.grammarFor(withExtractor(OneEntryPerFileGrammar.class.getName()), Map.of());
        assertInstanceOf(OneEntryPerFileGrammar.class, g);
        MemoryCorpus corpus = new MemoryCorpus().put("docs/a.md", "hello world");
        List<Entry> entries = g.parse(corpus, List.of("docs/a.md"));
        assertEquals(1, entries.size());
        assertEquals("hello world", entries.get(0).content());
        assertEquals(Optional.empty(), entries.get(0).status(), "a grammar may leave status absent");
    }

    @Test
    void anUnloadableClassNameFailsWithTheD34EnvelopeNotAStackTrace() {
        ConfigException e = assertThrows(ConfigException.class,
                () -> GrammarSelector.grammarFor(withExtractor("not.a.real.Class"), Map.of()));
        assertTrue(e.envelope().contains("not.a.real.Class"), "envelope names the bad value: " + e.envelope());
        assertTrue(e.envelope().startsWith("{\"error\":"), "D-34 shape: " + e.envelope());
    }

    @Test
    void aClassWithNoPublicNoArgConstructorFailsWithTheD34Envelope() {
        ConfigException e = assertThrows(ConfigException.class,
                () -> GrammarSelector.grammarFor(withExtractor(NoPublicNoArgCtorGrammar.class.getName()), Map.of()));
        assertTrue(e.envelope().contains(NoPublicNoArgCtorGrammar.class.getName()));
    }

    @Test
    void aClassThatIsNotAGrammarFailsWithTheD34Envelope() {
        ConfigException e = assertThrows(ConfigException.class,
                () -> GrammarSelector.grammarFor(withExtractor(NotAGrammar.class.getName()), Map.of()));
        assertTrue(e.envelope().contains(NotAGrammar.class.getName()));
    }

    @Test
    void sdlcGetsTheRowGrammar() {
        assertInstanceOf(RowGrammar.class, GrammarSelector.grammarFor(GraphRegistry.sdlcFallback(), Map.of()));
    }

    @Test
    void pdlcGetsTheLenientRowGrammar() {
        assertInstanceOf(LenientRowGrammar.class, GrammarSelector.grammarFor(LenientRowGrammarTest.pdlc(), Map.of()));
        GraphDef explicitRow = new GraphDef("pdlc", "PD-", Map.of("decision", "D"), List.of("docs/pdlc.md"),
                "docs/product/log", "index/entries.pdlc.json", Optional.of("row"));
        assertInstanceOf(LenientRowGrammar.class, GrammarSelector.grammarFor(explicitRow, Map.of()));
    }

    @Test
    void programmeGraphsGetTheProgrammeGrammar() {
        assertInstanceOf(ProgrammeGrammar.class, GrammarSelector.grammarFor(ProgrammeGrammarTest.FX, Map.of()));
    }

    @Test
    void theSameRowReadsDifferentlyPerFoldMode() {
        // The pdlc grammar keeps the edge target as written; the sdlc grammar pads it.
        String pdlcRow = "| PD-D-01 | text | §1 | @supports(PD-D-2) |\n";
        MemoryCorpus pd = new MemoryCorpus().put("docs/pdlc.md", pdlcRow);
        List<Entry> pdEntries = GrammarSelector.grammarFor(LenientRowGrammarTest.pdlc(), Map.of()).parse(pd, List.of("docs/pdlc.md"));
        assertEquals("PD-D-2", pdEntries.get(0).relationships().get(0).target());

        String sdlcRow = "| D-01 | text | §1 | @supports(D-2) |\n";
        MemoryCorpus sd = new MemoryCorpus().put("docs/log.md", sdlcRow);
        List<Entry> sdEntries = GrammarSelector.grammarFor(GraphRegistry.sdlcFallback(), Map.of()).parse(sd, List.of("docs/log.md"));
        assertEquals("D-02", sdEntries.get(0).relationships().get(0).target());
    }
}
