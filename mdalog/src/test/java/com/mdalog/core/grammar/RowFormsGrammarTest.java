package com.mdalog.core.grammar;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mdalog.core.Fixtures;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.fold.Extractor;
import com.mdalog.core.io.Json;
import com.mdalog.core.model.Entry;
import com.mdalog.core.grammar.NearMiss;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The table-row grammar probe: {@code fixtures/entries-grammar/row-forms.md} read
 * as {@code docs/log.md}, accepted ids must equal {@code expected-ids.json}.
 * The rejected rows the minter would still count must surface as near-misses
 * ({@code expected-near-miss-ids.json}); the mid-line citation must not.
 */
class RowFormsGrammarTest {

    @Test
    void acceptedIdsMatchTheSharedProbe() throws Exception {
        Path dir = Fixtures.dir("entries-grammar");
        String rowForms = Files.readString(dir.resolve("row-forms.md"));
        List<Object> expected = Json.asArray(Json.parse(dir.resolve("expected-ids.json")), "expected-ids.json");

        Fixtures.MemoryCorpus corpus = new Fixtures.MemoryCorpus().put("docs/log.md", rowForms);
        Extractor.Scan scan = Extractor.scan(GraphRegistry.sdlcFallback(), corpus, new RowGrammar(GraphRegistry.sdlcFallback()));

        assertEquals(expected, scan.raw().stream().map(Entry::id).toList());
        assertEquals(List.of("docs/log.md"), scan.sourceFiles());

        List<Object> expectedNear = Json.asArray(Json.parse(dir.resolve("expected-near-miss-ids.json")), "expected-near-miss-ids.json");
        assertEquals(expectedNear, scan.nearMisses().stream().map(NearMiss::id).toList());
        NearMiss d03 = scan.nearMisses().get(0);
        assertEquals("docs/log.md", d03.file());
        assertEquals(19, d03.line());
        assertEquals("| D-03 (a multi word title) | open | an index row, not a definition |", d03.text());
    }

    @Test
    void annotationRowKeepsItsContentAndSection() throws Exception {
        Path dir = Fixtures.dir("entries-grammar");
        Fixtures.MemoryCorpus corpus = new Fixtures.MemoryCorpus()
                .put("docs/log.md", Files.readString(dir.resolve("row-forms.md")));
        Entry d02 = Extractor.scan(GraphRegistry.sdlcFallback(), corpus, new RowGrammar(GraphRegistry.sdlcFallback())).raw().stream()
                .filter(b -> b.id().equals("D-02")).findFirst().orElseThrow();
        assertEquals("A single-token annotation tags the definition", d02.content());
        assertEquals("a-single-token-annotation-tags-the-definition", d02.slug());
        assertEquals(List.of(), d02.relationships());
    }
}
