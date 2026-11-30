package com.mdalog.core.inputs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.mdalog.core.Fixtures;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.io.FileCorpus;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class AliasRegisterTest {

    private static final GraphDef SDLC = GraphRegistry.sdlcFallback();

    @Test
    void registerPathSitsBesideTheShardDirKeyedByGraphId() {
        assertEquals("docs/entry-aliases-sdlc.jsonl", AliasRegister.pathFor(SDLC));
        GraphDef pdlc = graph("pdlc", "docs/product/log");
        GraphDef clusters = graph("pdlc-clusters", "docs/product/clusters");
        assertEquals("docs/product/entry-aliases-pdlc.jsonl", AliasRegister.pathFor(pdlc));
        assertEquals("docs/product/entry-aliases-pdlc-clusters.jsonl", AliasRegister.pathFor(clusters));
        assertEquals("entry-aliases-flat.jsonl", AliasRegister.pathFor(graph("flat", "log")));
    }

    @Test
    void resolvesBothDirectionsFromRealRegisterLines() {
        // fixtures/alias-register/docs/entry-aliases-sdlc.jsonl: the first three mirrored lines and
        // two assigned lines of an alias register.
        AliasRegister reg = AliasRegister.load(new FileCorpus(Fixtures.dir("alias-register")), SDLC);
        assertEquals("docs/entry-aliases-sdlc.jsonl", reg.path());
        assertEquals(5, reg.size());
        assertEquals(Optional.of("D-01"), reg.aliasOf("entry_5b63a5a65cc7"));
        assertEquals(Optional.of("entry_5b63a5a65cc7"), reg.addressOf("D-01"));
        assertEquals(Optional.of("D-279"), reg.aliasOf("entry_43b866c3f8b2"));
        assertEquals(Optional.of("entry_d19257ea7955"), reg.addressOf("F-29"));
        assertEquals(Optional.empty(), reg.aliasOf("entry_000000000000"));
        assertEquals(Optional.empty(), reg.addressOf("D-999"));
    }

    @Test
    void firstClaimantKeepsTheNumber() {
        Fixtures.MemoryCorpus corpus = new Fixtures.MemoryCorpus().put("docs/entry-aliases-sdlc.jsonl",
                "{\"identity\":\"entry_aaaaaaaaaaaa\",\"alias\":\"D-10\",\"type\":\"decision\",\"source\":\"mirrored\"}\n"
                + "\n"
                + "{\"identity\":\"entry_bbbbbbbbbbbb\",\"alias\":\"D-10\",\"type\":\"decision\",\"source\":\"mirrored\"}\n"
                + "{\"identity\":\"entry_bbbbbbbbbbbb\",\"alias\":\"D-11\",\"type\":\"decision\",\"source\":\"assigned\"}\n"
                + "{\"identity\":\"entry_cccccccccccc\",\"type\":\"decision\",\"source\":\"assigned\"}\n");
        AliasRegister reg = AliasRegister.load(corpus, SDLC);
        assertEquals(Optional.of("entry_aaaaaaaaaaaa"), reg.addressOf("D-10"));
        assertEquals(Optional.of("D-10"), reg.aliasOf("entry_aaaaaaaaaaaa"));
        // The loser's first line names D-10, which it does not own; resolve answers with that line
        // anyway (.[0] over records matching the identity), and so does this.
        assertEquals(Optional.of("D-10"), reg.aliasOf("entry_bbbbbbbbbbbb"));
        assertEquals(Optional.of("entry_bbbbbbbbbbbb"), reg.addressOf("D-11"));
        assertEquals(Optional.empty(), reg.aliasOf("entry_cccccccccccc"));
        assertEquals(2, reg.size());
    }

    @Test
    void missingRegisterIsEmptyAndMalformedRegisterThrows() {
        AliasRegister empty = AliasRegister.load(new Fixtures.MemoryCorpus(), SDLC);
        assertEquals(0, empty.size());
        assertEquals(Optional.empty(), empty.aliasOf("entry_5b63a5a65cc7"));

        Fixtures.MemoryCorpus bad = new Fixtures.MemoryCorpus().put("docs/entry-aliases-sdlc.jsonl",
                "{\"identity\":\"entry_aaaaaaaaaaaa\",\"alias\":\"D-10\"}\nnot json\n");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> AliasRegister.load(bad, SDLC));
        assertEquals("register is not valid JSONL: docs/entry-aliases-sdlc.jsonl:2", e.getMessage());
    }

    private static GraphDef graph(String id, String shardDir) {
        return new GraphDef(id, "PD-", Map.of("decision", "D"), List.of(), shardDir, "index/x.json", Optional.empty());
    }
}
