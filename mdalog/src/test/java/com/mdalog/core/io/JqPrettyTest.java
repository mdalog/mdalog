package com.mdalog.core.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.mdalog.core.Fixtures;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * jq 1.7's bytes, captured on the box at authoring time ({@code jq .} / {@code jq -c .} over the
 * document below) and pinned here; plus, when {@code jq} is on PATH, a live cross-check over the
 * two fixture envelopes.
 */
class JqPrettyTest {

    /** Escapes, a DEL, a control char, raw non-ASCII, a literal 1.0, 1e2, a 20-digit integer, nested empties. */
    static final String DOC = "{\"a\":[],\"b\":{},\"c\":[1,{\"d\":\"x\\u007fy\\u0001\\u00e9/\\u2028\"}],\"e\":1.0,\"f\":1e2,"
            + "\"h\":12345678901234567890,\"i\":0.1,\"j\":true,\"k\":null,\"l\":\"\\\"\\\\\\n\\t\\b\\f\\r\",\"m\":[[],{}],"
            + "\"n\":{\"o\":{\"p\":[1]}}}";

    static final String PRETTY = String.join("\n",
            "{",
            "  \"a\": [],",
            "  \"b\": {},",
            "  \"c\": [",
            "    1,",
            "    {",
            "      \"d\": \"x\\u007fy\\u0001é/ \"",
            "    }",
            "  ],",
            "  \"e\": 1.0,",
            "  \"f\": 1E+2,",
            "  \"h\": 12345678901234567890,",
            "  \"i\": 0.1,",
            "  \"j\": true,",
            "  \"k\": null,",
            "  \"l\": \"\\\"\\\\\\n\\t\\b\\f\\r\",",
            "  \"m\": [",
            "    [],",
            "    {}",
            "  ],",
            "  \"n\": {",
            "    \"o\": {",
            "      \"p\": [",
            "        1",
            "      ]",
            "    }",
            "  }",
            "}");

    static final String COMPACT = "{\"a\":[],\"b\":{},\"c\":[1,{\"d\":\"x\\u007fy\\u0001é/ \"}],\"e\":1.0,\"f\":1E+2,"
            + "\"h\":12345678901234567890,\"i\":0.1,\"j\":true,\"k\":null,\"l\":\"\\\"\\\\\\n\\t\\b\\f\\r\",\"m\":[[],{}],"
            + "\"n\":{\"o\":{\"p\":[1]}}}";

    @Test
    void prettyIsJqsTwoSpaceLayoutWithEmptiesInline() {
        assertEquals(PRETTY, JqPretty.pretty(Json.parseExact(DOC)));
    }

    @Test
    void compactIsJqDashC() {
        assertEquals(COMPACT, JqPretty.compact(Json.parseExact(DOC)));
    }

    @Test
    void scalarsAndEmptyContainers() {
        assertEquals("\"s\"", JqPretty.pretty("s"));
        assertEquals("[]", JqPretty.pretty(List.of()));
        assertEquals("{}", JqPretty.pretty(new java.util.LinkedHashMap<>()));
        assertEquals("42", JqPretty.pretty(42));
        assertEquals("null", JqPretty.compact(null));
        assertEquals("[\n  []\n]", JqPretty.pretty(List.of(List.of())));
        assertEquals("3", JqPretty.compact(3.0), "an integral double prints as an integer");
        assertEquals("1.5", JqPretty.compact(1.5));
    }

    @Test
    void agreesWithJqOnTheFixtureEnvelopesWhenJqIsInstalled() throws Exception {
        assumeTrue(onPath("jq"), "jq not on PATH");
        for (String fixture : List.of("entries-corpus/expected.json", "entries-programme/expected.json")) {
            Path file = Fixtures.dir(fixture.substring(0, fixture.indexOf('/'))).resolve("expected.json");
            Object tree = Json.parseExact(Files.readString(file, StandardCharsets.UTF_8));
            assertEquals(jq(".", file), JqPretty.pretty(tree) + "\n", "jq . " + fixture);
            assertEquals(jq("-c", file), JqPretty.compact(tree) + "\n", "jq -c . " + fixture);
        }
    }

    /**
     * The index-writer byte pin ({@code entries-corpus/expected-index.jq.json}) is jq's own output,
     * so the fixture that guards the written index cannot drift into another two-space format.
     */
    @Test
    void theWrittenIndexPinIsJqsOwnOutput() throws Exception {
        assumeTrue(onPath("jq"), "jq not on PATH");
        Path file = Fixtures.dir("entries-corpus").resolve("expected-index.jq.json");
        assertEquals(Files.readString(file, StandardCharsets.UTF_8), jq(".", file), "the pin is jq-idempotent");
    }

    private static boolean onPath(String exe) {
        String path = System.getenv("PATH");
        if (path == null) {
            return false;
        }
        for (String dir : path.split(java.io.File.pathSeparator)) {
            if (Files.isExecutable(Path.of(dir, exe))) {
                return true;
            }
        }
        return false;
    }

    /** {@code jq . file} or {@code jq -c . file}. */
    private static String jq(String flag, Path file) throws Exception {
        List<String> cmd = flag.equals(".") ? List.of("jq", ".", file.toString()) : List.of("jq", flag, ".", file.toString());
        Process q = new ProcessBuilder(cmd).start();
        try (InputStream in = q.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            in.transferTo(out);
            q.waitFor();
            return out.toString(StandardCharsets.UTF_8);
        }
    }
}
