package com.mdalog.core.query.named;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.mdalog.core.query.EntryId;
import com.mdalog.core.query.IndexStore;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The jq builtins the named queries lean on, pinned to what jq 1.7 does (each expectation was run through jq). */
class JqSemanticsTest {

    /** Parsed the way an index is read: float literals kept exact, as jq 1.7 keeps them. */
    static JsonNode j(String json) {
        return IndexLoader.parse(json);
    }

    @Test
    void indexIsTruthyAtPositionZeroAndSubstringOnStrings() throws Exception {
        assertTrue(JqValues.indexFound(j("[\"a\",\"b\"]"), JqValues.text("a")), "[\"a\",\"b\"] | index(\"a\") = 0, truthy");
        assertFalse(JqValues.indexFound(j("[\"a\",\"b\"]"), JqValues.text("c")));
        assertTrue(JqValues.indexFound(j("\"abc\""), JqValues.text("b")), "string haystack: _strindices");
        assertFalse(JqValues.indexFound(j("\"abc\""), JqValues.text("")), "\"abc\" | index(\"\") = null");
        assertFalse(JqValues.indexFound(j("null"), JqValues.text("a")));
        assertFalse(JqValues.indexFound(j("[1,\"1\"]"), JqValues.text("2")));
        assertTrue(JqValues.indexFound(j("[1,\"1\"]"), JqValues.text("1")), "position 1");
        assertFalse(JqValues.indexFound(j("[[1],[1]]"), j("[1]")), "an array needle is a subsequence: [[1],[1]] | index([1]) = null");
        assertTrue(JqValues.indexFound(j("[1,2,3]"), j("[2,3]")));
        assertThrows(JqError.class, () -> JqValues.indexFound(j("5"), JqValues.text("a")));
    }

    @Test
    void iterateAndFieldFollowJqErrors() throws Exception {
        JqError e = assertThrows(JqError.class, () -> JqValues.iterate(j("null")));
        assertEquals("Cannot iterate over null (null)", e.getMessage());
        assertEquals("Cannot iterate over string (\"abcdefghij...)", assertThrows(JqError.class, () -> JqValues.iterate(j("\"abcdefghijklmnop\""))).getMessage());
        assertEquals("Cannot iterate over number (5)", assertThrows(JqError.class, () -> JqValues.iterate(j("5"))).getMessage());
        assertEquals(List.of(j("1"), j("2")), JqValues.iterate(j("{\"x\":1,\"y\":2}")), ".[] on an object yields its values");
        assertEquals("Cannot index string with string \"x\"", assertThrows(JqError.class, () -> JqValues.field(j("\"s\""), "x")).getMessage());
        assertTrue(JqValues.field(j("null"), "x").isNull());
        assertTrue(JqValues.field(j("{}"), "x").isNull());
    }

    @Test
    void altAndTruthinessAndEquality() throws Exception {
        assertEquals(j("[]"), JqValues.alt(j("null"), j("[]")));
        assertEquals(j("[]"), JqValues.alt(j("false"), j("[]")));
        assertEquals(j("0"), JqValues.alt(j("0"), j("[]")), "0 is truthy");
        assertEquals(j("\"\""), JqValues.alt(j("\"\""), j("[]")), "\"\" is truthy");
        assertTrue(JqValues.eq(j("1"), j("1.0")));
        assertFalse(JqValues.eq(j("1"), j("\"1\"")));
        assertTrue(JqValues.eq(null, j("null")));
    }

    @Test
    void indexByIdKeysByTostringAndLastWins() throws Exception {
        Map<String, JsonNode> idx = JqValues.indexById(j("[{\"id\":\"D-01\",\"v\":1},{\"id\":7},{\"id\":null},{\"id\":\"D-01\",\"v\":2}]"));
        assertEquals(List.of("D-01", "7", "null"), List.copyOf(idx.keySet()));
        assertEquals(2, idx.get("D-01").get("v").asInt());
    }

    @Test
    void compactJsonMatchesJqDashC() throws Exception {
        String src = "{\"b\":[1,2.5,true,null],\"a\":\"q\\\"\\\\\\t\\n\\u0001\\u007f\\u00e9/\",\"n\":100000000000000000000}";
        assertEquals("{\"b\":[1,2.5,true,null],\"a\":\"q\\\"\\\\\\t\\n\\u0001\\u007fé/\",\"n\":100000000000000000000}", JqJson.compact(j(src)));
        // jq 1.7 prints an untouched literal in decNumber's canonical form: `echo '[1e100,0.1,1.5e3,1500,1E-7,1.0]' | jq -c .`
        assertEquals("[1E+100,0.1,1.5E+3,1500,1E-7,1.0]", JqJson.compact(j("[1e100,0.1,1.5e3,1500,1E-7,1.0]")));
        assertEquals("{\"a\":[{},[]],\"b\":-3}", JqJson.compact(j("{\"a\":[{},[]],\"b\":-3}")));
    }

    @Test
    void jqLineIsTheParserLineWhenTheValueEnds() {
        assertEquals(0, IndexStore.jqLine("{\"a\":null}"));
        assertEquals(1, IndexStore.jqLine("{\"a\":null}\n"));
        assertEquals(1, IndexStore.jqLine("{\"a\":null}\n\n\n"), "trailing blank lines are never read");
        assertEquals(3, IndexStore.jqLine("{\n\"a\":\nnull}\n"));
    }

    @Test
    void normaliseEntryIdPadsToAMinimumOfTwo() {
        // Params delegates to EntryId; the shape guard stays here.
        assertEquals("D-07", EntryId.normalize("D-7"));
        assertEquals("D-07", EntryId.normalize("D-0007"));
        assertEquals("D-00", EntryId.normalize("D-0"));
        assertEquals("D-100", EntryId.normalize("D-0100"));
        assertEquals("D-194", EntryId.normalize("D-194"));
        assertEquals("PD-D-06", EntryId.normalize("PD-D-6"));
        assertEquals("anything", EntryId.normalize("anything"));
        assertTrue(Params.ENTRY_ID_SHAPE.matcher("PD-D-6").matches());
        assertFalse(Params.ENTRY_ID_SHAPE.matcher("PD-CL-5").matches(), "a cluster id is not entry-shaped and is never padded");
        assertFalse(Params.ENTRY_ID_SHAPE.matcher("entry_0000000000a1").matches());
        assertTrue(EntryId.isAddress("entry_0000000000a1"));
        assertFalse(EntryId.isAddress("entry_0000000000A1"), "exactly 12 lowercase hex");
    }

    @Test
    void summaryProjectionOnlyNarrowsEntryBearingArrays() throws Exception {
        JsonNode entries = j("[{\"id\":\"D-01\",\"type\":\"decision\",\"status\":\"settled\",\"slug\":\"s\",\"content\":\"c\",\"name\":null,"
                + "\"source\":{\"file\":\"f.md\",\"line\":3},\"superseded_by\":\"D-02\",\"extra\":1}]");
        assertEquals("[{\"id\":\"D-01\",\"type\":\"decision\",\"status\":\"settled\",\"slug\":\"s\",\"source\":\"f.md:3\",\"superseded_by\":\"D-02\"}]",
                JqJson.compact(SummaryProjection.apply(entries)));
        JsonNode notEntries = j("[{\"id\":\"PD-CL-01\",\"name\":\"x\"}]");
        assertEquals(notEntries, SummaryProjection.apply(notEntries), "no content field: passes through");
        JsonNode mixed = j("[{\"id\":\"D-01\",\"content\":\"c\"},{\"id\":\"D-02\"}]");
        assertEquals(mixed, SummaryProjection.apply(mixed), "all() must hold for every row");
        assertEquals(j("[]"), SummaryProjection.apply(j("[]")));
        assertEquals(j("{\"id\":1,\"content\":2}"), SummaryProjection.apply(j("{\"id\":1,\"content\":2}")), "a single object is not an array");
        JsonNode stringSource = j("[{\"id\":\"O-01\",\"content\":\"c\",\"source\":\"f.md:41\"}]");
        assertEquals("[{\"id\":\"O-01\",\"source\":\"f.md:41\"}]", JqJson.compact(SummaryProjection.apply(stringSource)));
    }
}
