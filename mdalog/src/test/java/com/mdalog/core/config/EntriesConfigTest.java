package com.mdalog.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.mdalog.core.io.Corpus;
import com.mdalog.core.io.FileCorpus;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code .entries-config.json}, the per-repo source list at the scope root: it beats
 * {@code mdalog.config.json} for a bare build and loses to an explicit {@code graph=}. It
 * overrides the source list only; the shard dir, the index path and the type set stay the
 * built-in sdlc ones.
 */
class EntriesConfigTest {

    private static final String SDLC_CONFIG = """
            {"version":1,"graphs":{"sdlc":{"idPrefix":"","types":{"decision":"D"},
              "sources":["docs/other.md"],"shardDir":"other/log","index":"index/other.json"}}}
            """;

    private static Corpus corpus(Path root, String... pairs) throws Exception {
        for (int i = 0; i < pairs.length; i += 2) {
            Path f = root.resolve(pairs[i]);
            Files.createDirectories(f.getParent());
            Files.writeString(f, pairs[i + 1]);
        }
        return new FileCorpus(root);
    }

    @Test
    void overridesTheDefaultScanListButNotTheGraphShape(@TempDir Path tmp) throws Exception {
        Corpus c = corpus(tmp,
                "notes/decisions.md", "- D-01 — a decision in a custom-located file.\n",
                ".entries-config.json", "{\"schema_version\": 1, \"sources\": [\"notes/decisions.md\"]}\n");
        GraphDef def = GraphRegistry.resolveBuild(c, Optional.empty());
        assertEquals(List.of("notes/decisions.md"), def.sources());
        assertEquals("sdlc", def.id());
        assertEquals("docs/log", def.shardDir(), "shard dir stays the built-in sdlc one");
        assertEquals("index/entries.json", def.index(), "so does the index path");
        assertEquals(List.of("decision", "finding", "observation", "principle", "question", "thesis"),
                def.typeNamesSorted(), "and the six sdlc types");
    }

    @Test
    void withNeitherFileItIsTheBuiltInTriplet(@TempDir Path tmp) throws Exception {
        GraphDef def = GraphRegistry.resolveBuild(corpus(tmp), Optional.empty());
        assertEquals(List.of("docs/sdlc-design.md", "docs/tech-spec.md", "docs/log.md"), def.sources());
    }

    @Test
    void beatsMdalogConfigOnABareBuildAndLosesToAnExplicitGraph(@TempDir Path tmp) throws Exception {
        Corpus c = corpus(tmp,
                ".entries-config.json", "{\"sources\": [\"notes/decisions.md\"]}\n",
                GraphRegistry.CONFIG_FILE, SDLC_CONFIG);
        assertEquals(List.of("notes/decisions.md"), GraphRegistry.resolveBuild(c, Optional.empty()).sources(),
                ".entries-config.json > mdalog.config.json for a bare build");
        assertEquals(List.of("docs/other.md"), GraphRegistry.resolveBuild(c, Optional.of("sdlc")).sources(),
                "an explicit graph= always resolves through the config plane");
    }

    @Test
    void anOutrankedMdalogConfigIsNeverEvenRead(@TempDir Path tmp) throws Exception {
        // mdalog.config.json is never opened in this case, so a malformed one
        // beside a valid .entries-config.json cannot fail the build.
        Corpus c = corpus(tmp,
                ".entries-config.json", "{\"sources\": [\"notes/decisions.md\"]}\n",
                GraphRegistry.CONFIG_FILE, "{ not json at all");
        assertEquals(List.of("notes/decisions.md"), GraphRegistry.resolveBuild(c, Optional.empty()).sources());
    }

    @Test
    void malformedEntriesConfigIsAnErrorEnvelope(@TempDir Path tmp) throws Exception {
        String envelope = "{\"error\":\"invalid .entries-config.json\",\"details\":{\"file\":\".entries-config.json\","
                + "\"reason\":\".sources must be a non-empty array of relative file paths\"}}";
        for (String bad : List.of(
                "{\"schema_version\": 1, \"sources\": \"not-an-array\"}\n",
                "{\"schema_version\": 1}\n",
                "{\"sources\": [\"ok.md\", 7]}\n",
                "not json at all\n")) {
            Corpus c = corpus(tmp, ".entries-config.json", bad);
            ConfigException e = assertThrows(ConfigException.class,
                    () -> GraphRegistry.resolveBuild(c, Optional.empty()), bad);
            assertEquals(envelope, e.envelope(), bad);
        }
    }

    @Test
    void anEmptySourcesArrayPassesValidation(@TempDir Path tmp) throws Exception {
        // The check is "an array whose elements are all strings", which holds vacuously for an
        // empty array, so `[]` is accepted despite the "non-empty" wording in the validation message.
        Corpus c = corpus(tmp, ".entries-config.json", "{\"sources\": []}\n");
        assertEquals(List.of(), GraphRegistry.resolveBuild(c, Optional.empty()).sources());
    }
}
