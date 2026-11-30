package com.mdalog.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mdalog.core.Fixtures;
import com.mdalog.core.io.Json;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class EdgeTypeTest {

    @Test
    void enumMatchesTheRatifiedVocabularyInOrder() {
        Map<String, Object> file = Json.asObject(Json.parse(Fixtures.dir("edge-types.json")), "edge-types.json");
        List<String> ratified = Json.asArray(file.get("ratified"), "ratified").stream()
                .map(e -> (String) Json.asObject(e, "entry").get("type")).toList();
        List<String> ours = java.util.Arrays.stream(EdgeType.values()).map(EdgeType::wire).toList();
        assertEquals(ratified, ours);
        assertEquals(13, ours.size());
    }

    @Test
    void roundTrip() {
        assertEquals(Optional.of(EdgeType.DERIVED_FROM), EdgeType.fromString("derived-from"));
        assertEquals("derived-from", EdgeType.DERIVED_FROM.toString());
        assertEquals(Optional.empty(), EdgeType.fromString("relates-to"));
        assertEquals(Optional.empty(), EdgeType.fromString("derived_from"));
    }
}
