package com.mdalog.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.io.Json;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class GraphRegistryTest {

    private static final String CONFIG = """
            {"version":1,"defaultGraph":"sdlc","graphs":{
              "sdlc":{"idPrefix":"","types":{"decision":"D","principle":"P","question":"Q"},
                      "sources":["docs/log.md"],"shardDir":"docs/log","index":"index/entries.json"},
              "research-sac":{"idPrefix":"SAC-","types":{"decision":"D","question":"Q"},"extractor":"programme",
                      "sources":[],"shardDir":"docs/x/log","index":"index/entries.sac.json"}}}
            """;

    @Test
    void parsesGraphsAndResolvesDefault() {
        GraphRegistry r = GraphRegistry.parse(Json.parse(CONFIG));
        assertEquals(List.of("sdlc", "research-sac"), r.graphIds());
        assertEquals("sdlc", r.resolve(Optional.empty()).id());
        GraphDef sac = r.resolve(Optional.of("research-sac"));
        assertTrue(sac.isPrefixed());
        assertEquals(Optional.of("programme"), sac.extractor());
        assertEquals(Optional.of("question"), sac.typeForLetter("Q"));
        assertEquals(List.of("decision", "question"), sac.typeNamesSorted());
        assertFalse(r.resolve(Optional.of("sdlc")).isPrefixed());
    }

    @Test
    void unknownGraphAndBadConfigFailLoudly() {
        GraphRegistry r = GraphRegistry.parse(Json.parse(CONFIG));
        assertThrows(ConfigException.class, () -> r.resolve(Optional.of("nope")));
        assertThrows(ConfigException.class, () -> GraphRegistry.parse(Json.parse("{\"graphs\":{}}")));
        assertThrows(ConfigException.class, () -> GraphRegistry.parse(Json.parse(
                "{\"defaultGraph\":\"x\",\"graphs\":{\"a\":{\"idPrefix\":\"\",\"types\":{},\"sources\":[],\"shardDir\":\"d\",\"index\":\"i\"}}}")));
    }

    @Test
    void fallbackIsTheBuiltInSdlcTripletPlusPdlc() {
        GraphRegistry r = GraphRegistry.fallback();
        GraphDef sdlc = r.resolve(Optional.of("sdlc"));
        assertEquals(List.of("docs/sdlc-design.md", "docs/tech-spec.md", "docs/log.md"), sdlc.sources());
        assertEquals("docs/log", sdlc.shardDir());
        assertEquals(List.of("decision", "finding", "observation", "principle", "question", "thesis"), sdlc.typeNamesSorted());
        assertEquals(sdlc, r.resolve(Optional.empty()), "sdlc stays the default");
        // The built-in pdlc graph, available when no config file exists.
        GraphDef pdlc = r.resolve(Optional.of("pdlc"));
        assertEquals("PD-", pdlc.idPrefix());
        assertEquals(List.of("docs/product/pdlc.md"), pdlc.sources());
        assertEquals("docs/product/log", pdlc.shardDir());
        assertEquals("index/entries.pdlc.json", pdlc.index());
        assertEquals("U", pdlc.types().get("unsorted"));
        assertEquals(List.of("decision", "finding", "hypothesis", "principle", "question", "risk", "unsorted"), pdlc.typeNamesSorted());
        assertEquals(Optional.empty(), pdlc.extractor());
    }

    @Test
    void fallbackCarriesTheThirdBuiltInGraph() {
        GraphRegistry r = GraphRegistry.fallback();
        assertEquals(List.of("sdlc", "pdlc", "pdlc-clusters"), r.graphIds(),
                "graphs.ts's three lifecycle graphs, in its table order");
        GraphDef cl = r.resolve(Optional.of("pdlc-clusters"));
        assertEquals("PD-", cl.idPrefix());
        assertEquals(List.of(), cl.sources(), "clusters are shard-only");
        assertEquals("docs/product/clusters", cl.shardDir());
        assertEquals("index/clusters.pdlc.json", cl.index());
        assertEquals(List.of("cluster", "membership"), cl.typeNamesSorted());
        assertEquals("CL", cl.types().get("cluster"));
        assertEquals("CM", cl.types().get("membership"));
        assertEquals("sdlc", r.resolve(Optional.empty()).id(), "a third graph does not move the default");
        // A research-* programme is not a built-in graph: without a config declaring it,
        // resolving one fails.
        assertThrows(ConfigException.class, () -> r.resolve(Optional.of("research-sac")));
    }

    @Test
    void configErrorsCarryTheD34Envelope() {
        ConfigException undeclared = assertThrows(ConfigException.class, () -> GraphRegistry.parse(Json.parse(
                "{\"defaultGraph\":\"nope\",\"graphs\":{"
                        + "\"alpha\":{\"idPrefix\":\"\",\"types\":{\"decision\":\"D\"},\"sources\":[],\"shardDir\":\"d\",\"index\":\"i\"},"
                        + "\"beta\":{\"idPrefix\":\"\",\"types\":{\"decision\":\"D\"},\"sources\":[],\"shardDir\":\"d\",\"index\":\"i\"}}}")));
        assertEquals("{\"error\":\"defaultGraph names a graph that is not declared\","
                        + "\"details\":{\"defaultGraph\":\"nope\",\"available\":[\"alpha\",\"beta\"]}}",
                undeclared.envelope(), "build-entries.sh, byte for byte");

        ConfigException bad = assertThrows(ConfigException.class, () -> GraphRegistry.parse(Json.parse("{\"graphs\":{}}")));
        assertEquals("{\"error\":\"invalid mdalog.config.json\",\"details\":"
                + "{\"reason\":\".graphs must be a non-empty object of graph defs\"}}", bad.envelope());

        ConfigException malformed = assertThrows(ConfigException.class, () -> GraphRegistry.parse(Json.parse(
                "{\"graphs\":{\"alpha\":{\"idPrefix\":\"\",\"types\":{\"decision\":\"D\"},\"shardDir\":\"d\",\"index\":\"i\"}}}")));
        assertEquals("{\"error\":\"unknown or malformed graph in mdalog.config.json\","
                + "\"details\":{\"graph\":\"alpha\",\"available\":[\"alpha\"]}}", malformed.envelope());

        GraphRegistry two = GraphRegistry.parse(Json.parse(
                "{\"graphs\":{"
                        + "\"alpha\":{\"idPrefix\":\"\",\"types\":{\"decision\":\"D\"},\"sources\":[],\"shardDir\":\"d\",\"index\":\"i\"},"
                        + "\"beta\":{\"idPrefix\":\"\",\"types\":{\"decision\":\"D\"},\"sources\":[],\"shardDir\":\"d\",\"index\":\"i\"}}}"));
        ConfigException ambiguous = assertThrows(ConfigException.class, () -> two.resolve(Optional.empty()));
        assertEquals("{\"error\":\"mdalog.config.json declares multiple graphs; pass graph=<id> or set defaultGraph\","
                + "\"details\":{\"available\":[\"alpha\",\"beta\"]}}", ambiguous.envelope());

        ConfigException unknown = assertThrows(ConfigException.class, () -> two.resolve(Optional.of("nope")));
        assertEquals("{\"error\":\"unknown or malformed graph in mdalog.config.json\","
                + "\"details\":{\"graph\":\"nope\",\"available\":[\"alpha\",\"beta\"]}}", unknown.envelope());

        ConfigException noConfig = assertThrows(ConfigException.class,
                () -> GraphRegistry.fallback().resolve(Optional.of("nope")));
        assertEquals("{\"error\":\"graph= requires mdalog.config.json at the scope root\","
                + "\"details\":{\"graph\":\"nope\",\"available\":[\"sdlc\",\"pdlc\",\"pdlc-clusters\"]}}",
                noConfig.envelope());
    }
}
