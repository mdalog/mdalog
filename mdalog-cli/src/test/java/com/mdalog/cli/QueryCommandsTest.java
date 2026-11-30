package com.mdalog.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.query.QueryEnv;
import com.mdalog.core.query.QueryResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The query sub-commands through the real {@code mdalog} tree: {@code mdalog by-id D-05 --entries F} is
 * the argv, flags may precede the sub-command, the bare and unknown invocations answer with
 * the dispatcher's envelopes, and {@code build} / {@code add} keep picocli's own error handling.
 */
class QueryCommandsTest {

    static final String F = Path.of(System.getProperty("entries.fixtures", "../mdalog/src/test/resources/fixtures"))
            .resolve("entries-corpus/expected.json").toAbsolutePath().normalize().toString();

    private Supplier<QueryEnv> savedEnv;
    private Supplier<List<String>> savedCatalogue;

    @BeforeEach
    void save() {
        savedEnv = QueryCommands.env;
        savedCatalogue = QueryCommands.namedQueryCatalogue;
    }

    @AfterEach
    void restore() {
        QueryCommands.env = savedEnv;
        QueryCommands.namedQueryCatalogue = savedCatalogue;
    }

    @Test
    void subCommandsRunThroughTheTree() {
        AddCommandTest.Run r = new AddCommandTest.Run("by-id", "D-5", "--entries", F, "--no-links");
        assertEquals(0, r.exit, r.err);
        assertTrue(r.out.startsWith("{\n  \"id\": \"D-05\",\n  \"type\": \"decision\","), r.out);
        assertEquals("", r.err);
        assertEquals("[\"P-01\",\"P-02\"]\n", new AddCommandTest.Run("by-type", "principle", "--entries", F, "--ids").out);
        assertEquals("[\"Q-01\"]\n", new AddCommandTest.Run("by-status", "open", "--ids", "--entries", F).out);
        assertEquals("[\"D-02\",\"D-06\",\"P-01\"]\n", new AddCommandTest.Run("referencing", "D-01", "--entries", F, "--ids").out);
        assertEquals("[\"D-03\",\"D-04\"]\n", new AddCommandTest.Run("referenced-by", "P-02", "--entries", F, "--ids").out);
        assertEquals("2\n", new AddCommandTest.Run("relationships", "D-06", "--entries", F, "--count").out);
        assertEquals("[\"D-05\"]\n", new AddCommandTest.Run("relating-to", "D-03", "supports", "--entries", F, "--ids").out);
        assertEquals(1, new AddCommandTest.Run("by-id", "D-99", "--entries", F).exit);
        AddCommandTest.Run usage = new AddCommandTest.Run("by-id", "--entries", F);
        assertEquals(2, usage.exit);
        assertEquals("{\"error\":\"by-id requires <ID>\"}\n", usage.err);
    }

    @Test
    void flagsBeforeTheSubCommandReachTheDispatcher() {
        AddCommandTest.Run r = new AddCommandTest.Run("--entries", F, "--no-links", "by-id", "Q-01");
        assertEquals(0, r.exit, r.err);
        assertTrue(r.out.startsWith("{\n  \"id\": \"Q-01\""), r.out);
        assertEquals("", r.err, "no picocli complaint about --entries");
        assertEquals("[\"P-01\",\"P-02\"]\n", new AddCommandTest.Run("--entries", F, "by-type", "principle", "--ids").out);
        assertEquals("8\n", new AddCommandTest.Run("--count", "--entries", F, "by-type", "decision").out);
    }

    @Test
    void bareAndUnknownInvocationsAnswerWithErrorEnvelopes(@TempDir Path tmp) {
        QueryCommands.env = () -> QueryEnv.of(tmp, Optional.empty());
        QueryCommands.namedQueryCatalogue = () -> List.of("entries.open-questions");
        AddCommandTest.Run bare = new AddCommandTest.Run();
        assertEquals(2, bare.exit);
        assertTrue(bare.err.startsWith("{\"error\":\"missing sub-command\",\"details\":{\"sub_commands\":[\"graphs\",\"by-id\",\"by-type\",\"by-status\",\"referencing\",\"referenced-by\",\"relationships\",\"relating-to\"],\"named_queries\":[\"entries.open-questions\"],"), bare.err);
        assertEquals("", bare.out);
        assertEquals("{\"queries\":[\"entries.open-questions\"]}\n", new AddCommandTest.Run("--list").out);
        AddCommandTest.Run unknown = new AddCommandTest.Run("bogus", "--entries", F);
        assertEquals(2, unknown.exit);
        assertEquals("{\"error\":\"unknown sub-command\",\"details\":{\"got\":\"bogus\"}}\n", unknown.err);
        AddCommandTest.Run dotted = new AddCommandTest.Run("--entries", F, "foo.bar");
        assertEquals(2, dotted.exit);
        assertEquals("{\"error\":\"unknown named query\",\"details\":{\"name\":\"foo.bar\",\"hint\":\"run with --list to see the catalogue\"}}\n", dotted.err);
        AddCommandTest.Run guard = new AddCommandTest.Run("bogus");
        assertEquals(3, guard.exit, "the index guard comes first");
        assertEquals("{\"error\":\"entries.json not found\",\"details\":{\"path\":\"index/entries.json\"}}\n", guard.err);
        AddCommandTest.Run dash = new AddCommandTest.Run("-x", "--entries", F);
        assertEquals(2, dash.exit);
        assertEquals("{\"error\":\"unknown sub-command\",\"details\":{\"got\":\"-x\"}}\n", dash.err);
    }

    @Test
    void graphsReadsTheRegistryOfTheEnvironment(@TempDir Path tmp) throws Exception {
        Files.writeString(tmp.resolve("mdalog.config.json"), "{\"graphs\":{\"zeta\":{\"idPrefix\":\"ZT-\",\"types\":{\"decision\":\"D\"},\"sources\":[],\"shardDir\":\"docs/zeta\",\"index\":\"index/entries.zeta.json\"}}}\n");
        QueryCommands.env = () -> QueryEnv.of(tmp, Optional.of(tmp.toString()));
        AddCommandTest.Run r = new AddCommandTest.Run("graphs");
        assertEquals(0, r.exit, r.err);
        assertEquals("{\"schema_version\":1,\"registry\":{\"source\":\"mdalog.config.json\",\"path\":\"" + tmp + "/mdalog.config.json\"},\"graphs\":[{\"id\":\"zeta\",\"prefix\":\"ZT-D\",\"idPrefix\":\"ZT-\",\"types\":{\"decision\":\"D\"},\"index\":\"index/entries.zeta.json\",\"shardDir\":\"docs/zeta\",\"entries\":null,\"generated_at\":null,\"index_present\":false}]}\n", r.out);
        AddCommandTest.Run unknown = new AddCommandTest.Run("--graph", "nope", "by-id", "D-01");
        assertEquals(2, unknown.exit);
        assertEquals("{\"error\":\"unknown graph\",\"details\":{\"graph\":\"nope\",\"available\":[\"zeta\"],\"registry\":\"mdalog.config.json\"}}\n", unknown.err);
    }

    @Test
    void namedQueryHookIsReachableForDottedNames() {
        var saved = QueryCommands.namedQueryHook;
        try {
            QueryCommands.namedQueryHook = (name, params, args, entriesFile, file, registry) -> Optional.of(QueryResult.ok("{\"query\":\"" + name + "\"}\n"));
            AddCommandTest.Run r = new AddCommandTest.Run("--entries", F, "entries.by-type", "type=decision");
            assertEquals(0, r.exit, r.err);
            assertEquals("{\"query\":\"entries.by-type\"}\n", r.out);
        } finally {
            QueryCommands.namedQueryHook = saved;
        }
    }

    @Test
    void buildAndAddKeepPicocliErrorHandling() {
        AddCommandTest.Run r = new AddCommandTest.Run("build", "--bogus");
        assertEquals(2, r.exit);
        assertTrue(r.err.contains("Unknown option: '--bogus'"), r.err);
        assertEquals(0, new AddCommandTest.Run("--version").exit);
    }

    @Test
    void stdoutIsUtf8Bytes(@TempDir Path tmp) throws Exception {
        Path f = tmp.resolve("u.json");
        Files.writeString(f, "{\"entries\":[{\"id\":\"D-01\",\"type\":\"decision\",\"slug\":\"caf\u00e9 \u2014 \u007f\"}]}\n");
        assertEquals("[{\"id\":\"D-01\",\"type\":\"decision\",\"slug\":\"caf\u00e9 \u2014 \\u007f\"}]\n",
                new AddCommandTest.Run("by-type", "decision", "--entries", f.toString()).out);
    }
}
