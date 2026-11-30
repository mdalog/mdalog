package com.mdalog.core.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.Fixtures;
import com.mdalog.core.io.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Every sub-command and flag over the fixture envelope and two hand-built repos, with the
 * expected output of each invocation.
 */
class QueryDispatcherTest {

    static final String F = Fixtures.dir("entries-corpus").resolve("expected.json").toString();

    static QueryResult run(Path cwd, String... argv) {
        return new QueryDispatcher(QueryEnv.of(cwd, Optional.empty())).run(List.of(argv));
    }

    static QueryResult run(String... argv) {
        return run(Path.of("").toAbsolutePath(), argv);
    }

    static QueryResult ok(String... argv) {
        QueryResult r = run(argv);
        assertEquals(0, r.exitCode(), r.stderr());
        assertEquals("", r.stderr());
        return r;
    }

    // by-id

    @Test
    void byIdIsPrettyWithResolvedLinks() {
        String expected = String.join("\n",
                "{",
                "  \"id\": \"D-05\",",
                "  \"type\": \"decision\",",
                "  \"status\": \"settled\",",
                "  \"slug\": \"a-typed-edge-decision-supporting-d-03\",",
                "  \"content\": \"A typed-edge decision supporting D-03\",",
                "  \"source\": {",
                "    \"file\": \"docs/log.md\",",
                "    \"line\": 20",
                "  },",
                "  \"references\": [",
                "    \"D-03\"",
                "  ],",
                "  \"relationships\": [",
                "    {",
                "      \"type\": \"supports\",",
                "      \"target\": \"D-03\"",
                "    }",
                "  ],",
                "  \"links\": [",
                "    {",
                "      \"id\": \"D-03\",",
                "      \"type\": \"supports\",",
                "      \"slug\": \"a-table-cell-decision-referencing-p-01\",",
                "      \"source\": \"docs/log.md:10\"",
                "    }",
                "  ]",
                "}", "");
        assertEquals(expected, ok("--entries", F, "by-id", "D-05").stdout());
        assertEquals(expected, ok("--entries", F, "by-id", "D-5").stdout(), "padded");
        assertEquals(expected, ok("--entries", F, "by-id", "D-005").stdout(), "over-padded");
        assertEquals(expected, ok("by-id", "D-05", "--entries", F, "--links").stdout(), "--links is a no-op on by-id");
        assertEquals(expected, ok("by-id", "D-05", "--entries", F, "--count", "--ids", "--full").stdout(), "by-id ignores the list flags");
    }

    @Test
    void byIdNoLinksIsTheStoredShape() {
        String expected = String.join("\n",
                "{",
                "  \"id\": \"Q-01\",",
                "  \"type\": \"question\",",
                "  \"status\": \"open\",",
                "  \"slug\": \"an-open-question\",",
                "  \"content\": \"An open question\",",
                "  \"source\": {",
                "    \"file\": \"docs/log.md\",",
                "    \"line\": 15",
                "  }",
                "}", "");
        assertEquals(expected, ok("--entries", F, "--no-links", "by-id", "Q-01").stdout());
        assertEquals(expected, ok("--entries", F, "by-id", "Q-01", "--links", "--no-links").stdout(), "later flag wins");
        assertTrue(ok("--entries", F, "by-id", "Q-01", "--no-links", "--links").stdout().contains("\"links\": []"),
                "an edge-less entry gets an empty links array");
    }

    @Test
    void byIdMissAndUsage() {
        QueryResult miss = run("--entries", F, "by-id", "D-99");
        assertEquals(1, miss.exitCode());
        assertEquals("null\n", miss.stdout());
        assertEquals("", miss.stderr());
        assertEquals(1, run("--entries", F, "by-id", "D-99999999999999999999").exitCode());
        QueryResult usage = run("--entries", F, "by-id");
        assertEquals(2, usage.exitCode());
        assertEquals("{\"error\":\"by-id requires <ID>\"}\n", usage.stderr());
        assertEquals("", usage.stdout());
    }

    @Test
    void unresolvableTargetsKeepARow() {
        String out = ok("--entries", F, "by-id", "D-08").stdout();
        assertTrue(out.contains("\"id\": \"PD-D-06\",\n      \"type\": \"references\",\n      \"slug\": null,\n      \"source\": null"), out);
    }

    // list forms

    @Test
    void listFormsAreCompactSummaries() {
        String principles = "[{\"id\":\"P-01\",\"type\":\"principle\",\"status\":\"settled\",\"slug\":\"first-principle\",\"name\":\"first-principle\",\"source\":\"docs/sdlc-design.md:7\"},"
                + "{\"id\":\"P-02\",\"type\":\"principle\",\"status\":\"settled\",\"slug\":\"second-principle\",\"name\":\"second-principle\",\"source\":\"docs/sdlc-design.md:8\"}]\n";
        assertEquals(principles, ok("--entries", F, "by-type", "principle").stdout());
        assertEquals("2\n", ok("--entries", F, "by-type", "principle", "--count").stdout());
        assertEquals("[\"P-01\",\"P-02\"]\n", ok("--entries", F, "by-type", "principle", "--ids").stdout());
        assertEquals("[\"P-01\",\"P-02\"]\n", ok("--entries", F, "by-type", "principle", "--links", "--ids").stdout(), "--ids wins over --links");
        assertEquals("8\n", ok("--entries", F, "by-type", "decision", "--links", "--count").stdout());
        assertEquals("[]\n", ok("--entries", F, "by-type", "nonexistent").stdout());
        assertEquals("[\"Q-01\"]\n", ok("--entries", F, "by-status", "open", "--ids").stdout());
        assertEquals("9\n", ok("--entries", F, "by-status", "settled", "--count").stdout());
        assertEquals("[\"D-04\"]\n", ok("--entries", F, "by-status", "reversed", "--ids").stdout());
        String decisions = ok("--entries", F, "by-type", "decision").stdout();
        assertEquals(1, decisions.split("\n").length, "compact: one line");
        assertTrue(decisions.contains("{\"id\":\"D-04\",\"type\":\"decision\",\"status\":\"reversed\",\"slug\":\"another-table-cell-decision\",\"source\":\"docs/log.md:11\",\"superseded_by\":\"D-07\"}"), decisions);
        assertFalse(decisions.contains("\"content\""));
    }

    @Test
    void linksOnListForms() {
        String expected = "[{\"id\":\"P-01\",\"type\":\"principle\",\"status\":\"settled\",\"slug\":\"first-principle\",\"name\":\"first-principle\",\"source\":\"docs/sdlc-design.md:7\",\"links\":[{\"id\":\"D-01\",\"type\":\"derived-from\",\"slug\":\"the-scope-is-fictional\",\"source\":\"docs/log.md:5\"}]},"
                + "{\"id\":\"P-02\",\"type\":\"principle\",\"status\":\"settled\",\"slug\":\"second-principle\",\"name\":\"second-principle\",\"source\":\"docs/sdlc-design.md:8\",\"links\":[{\"id\":\"D-03\",\"type\":\"derived-from\",\"slug\":\"a-table-cell-decision-referencing-p-01\",\"source\":\"docs/log.md:10\"},{\"id\":\"D-04\",\"type\":\"derived-from\",\"slug\":\"another-table-cell-decision\",\"source\":\"docs/log.md:11\"}]}]\n";
        assertEquals(expected, ok("--entries", F, "by-type", "principle", "--links").stdout());
        assertFalse(ok("--entries", F, "by-type", "principle", "--links", "--no-links").stdout().contains("links"), "later flag wins");
        assertTrue(ok("--entries", F, "by-type", "principle", "--no-links", "--links").stdout().contains("links"));
        for (String[] sub : new String[][] {{"by-status", "open"}, {"referencing", "D-01"}, {"referenced-by", "D-06"}, {"relating-to", "D-03"}}) {
            assertFalse(ok("--entries", F, sub[0], sub[1]).stdout().contains("\"links\""), sub[0] + " is lean by default");
            assertTrue(ok("--entries", F, sub[0], sub[1], "--links").stdout().contains("\"links\""), "--links reaches " + sub[0]);
        }
    }

    @Test
    void fullKeepsTheStoredRow() {
        String full = ok("--entries", F, "by-type", "principle", "--full").stdout();
        assertTrue(full.startsWith("[{\"id\":\"P-01\",\"type\":\"principle\",\"status\":\"settled\",\"name\":\"first-principle\",\"slug\":\"first-principle\",\"content\":\"First principle statement, references D-01.\",\"source\":{\"file\":\"docs/sdlc-design.md\",\"line\":7},\"references\":[\"D-01\"],\"relationships\":[{\"type\":\"derived-from\",\"target\":\"D-01\"}]},"), full);
        String fullLinks = ok("--entries", F, "by-type", "principle", "--full", "--links").stdout();
        assertTrue(fullLinks.contains("\"relationships\":[{\"type\":\"derived-from\",\"target\":\"D-01\"}],\"links\":[{\"id\":\"D-01\",\"type\":\"derived-from\",\"slug\":\"the-scope-is-fictional\",\"source\":\"docs/log.md:5\"}]}"), fullLinks);
        assertEquals("2\n", ok("--entries", F, "by-type", "principle", "--full", "--count").stdout(), "--count wins over --full");
    }

    // edges

    @Test
    void referencingAndReferencedBy() {
        assertEquals("[\"D-02\",\"D-06\",\"P-01\"]\n", ok("--entries", F, "referencing", "D-1", "--ids").stdout());
        assertEquals("[]\n", ok("--entries", F, "referencing", "D-99", "--ids").stdout());
        assertEquals("[\"D-03\",\"D-04\"]\n", ok("--entries", F, "referenced-by", "P-2", "--ids").stdout());
        assertEquals("[]\n", ok("--entries", F, "referenced-by", "Q-01", "--ids").stdout());
        assertEquals("0\n", ok("--entries", F, "referenced-by", "Q-01", "--count").stdout());
        assertEquals("[]\n", ok("--entries", F, "referenced-by", "D-99", "--links").stdout());
        assertEquals("[]\n", ok("--entries", F, "referencing", "D-01\" | halt_error(\"pwned\") | \"", "--ids").stdout(), "an argument is data, never program text");
        assertEquals(2, run("--entries", F, "referencing").exitCode());
        assertEquals("{\"error\":\"referenced-by requires <ID>\"}\n", run("--entries", F, "referenced-by").stderr());
    }

    @Test
    void relationshipsIsPrettyAndEnriched() {
        String expected = String.join("\n",
                "[",
                "  {",
                "    \"type\": \"supports\",",
                "    \"target\": \"D-03\",",
                "    \"slug\": \"a-table-cell-decision-referencing-p-01\",",
                "    \"source\": \"docs/log.md:10\"",
                "  }",
                "]", "");
        assertEquals(expected, ok("--entries", F, "relationships", "D-05").stdout());
        assertEquals(expected, ok("--entries", F, "relationships", "D-05", "--links").stdout());
        assertEquals("[\n  {\n    \"type\": \"supports\",\n    \"target\": \"D-03\"\n  }\n]\n", ok("--entries", F, "--no-links", "relationships", "D-5").stdout());
        assertEquals("[\n  \"D-01\",\n  \"D-04\"\n]\n", ok("--entries", F, "relationships", "D-6", "--ids").stdout(), "jq without -c: pretty");
        assertEquals("2\n", ok("--entries", F, "relationships", "D-06", "--count").stdout());
        assertEquals("[]\n", ok("--entries", F, "relationships", "D-01").stdout(), "no typed edges");
        assertEquals("[]\n", ok("--entries", F, "relationships", "D-99").stdout(), "missing entry");
        assertEquals("0\n", ok("--entries", F, "relationships", "D-99", "--count").stdout());
        assertEquals("[]\n", ok("--entries", F, "relationships", "D-99", "--ids").stdout());
    }

    @Test
    void relatingToWithOptionalEdgeType() {
        assertEquals("[\"D-05\",\"P-02\"]\n", ok("--entries", F, "relating-to", "D-3", "--ids").stdout());
        assertEquals("[\"D-05\"]\n", ok("--entries", F, "relating-to", "D-03", "supports", "--ids").stdout());
        assertEquals("[\"P-02\"]\n", ok("--entries", F, "relating-to", "D-3", "derived-from", "--ids").stdout());
        assertEquals("[]\n", ok("--entries", F, "relating-to", "D-03", "implements", "--ids").stdout());
        assertEquals("[]\n", ok("--entries", F, "relating-to", "Q-99", "--ids").stdout());
        assertEquals("[]\n", ok("--entries", F, "relating-to", "D-03", "supports\" or true or \"", "--ids").stdout());
        assertEquals("[\"D-05\",\"P-02\"]\n", ok("--entries", F, "relating-to", "D-03", "", "--ids").stdout(), "an empty edge type is no filter");
    }

    @Test
    void idShapedNonIdArgumentsAreNotNormalised(@TempDir Path tmp) throws Exception {
        Path wide = tmp.resolve("wide.json");
        Files.writeString(wide, "{\"entries\":[{\"id\":\"D-07\",\"type\":\"decision\",\"references\":[\"D-194\"]},{\"id\":\"D-99\",\"type\":\"decision\"},"
                + "{\"id\":\"D-100\",\"type\":\"decision\",\"status\":\"open-1\"},{\"id\":\"D-194\",\"type\":\"decision\",\"relationships\":[{\"type\":\"derived-from\",\"target\":\"D-100\"},{\"type\":\"supports-1\",\"target\":\"D-99\"}]},"
                + "{\"id\":\"PD-D-06\",\"type\":\"kind-1\"}]}\n");
        String w = wide.toString();
        assertTrue(ok("--entries", w, "by-id", "D-0194").stdout().startsWith("{\n  \"id\": \"D-194\""));
        assertTrue(ok("--entries", w, "by-id", "PD-D-6").stdout().startsWith("{\n  \"id\": \"PD-D-06\""));
        assertEquals("[\"D-07\"]\n", ok("--entries", w, "referencing", "D-0194", "--ids").stdout());
        assertEquals("[\"D-194\"]\n", ok("--entries", w, "referenced-by", "D-7", "--ids").stdout());
        assertEquals("[\n  \"D-100\",\n  \"D-99\"\n]\n", ok("--entries", w, "relationships", "D-0194", "--ids").stdout());
        assertEquals("[\"D-194\"]\n", ok("--entries", w, "relating-to", "D-0100", "--ids").stdout());
        assertEquals("[\"PD-D-06\"]\n", ok("--entries", w, "by-type", "kind-1", "--ids").stdout());
        assertEquals("[\"D-100\"]\n", ok("--entries", w, "by-status", "open-1", "--ids").stdout());
        assertEquals("[\"D-194\"]\n", ok("--entries", w, "relating-to", "D-99", "supports-1", "--ids").stdout());
    }

    // content addresses

    @Test
    void contentAddressesResolveBeforeDispatch(@TempDir Path tmp) throws Exception {
        Path addr = tmp.resolve("addr.json");
        Files.writeString(addr, "{\"entries\":[{\"id\":\"D-01\",\"type\":\"decision\",\"identity\":\"entry_aaaaaaaaaaaa\",\"references\":[\"D-02\"]},"
                + "{\"id\":\"D-02\",\"type\":\"decision\",\"identity\":\"entry_bbbbbbbbbbbb\",\"relationships\":[{\"type\":\"supersedes\",\"target\":\"D-01\"}]},{\"id\":\"D-03\",\"type\":\"decision\"}]}\n");
        String a = addr.toString();
        assertEquals(ok("--entries", a, "by-id", "D-01").stdout(), ok("--entries", a, "by-id", "entry_aaaaaaaaaaaa").stdout());
        assertEquals("[\"D-01\"]\n", ok("--entries", a, "referencing", "entry_bbbbbbbbbbbb", "--ids").stdout());
        assertEquals("[\"D-02\"]\n", ok("--entries", a, "referenced-by", "entry_aaaaaaaaaaaa", "--ids").stdout());
        assertEquals("[\"D-02\"]\n", ok("--entries", a, "relating-to", "entry_aaaaaaaaaaaa", "--ids").stdout());
        assertEquals("[\n  \"D-01\"\n]\n", ok("--entries", a, "relationships", "entry_bbbbbbbbbbbb", "--ids").stdout());
        for (String bogus : List.of("entry_ffffffffffff", "entry_", "entry_aaaaaaaaaaa", "entry_aaaaaaaaaaaaa", "entry_AAAAAAAAAAAA", "entry_zzzzzzzzzzzz")) {
            QueryResult r = run("--entries", a, "by-id", bogus);
            assertEquals(1, r.exitCode(), bogus);
            assertEquals("null\n", r.stdout(), bogus);
        }
        Path dupe = tmp.resolve("dupe.json");
        Files.writeString(dupe, "{\"entries\":[{\"id\":\"D-01\",\"type\":\"decision\",\"identity\":\"entry_aaaaaaaaaaaa\"},{\"id\":\"D-02\",\"type\":\"decision\",\"identity\":\"entry_aaaaaaaaaaaa\"}]}\n");
        QueryResult r = run("--entries", dupe.toString(), "by-id", "entry_aaaaaaaaaaaa");
        assertEquals(3, r.exitCode());
        assertEquals("{\"error\":\"content-address resolves to more than one entry\",\"details\":{\"identity\":\"entry_aaaaaaaaaaaa\",\"ids\":[\"D-01\",\"D-02\"]}}\n", r.stderr());
    }

    // odd documents

    @Test
    void rowsWithoutSourceAndDuplicateIds(@TempDir Path tmp) throws Exception {
        Path odd = tmp.resolve("odd.json");
        Files.writeString(odd, "{\"entries\":[{\"id\":\"D-01\",\"type\":\"decision\",\"status\":\"settled\",\"slug\":\"no-source-row\",\"references\":[\"D-02\"]},"
                + "{\"id\":\"D-02\",\"type\":\"decision\",\"source\":{\"line\":3},\"relationships\":[{\"type\":\"supports\",\"target\":\"D-01\",\"amended_by\":\"D-03\"}]},"
                + "{\"id\":\"D-01\",\"type\":\"decision\",\"status\":\"dup\",\"n\":1.0,\"e\":1e2,\"big\":12345678901234567890}]}\n");
        String o = odd.toString();
        assertEquals("[{\"id\":\"D-01\",\"type\":\"decision\",\"status\":\"settled\",\"slug\":\"no-source-row\"},{\"id\":\"D-02\",\"type\":\"decision\",\"source\":\"null:3\"},{\"id\":\"D-01\",\"type\":\"decision\",\"status\":\"dup\"}]\n",
                ok("--entries", o, "by-type", "decision").stdout(), "a missing source stays absent; a partial one flattens with jq's null tostring");
        assertEquals("[{\"id\":\"D-01\",\"type\":\"decision\",\"status\":\"settled\",\"slug\":\"no-source-row\",\"links\":[{\"id\":\"D-02\",\"type\":\"references\",\"slug\":null,\"source\":\":3\"}]},"
                + "{\"id\":\"D-02\",\"type\":\"decision\",\"source\":\"null:3\",\"links\":[{\"id\":\"D-01\",\"type\":\"supports\",\"slug\":null,\"source\":\":null\"}]},"
                + "{\"id\":\"D-01\",\"type\":\"decision\",\"status\":\"dup\",\"links\":[]}]\n",
                ok("--entries", o, "by-type", "decision", "--links").stdout());
        String byId = ok("--entries", o, "by-id", "D-01").stdout();
        assertEquals(2, byId.split("\n\\{").length, "both rows, one pretty object each");
        assertTrue(byId.endsWith("  \"status\": \"dup\",\n  \"n\": 1.0,\n  \"e\": 1E+2,\n  \"big\": 12345678901234567890,\n  \"links\": []\n}\n"), byId);
        assertEquals("[\n  {\n    \"type\": \"supports\",\n    \"target\": \"D-01\",\n    \"amended_by\": \"D-03\",\n    \"slug\": null,\n    \"source\": \":null\"\n  }\n]\n",
                ok("--entries", o, "relationships", "D-02").stdout());
    }

    @Test
    void aDocumentWithoutEntriesIsExitFive(@TempDir Path tmp) throws Exception {
        Path nb = tmp.resolve("nb.json");
        Files.writeString(nb, "{\"clusters\":[]}\n");
        QueryResult r = run("--entries", nb.toString(), "by-id", "D-01");
        assertEquals(5, r.exitCode());
        assertEquals("jq: error (at " + nb + ":1): Cannot iterate over null (null)\n", r.stderr());
        assertEquals(5, run("--entries", nb.toString(), "by-type", "x", "--count").exitCode());
        assertEquals(5, run("--entries", nb.toString(), "by-id", "entry_aaaaaaaaaaaa").exitCode(), "the address lookup is quiet (.entries[]?), the by-id filter is not");
        Path bad = tmp.resolve("bad.json");
        Files.writeString(bad, "not json\n");
        assertEquals(5, run("--entries", bad.toString(), "by-id", "D-01").exitCode());
    }

    // flags, guards, usage

    @Test
    void flagsAreTakenFromAnyPositionAndUnknownFlagsArePositional() {
        assertEquals(1, run("--entries", F, "by-id", "--bogus", "D-1").exitCode(), "--bogus is the ID argument");
        QueryResult r = run("by-id", "D-1", "--entries");
        assertEquals(1, r.exitCode());
        assertEquals("entries: --entries requires <path>\n", r.stderr());
    }

    @Test
    void indexGuardAndUnknownCommands(@TempDir Path tmp) {
        QueryResult guard = run(tmp, "by-id", "D-01");
        assertEquals(3, guard.exitCode());
        assertEquals("{\"error\":\"entries.json not found\",\"details\":{\"path\":\"index/entries.json\"}}\n", guard.stderr());
        assertEquals("{\"error\":\"entries.json not found\",\"details\":{\"path\":\"/nonexistent\"}}\n", run("--entries", "/nonexistent", "by-id", "D-1").stderr());
        assertEquals(3, run(tmp, "bogus").exitCode(), "the guard comes before the unknown-command check");
        QueryResult unknown = run("--entries", F, "oh-no");
        assertEquals(2, unknown.exitCode());
        assertEquals("{\"error\":\"unknown sub-command\",\"details\":{\"got\":\"oh-no\"}}\n", unknown.stderr());
        assertEquals("{\"error\":\"unknown sub-command\",\"details\":{\"got\":\"-x\"}}\n", run("--entries", F, "-x").stderr());
        QueryResult dotted = run("--entries", F, "foo.bar");
        assertEquals(2, dotted.exitCode());
        assertEquals("{\"error\":\"unknown named query\",\"details\":{\"name\":\"foo.bar\",\"hint\":\"run with --list to see the catalogue\"}}\n", dotted.stderr());
    }

    @Test
    void bareInvocationIsTheCatalogueAndNeedsNoIndex(@TempDir Path tmp) {
        QueryResult r = new QueryDispatcher(QueryEnv.of(tmp, Optional.empty()), () -> List.of("entries.by-type", "clusters.list"),
                (n, p, a, b, f, reg) -> Optional.empty()).run(List.of());
        assertEquals(2, r.exitCode());
        assertEquals("", r.stdout());
        assertEquals("{\"error\":\"missing sub-command\",\"details\":{\"sub_commands\":[\"graphs\",\"by-id\",\"by-type\",\"by-status\",\"referencing\",\"referenced-by\",\"relationships\",\"relating-to\"],"
                + "\"named_queries\":[\"entries.by-type\",\"clusters.list\"],\"usage\":{\"sub_command\":\"mdalog <sub-command> [<arg> …]\","
                + "\"named_query\":\"mdalog <name> [param=value …]  (dotted name; --list prints just the catalogue)\","
                + "\"graphs\":\"mdalog graphs  — every registered lifecycle graph + its index health\","
                + "\"graph_flag\":\"--graph <id> selects that graph's index (ids come from `graphs`)\"}}}\n", r.stderr());
        assertEquals(2, run(tmp, "--entries", F).exitCode(), "flags alone are still a bare invocation");
        QueryResult list = new QueryDispatcher(QueryEnv.of(tmp, Optional.empty()), () -> List.of("entries.by-type"),
                (n, p, a, b, f, reg) -> Optional.empty()).run(List.of("--list"));
        assertEquals(0, list.exitCode());
        assertEquals("{\"queries\":[\"entries.by-type\"]}\n", list.stdout());
        assertEquals("{\"queries\":[]}\n", run(tmp, "--list").stdout());
    }

    @Test
    void namedQueryHookAnswersDottedNamesAfterTheGuard(@TempDir Path tmp) throws Exception {
        QueryDispatcher.NamedQueryHook hook = (name, params, args, entriesFile, file, registry) ->
                Optional.of(QueryResult.ok("{\"query\":\"" + name + "\",\"params\":" + params + ",\"count\":" + args.count + "}\n"));
        QueryDispatcher d = new QueryDispatcher(QueryEnv.of(tmp, Optional.empty()), List::of, hook);
        assertEquals(3, d.run(List.of("entries.by-type", "type=decision")).exitCode(), "guard first");
        QueryResult r = d.run(List.of("--entries", F, "entries.by-type", "type=decision", "--count"));
        assertEquals(0, r.exitCode());
        assertEquals("{\"query\":\"entries.by-type\",\"params\":[type=decision],\"count\":true}\n", r.stdout());
    }

    // registry: graphs, --graph, cross-graph

    static Path twoGraphRepo(Path tmp) throws Exception {
        Files.createDirectories(tmp.resolve("index"));
        Files.writeString(tmp.resolve("mdalog.config.json"), "{\n  \"version\": 1,\n  \"defaultGraph\": \"alpha\",\n  \"graphs\": {\n"
                + "    \"alpha\": { \"idPrefix\": \"\", \"types\": { \"decision\": \"D\", \"question\": \"Q\" }, \"sources\": [\"docs/alpha/log.md\"], \"shardDir\": \"docs/alpha\", \"index\": \"index/entries.json\" },\n"
                + "    \"omega\": { \"idPrefix\": \"OM-\", \"types\": { \"hypothesis\": \"H\" }, \"sources\": [\"docs/omega/log.md\"], \"shardDir\": \"docs/omega\", \"index\": \"index/entries.omega.json\" },\n"
                + "    \"research-tp\": { \"idPrefix\": \"TP-\", \"types\": { \"decision\": \"D\", \"question\": \"Q\" }, \"sources\": [], \"shardDir\": \"docs/tp\", \"index\": \"index/entries.tp.json\" }\n"
                + "  }\n}\n");
        Files.writeString(tmp.resolve("index/entries.json"), "{\n  \"generated_at\": \"2026-08-01T00:00:00Z\",\n  \"entries\": [\n"
                + "    { \"id\": \"D-01\", \"type\": \"decision\", \"status\": \"settled\", \"content\": \"alpha one\", \"source\": { \"file\": \"docs/alpha/log.md\", \"line\": 3 }, \"references\": [\"TP-D-01\"] },\n"
                + "    { \"id\": \"Q-01\", \"type\": \"question\", \"status\": \"open\", \"content\": \"alpha two\", \"source\": { \"file\": \"docs/alpha/log.md\", \"line\": 4 } }\n  ]\n}\n");
        Files.writeString(tmp.resolve("index/entries.tp.json"), "{\n  \"generated_at\": \"2026-08-02T00:00:00Z\",\n  \"graph\": \"research-tp\",\n  \"entries\": [\n"
                + "    { \"id\": \"TP-D-01\", \"type\": \"decision\", \"status\": \"settled\", \"content\": \"tp one\", \"source\": { \"file\": \"docs/tp/log.md\", \"line\": 3 }, \"references\": [\"D-01\"], \"relationships\": [{ \"type\": \"derived-from\", \"target\": \"D-01\" }], \"provenance\": \"defined\" }\n  ]\n}\n");
        return tmp;
    }

    @Test
    void graphsListsTheRegistryWithIndexHealth(@TempDir Path tmp) throws Exception {
        Path repo = twoGraphRepo(tmp);
        QueryResult r = run(repo, "graphs");
        assertEquals(0, r.exitCode(), r.stderr());
        assertEquals("{\"schema_version\":1,\"registry\":{\"source\":\"mdalog.config.json\",\"path\":\"" + repo + "/mdalog.config.json\"},\"graphs\":["
                + "{\"id\":\"alpha\",\"prefix\":\"D\",\"idPrefix\":\"\",\"types\":{\"decision\":\"D\",\"question\":\"Q\"},\"index\":\"index/entries.json\",\"shardDir\":\"docs/alpha\",\"entries\":2,\"generated_at\":\"2026-08-01T00:00:00Z\",\"index_present\":true},"
                + "{\"id\":\"omega\",\"prefix\":\"OM-H\",\"idPrefix\":\"OM-\",\"types\":{\"hypothesis\":\"H\"},\"index\":\"index/entries.omega.json\",\"shardDir\":\"docs/omega\",\"entries\":null,\"generated_at\":null,\"index_present\":false},"
                + "{\"id\":\"research-tp\",\"prefix\":\"TP-D\",\"idPrefix\":\"TP-\",\"types\":{\"decision\":\"D\",\"question\":\"Q\"},\"index\":\"index/entries.tp.json\",\"shardDir\":\"docs/tp\",\"entries\":1,\"generated_at\":\"2026-08-02T00:00:00Z\",\"index_present\":true}]}\n",
                r.stdout());
        assertEquals(r.stdout(), run(repo, "--entries", "/nonexistent", "graphs", "extra").stdout(), "graphs ignores --entries and trailing args, and needs no index");
        // A graph with a differently shaped index reports entries: null, not a wrong number.
        Files.writeString(repo.resolve("index/entries.omega.json"), "{\"generated_at\":\"2026-08-03T00:00:00Z\",\"clusters\":[]}\n");
        assertTrue(run(repo, "graphs").stdout().contains("\"index\":\"index/entries.omega.json\",\"shardDir\":\"docs/omega\",\"entries\":null,\"generated_at\":\"2026-08-03T00:00:00Z\",\"index_present\":true}"));
    }

    @Test
    void graphFlagResolvesThroughTheRegistry(@TempDir Path tmp) throws Exception {
        Path repo = twoGraphRepo(tmp);
        assertEquals("[\"Q-01\"]\n", run(repo, "--graph", "alpha", "by-type", "question", "--ids").stdout());
        assertTrue(run(repo, "--graph", "research-tp", "by-id", "TP-D-01", "--no-links").stdout().startsWith("{\n  \"id\": \"TP-D-01\""));
        QueryResult unknown = run(repo, "--graph", "nope", "by-id", "D-01");
        assertEquals(2, unknown.exitCode());
        assertEquals("{\"error\":\"unknown graph\",\"details\":{\"graph\":\"nope\",\"available\":[\"alpha\",\"omega\",\"research-tp\"],\"registry\":\"mdalog.config.json\"}}\n", unknown.stderr());
        assertEquals(2, run(repo, "--graph", "\"] | .entries", "by-id", "D-01").exitCode());
        assertEquals("{\"error\":\"unknown graph\",\"details\":{\"graph\":\"\",\"available\":[\"alpha\",\"omega\",\"research-tp\"],\"registry\":\"mdalog.config.json\"}}\n",
                run(repo, "by-id", "D-01", "--graph").stderr(), "--graph without a value");
        assertEquals(2, run(repo, "--graph", "nope").exitCode(), "--graph is resolved before the bare-invocation check");
        assertEquals(3, run(repo, "--graph", "omega", "by-id", "OM-H-01").exitCode(), "a declared but unbuilt index is the missing-index guard");
    }

    @Test
    void malformedConfigIsExitThreeNeverAFallback(@TempDir Path tmp) throws Exception {
        Files.writeString(tmp.resolve("mdalog.config.json"), "not json at all\n");
        QueryResult r = run(tmp, "graphs");
        assertEquals(3, r.exitCode());
        assertEquals("{\"error\":\"graph registry unreadable\",\"details\":{\"registry_root\":\"" + tmp + "\",\"why\":\"malformed mdalog.config.json (.graphs must be an object of graph-id -> definition)\"}}\n", r.stderr());
        assertEquals(r.stderr(), run(tmp, "--graph", "sdlc", "by-id", "D-01").stderr(), "same failure on the --graph path");
        Files.writeString(tmp.resolve("mdalog.config.json"), "{\"graphs\":[]}\n");
        assertEquals(3, run(tmp, "graphs").exitCode());
    }

    @Test
    void builtInRegistryWithoutAConfig(@TempDir Path tmp) throws Exception {
        QueryResult r = run(tmp, "graphs");
        assertEquals(0, r.exitCode());
        assertTrue(r.stdout().startsWith("{\"schema_version\":1,\"registry\":{\"source\":\"builtin\",\"path\":null},\"graphs\":[{\"id\":\"sdlc\",\"prefix\":\"D\",\"idPrefix\":\"\","), r.stdout());
        assertTrue(r.stdout().contains("{\"id\":\"pdlc\",\"prefix\":\"PD-D\",\"idPrefix\":\"PD-\""), r.stdout());
        Files.createDirectories(tmp.resolve("index"));
        Files.writeString(tmp.resolve("index/entries.json"), "{\"generated_at\":\"2026-08-03T00:00:00Z\",\"entries\":[{\"id\":\"D-01\",\"type\":\"decision\",\"status\":\"settled\",\"content\":\"client one\",\"source\":{\"file\":\"docs/log.md\",\"line\":3}}]}\n");
        assertTrue(run(tmp, "graphs").stdout().contains("\"index\":\"index/entries.json\",\"shardDir\":\"docs/log\",\"entries\":1,\"generated_at\":\"2026-08-03T00:00:00Z\",\"index_present\":true}"),
                "an index in the CURRENT repo is found under the built-in registry");
        assertEquals("[\"D-01\"]\n", run(tmp, "--graph", "sdlc", "by-type", "decision", "--ids").stdout());
    }

    @Test
    void crossGraphFallbackAndUnion(@TempDir Path tmp) throws Exception {
        Path repo = twoGraphRepo(tmp);
        QueryResult byId = run(repo, "by-id", "TP-D-01");
        assertEquals(0, byId.exitCode(), byId.stderr());
        assertTrue(byId.stdout().contains("\"provenance\": \"defined\""), byId.stdout());
        assertTrue(byId.stdout().contains("\"links\": [\n    {\n      \"id\": \"D-01\",\n      \"type\": \"derived-from\",\n      \"slug\": null,\n      \"source\": null\n    }\n  ]"),
                "links resolve against the OWNING graph's index only: " + byId.stdout());
        assertEquals(1, run(repo, "by-id", "TP-D-99").exitCode(), "unknown id in a known graph is still a clean miss");
        assertEquals(1, run(repo, "by-id", "XX-D-01").exitCode(), "no owning graph");
        assertTrue(run(repo, "by-id", "D-01").stdout().startsWith("{\n  \"id\": \"D-01\""), "the bare default is unaffected");
        assertEquals("[\n  {\n    \"type\": \"derived-from\",\n    \"target\": \"D-01\",\n    \"slug\": null,\n    \"source\": null\n  }\n]\n", run(repo, "relationships", "TP-D-1").stdout());
        assertEquals("[\"D-01\"]\n", run(repo, "referenced-by", "TP-D-01", "--ids").stdout(), "union crosses into alpha");
        assertEquals("[\"TP-D-01\"]\n", run(repo, "referencing", "D-01", "--ids").stdout());
        assertEquals("[\"TP-D-01\"]\n", run(repo, "relating-to", "D-01", "--ids").stdout());
        assertEquals("[\"TP-D-01\"]\n", run(repo, "referenced-by", "D-01", "--ids").stdout());
        assertEquals("[{\"id\":\"TP-D-01\",\"type\":\"decision\",\"status\":\"settled\",\"source\":\"docs/tp/log.md:3\"}]\n", run(repo, "referenced-by", "D-01").stdout());
        // Explicit --entries / --graph: that one file, never widened.
        QueryResult pinned = run(repo, "--entries", repo.resolve("index/entries.json").toString(), "by-id", "TP-D-01");
        assertEquals(1, pinned.exitCode());
        assertEquals("null\n", pinned.stdout());
        assertEquals("[]\n", run(repo, "--graph", "alpha", "referencing", "D-01", "--ids").stdout());
        assertEquals("[\"TP-D-01\"]\n", run(repo, "--graph", "research-tp", "relating-to", "D-01", "--ids").stdout());
    }

    @Test
    void unreadableRegistryDuringWideningIsReportedAndTheQueryProceeds(@TempDir Path tmp) throws Exception {
        Path repo = twoGraphRepo(tmp);
        Files.writeString(repo.resolve("mdalog.config.json"), "broken\n");
        IndexStore.reset();
        QueryResult r = run(repo, "referencing", "TP-D-01", "--ids");
        assertEquals(0, r.exitCode());
        assertEquals("[\"D-01\"]\n", r.stdout(), "the default index alone");
        assertTrue(r.stderr().startsWith("{\"error\":\"graph registry unreadable\""), r.stderr());
        QueryResult miss = run(repo, "by-id", "TP-D-01");
        assertEquals(1, miss.exitCode());
        assertEquals("null\n", miss.stdout());
        assertTrue(miss.stderr().startsWith("{\"error\":\"graph registry unreadable\""));
    }

    @Test
    void registryIsReadOnceAndEachIndexLoadedOncePerProcess(@TempDir Path tmp) throws Exception {
        Path repo = twoGraphRepo(tmp);
        IndexStore.reset();
        EntryGraph first = IndexStore.load(repo.resolve("index/entries.json"));
        assertTrue(first == IndexStore.load(repo.resolve("index").resolve("../index/entries.json")), "same graph object for the same file");
        Map<String, Object> tree = Json.asObject(first.document().orElseThrow(), "doc");
        assertEquals("2026-08-01T00:00:00Z", tree.get("generated_at"));
    }

    @Test
    void aRebuiltIndexIsReReadWithoutAReset(@TempDir Path tmp) throws Exception {
        Path repo = twoGraphRepo(tmp);
        Path index = repo.resolve("index/entries.json");
        assertEquals("[\"D-01\"]\n", run(repo, "by-type", "decision", "--ids").stdout());
        assertEquals("[\"D-01\"]\n", run(repo, "referencing", "TP-D-01", "--ids").stdout(), "the union of both indexes");
        EntryGraph before = IndexStore.load(index);
        // A rebuild that changes the size (a new row) is a new stat key: no reset needed, for the union either.
        Files.writeString(index, "{\"entries\":[{\"id\":\"D-01\",\"type\":\"decision\"},{\"id\":\"D-02\",\"type\":\"decision\"}]}\n");
        assertEquals("[\"D-01\",\"D-02\"]\n", run(repo, "by-type", "decision", "--ids").stdout());
        assertTrue(before != IndexStore.load(index));
        assertEquals("[]\n", run(repo, "referencing", "TP-D-01", "--ids").stdout(), "the union is keyed by the same stats");
    }

    // flag order, odd rows, the never-throws contract

    @Test
    void theLaterOfEntriesAndGraphNamesTheIndex(@TempDir Path tmp) throws Exception {
        Path repo = twoGraphRepo(tmp);
        assertEquals("[\"D-01\"]\n", run(repo, "--graph", "research-tp", "--entries", "index/entries.json", "by-type", "decision", "--ids").stdout(), "--entries came last");
        assertEquals("[\"TP-D-01\"]\n", run(repo, "--entries", "index/entries.json", "--graph", "research-tp", "by-type", "decision", "--ids").stdout(), "--graph came last");
        assertEquals("[\"D-01\"]\n", run(repo, "--graph", "research-tp", "--graph", "alpha", "by-type", "decision", "--ids").stdout(), "the last --graph");
        for (String[] argv : new String[][] {{"--graph", "nope", "--entries", "index/entries.json"}, {"--entries", "index/entries.json", "--graph", "nope"}, {"--graph", "nope", "--graph", "alpha"}}) {
            QueryResult r = run(repo, argv[0], argv[1], argv[2], argv[3], "by-type", "decision", "--ids");
            assertEquals(2, r.exitCode(), "every --graph is resolved where it is met: " + String.join(" ", argv));
            assertTrue(r.stderr().startsWith("{\"error\":\"unknown graph\",\"details\":{\"graph\":\"nope\""), r.stderr());
        }
    }

    @Test
    void aRowThatIsNotAnObjectIsJqsExitFiveNamingTheFirstFieldRead(@TempDir Path tmp) throws Exception {
        Path odd = tmp.resolve("odd.json");
        Files.writeString(odd, "{\"entries\":[\"x\",{\"id\":\"D-01\",\"type\":\"decision\",\"status\":\"settled\",\"slug\":\"s\",\"source\":{\"file\":\"a.md\",\"line\":1}}]}\n");
        String o = odd.toString();
        String at = "jq: error (at " + o + ":1): Cannot index string with string \"";
        assertEquals(at + "id\"\n", run("--entries", o, "by-id", "D-01").stderr());
        assertEquals(5, run("--entries", o, "by-id", "D-01").exitCode());
        assertEquals("", run("--entries", o, "by-id", "D-01").stdout());
        assertEquals(at + "type\"\n", run("--entries", o, "by-type", "decision").stderr());
        assertEquals(at + "type\"\n", run("--entries", o, "by-type", "decision", "--count").stderr());
        assertEquals(at + "id\"\n", run("--entries", o, "by-type", "decision", "--links").stderr(), "the dir_of prelude reads .id first");
        assertEquals(at + "type\"\n", run("--entries", o, "by-type", "decision", "--links", "--ids").stderr(), "--ids carries no links");
        assertEquals(at + "status\"\n", run("--entries", o, "by-status", "settled").stderr());
        assertEquals(at + "references\"\n", run("--entries", o, "referencing", "D-01", "--ids").stderr());
        assertEquals(at + "id\"\n", run("--entries", o, "referenced-by", "D-01").stderr());
        assertEquals(at + "id\"\n", run("--entries", o, "relationships", "D-01", "--count").stderr());
        assertEquals(at + "relationships\"\n", run("--entries", o, "relating-to", "D-01").stderr());
        assertEquals(at + "id\"\n", run("--entries", o, "relating-to", "D-01", "--links").stderr());
        assertEquals("{\"error\":\"by-id requires <ID>\"}\n", run("--entries", o, "by-id").stderr(), "usage before jq");
        Path numbers = tmp.resolve("numbers.json");
        Files.writeString(numbers, "{\"entries\":[{\"id\":\"D-01\",\"type\":\"decision\",\"identity\":\"entry_aaaaaaaaaaaa\"},7,{\"id\":\"D-02\",\"type\":\"decision\"}]}\n");
        assertEquals("jq: error (at " + numbers + ":1): Cannot index number with string \"id\"\n", run("--entries", numbers.toString(), "by-id", "entry_aaaaaaaaaaaa").stderr(),
                "the quiet address lookup resolved against the rows before the bad one, then by-id failed on it");
        Path nulls = tmp.resolve("nulls.json");
        Files.writeString(nulls, "{\"entries\":[null,{\"id\":\"D-01\",\"type\":\"decision\"}]}\n");
        assertEquals("[\"D-01\"]\n", ok("--entries", nulls.toString(), "by-type", "decision", "--ids").stdout(), "null.id is null: a null row matches nothing");
    }

    @Test
    void anythingElseThatEscapesIsAnExitFiveLineNotAStackTrace() {
        QueryDispatcher.NamedQueryHook hook = (name, params, args, entriesFile, file, registry) -> {
            throw new IllegalStateException("boom");
        };
        QueryResult r = new QueryDispatcher(QueryEnv.of(Path.of(""), Optional.empty()), List::of, hook).run(List.of("--entries", F, "entries.by-type"));
        assertEquals(5, r.exitCode());
        assertEquals("jq: error: IllegalStateException: boom\n", r.stderr());
        assertEquals("", r.stdout());
    }
}
