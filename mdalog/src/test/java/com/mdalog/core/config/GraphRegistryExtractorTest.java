package com.mdalog.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.io.Json;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** A non-string {@code extractor} is malformed config, never the implicit row grammar. */
class GraphRegistryExtractorTest {

    private static String config(String extractorJson) {
        return "{\"version\":1,\"graphs\":{\"g\":{\"idPrefix\":\"G-\",\"types\":{\"note\":\"N\"},"
                + "\"extractor\":" + extractorJson + ",\"sources\":[],\"shardDir\":\"d\",\"index\":\"i.json\"}}}";
    }

    @Test
    void aNumberAnObjectAnArrayOrABooleanIsRejectedNamingTheGraph() {
        for (String bad : new String[] {"1", "{}", "[]", "true"}) {
            ConfigException e = assertThrows(ConfigException.class,
                    () -> GraphRegistry.parse(Json.parse(config(bad))), bad);
            assertTrue(e.getMessage().contains("malformed graph"), e.getMessage());
            assertEquals("g", e.details().get("graph"));
        }
    }

    @Test
    void aStringIsKeptAndAbsenceStaysAbsent() {
        assertEquals(Optional.of("x.Y"), GraphRegistry.parse(Json.parse(config("\"x.Y\""))).resolve(Optional.of("g")).extractor());
        String absent = config("\"programme\"").replace("\"extractor\":\"programme\",", "");
        assertEquals(Optional.empty(), GraphRegistry.parse(Json.parse(absent)).resolve(Optional.of("g")).extractor());
    }
}
