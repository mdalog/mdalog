package com.mdalog.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** House exit codes through the real command tree, in-process: 0 ok, 2 invocation, 3 infra. */
class BuildCommandTest {

    private static Path scope(Path tmp) throws Exception {
        Files.createDirectories(tmp.resolve("docs"));
        Files.writeString(tmp.resolve("docs/log.md"), "| D-01 | one decision | s |\n");
        return tmp;
    }

    /** The scope above with the other two declared sources present, so nothing warns. */
    private static Path completeScope(Path tmp) throws Exception {
        scope(tmp);
        Files.writeString(tmp.resolve("docs/sdlc-design.md"), "# design\n");
        Files.writeString(tmp.resolve("docs/tech-spec.md"), "# spec\n");
        return tmp;
    }

    @Test
    void noSubcommandIsAnInvocationError() {
        assertEquals(2, MdalogCli.run());
    }

    @Test
    void buildWritesTheEnvelopeAndReturnsZero(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("out/entries.json");
        assertEquals(0, MdalogCli.run("build", "--graph", "sdlc", "--scope", scope(tmp).toString(), "--out", out.toString()));
        assertTrue(Files.readString(out).contains("\"D-01\""));
        assertEquals(0, MdalogCli.run("build", "--scope", tmp.toString()), "default graph and default index path");
        assertTrue(Files.isRegularFile(tmp.resolve("index/entries.json")));
    }

    @Test
    void unknownGraphAndMissingScopeAreInvocationErrors(@TempDir Path tmp) throws Exception {
        assertEquals(2, MdalogCli.run("build", "--graph", "nope", "--scope", scope(tmp).toString(), "--out", tmp.resolve("x.json").toString()));
        assertEquals(2, MdalogCli.run("build", "--scope", tmp.resolve("does-not-exist").toString()));
        assertEquals(2, MdalogCli.run("build", "--bogus"));
    }

    /** The per-repo source list, end to end through the real command tree. */
    @Test
    void entriesConfigOverridesTheDefaultScanList(@TempDir Path tmp) throws Exception {
        Files.createDirectories(tmp.resolve("notes"));
        Files.writeString(tmp.resolve("notes/decisions.md"),
                "- D-01 — a decision in a custom-located file.\n- D-02 — another, derived from D-01.\n");
        Files.writeString(tmp.resolve(".entries-config.json"),
                "{\"schema_version\": 1, \"sources\": [\"notes/decisions.md\"]}\n");
        Path out = tmp.resolve("out.json");
        AddCommandTest.Run r = new AddCommandTest.Run("build", "--scope", tmp.toString(), "--out", out.toString());
        assertEquals(0, r.exit, r.err);
        String written = Files.readString(out);
        assertTrue(written.contains("\"notes/decisions.md\""), written);
        assertTrue(written.contains("\"D-02\""), written);
    }

    /** A declared source that is not there warns and does not abort; source_files reports only what existed. */
    @Test
    void aMissingDeclaredSourceWarnsAndKeepsGoing(@TempDir Path tmp) throws Exception {
        Files.createDirectories(tmp.resolve("docs"));
        Files.writeString(tmp.resolve("docs/log.md"), "- D-01 — present.\n");
        Files.writeString(tmp.resolve(".entries-config.json"),
                "{\"schema_version\": 1, \"sources\": [\"docs/log.md\", \"docs/never.md\"]}\n");
        Path out = tmp.resolve("out.json");
        AddCommandTest.Run r = new AddCommandTest.Run("build", "--scope", tmp.toString(), "--out", out.toString());
        assertEquals(0, r.exit, r.err);
        assertTrue(r.err.contains("docs/never.md"), r.err);
        assertTrue(Files.readString(out).contains("\"source_files\": [\n    \"docs/log.md\"\n  ]"),
                Files.readString(out));
    }

    /** Build-path error envelopes keep one shape: a code in .error, a details object beside it. */
    @Test
    void configErrorsKeepTheD34Envelope(@TempDir Path tmp) throws Exception {
        Files.writeString(tmp.resolve(".entries-config.json"), "{\"sources\": \"not-an-array\"}\n");
        AddCommandTest.Run bad = new AddCommandTest.Run("build", "--scope", tmp.toString(),
                "--out", tmp.resolve("x.json").toString());
        assertEquals(2, bad.exit);
        assertEquals("{\"error\":\"invalid .entries-config.json\",\"details\":{\"file\":\".entries-config.json\","
                + "\"reason\":\".sources must be a non-empty array of relative file paths\"}}\n", bad.err);

        Files.delete(tmp.resolve(".entries-config.json"));
        Files.writeString(tmp.resolve("mdalog.config.json"),
                "{\"defaultGraph\":\"nope\",\"graphs\":{"
                        + "\"alpha\":{\"idPrefix\":\"\",\"types\":{\"decision\":\"D\"},\"sources\":[\"a.md\"],\"shardDir\":\"d\",\"index\":\"i\"},"
                        + "\"beta\":{\"idPrefix\":\"\",\"types\":{\"decision\":\"D\"},\"sources\":[\"b.md\"],\"shardDir\":\"d\",\"index\":\"i\"}}}\n");
        AddCommandTest.Run undeclared = new AddCommandTest.Run("build", "--scope", tmp.toString(),
                "--out", tmp.resolve("x.json").toString());
        assertEquals(2, undeclared.exit);
        assertEquals("{\"error\":\"defaultGraph names a graph that is not declared\","
                + "\"details\":{\"defaultGraph\":\"nope\",\"available\":[\"alpha\",\"beta\"]}}\n", undeclared.err);
    }

    /** A clean build says nothing: no progress note on stderr, nothing on stdout. */
    @Test
    void aCleanBuildIsSilentOnStderr(@TempDir Path tmp) throws Exception {
        AddCommandTest.Run r = new AddCommandTest.Run("build", "--scope", completeScope(tmp).toString(),
                "--out", tmp.resolve("out.json").toString());
        assertEquals(0, r.exit);
        assertEquals("", r.err, "no '[mdalog build] N entries -> path' note");
        assertEquals("", r.out);
    }

    @Test
    void malformedAnnotationsIsAnInfraError(@TempDir Path tmp) throws Exception {
        Path ann = tmp.resolve("annotations.json");
        Files.writeString(ann, "not json");
        assertEquals(3, MdalogCli.run("build", "--scope", scope(tmp).toString(), "--out", tmp.resolve("entries.json").toString(),
                "--annotations", ann.toString()));
        Files.writeString(ann, "{\"annotations\":[{\"tag\":\"decision\",\"entry_id\":\"D-999\",\"path\":\"x\",\"line\":1}]}");
        assertEquals(3, MdalogCli.run("build", "--scope", tmp.toString(), "--out", tmp.resolve("entries.json").toString(),
                "--annotations", ann.toString()), "stale annotation");
    }
}
