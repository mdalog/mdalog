package com.mdalog.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code mdalog alias-register} through the real command tree: the read verbs.
 *
 * <p>The fixture registry has two graphs whose shardDirs share a parent, so
 * {@code dirname(shardDir)} is not unique between them and the register has to be keyed by graph id.
 */
class AliasRegisterCommandTest {

    private static final String CONFIG = """
            {
              "version": 1,
              "defaultGraph": "tgraph",
              "graphs": {
                "tgraph": {"idPrefix": "", "types": {"decision": "D", "finding": "F", "question": "Q"},
                           "sources": [], "shardDir": "docs/log", "index": "index/entries.json"},
                "tclusters": {"idPrefix": "TC-", "types": {"cluster": "CL"},
                              "sources": [], "shardDir": "docs/clusters", "index": "index/clusters.json"}
              }
            }
            """;

    /** A scratch world: the fixture registry plus an empty identity dir. */
    private static Path world(Path tmp) throws Exception {
        Files.createDirectories(tmp.resolve("ident"));
        Files.writeString(tmp.resolve("mdalog.config.json"), CONFIG);
        return tmp;
    }

    private static void identity(Path world, String workflow, String hash, String id, String type) throws Exception {
        String line = "{\"hash\":\"" + hash + "\",\"id\":\"" + id + "\",\"workflow_id\":\"" + workflow + "\",\"seq\":1"
                + (type == null ? "" : ",\"type\":\"" + type + "\"") + "}\n";
        Path file = world.resolve("ident/" + workflow + ".jsonl");
        Files.writeString(file, Files.exists(file) ? Files.readString(file) + line : line);
    }

    private static void register(Path world, String... lines) throws Exception {
        Files.writeString(world.resolve("reg.jsonl"), String.join("\n", lines) + "\n");
    }

    private static AddCommandTest.Run run(Path world, String... argv) {
        List<String> full = new java.util.ArrayList<>(List.of("alias-register"));
        full.addAll(List.of(argv));
        full.addAll(List.of("--config", world.resolve("mdalog.config.json").toString(),
                "--identity-dir", world.resolve("ident").toString(),
                "--register", world.resolve("reg.jsonl").toString()));
        return new AddCommandTest.Run(full.toArray(new String[0]));
    }

    @Test
    void checkPassesOnAConsistentRegisterAndCountsWhatItSaw(@TempDir Path tmp) throws Exception {
        Path world = world(tmp);
        identity(world, "wf-a", "entry_000000000001", "D-10", null);
        register(world, "{\"identity\":\"entry_000000000001\",\"alias\":\"D-10\",\"type\":\"decision\",\"source\":\"mirrored\"}");
        AddCommandTest.Run r = run(world, "check");
        assertEquals(0, r.exit, r.err);
        assertEquals("{\"schema_version\":1,\"ok\":true,\"graph\":\"tgraph\",\"register\":\""
                + world.resolve("reg.jsonl") + "\",\"aliases\":1,\"identities_seen\":1,\"problems\":[]}\n", r.out);
    }

    @Test
    void checkIsPrSafeAndOnlyCountsUnassignedIdentitiesWhenAsked(@TempDir Path tmp) throws Exception {
        Path world = world(tmp);
        identity(world, "wf-a", "entry_000000000001", "D-10", null);
        identity(world, "wf-b", "entry_000000000002", "D-11", null);
        register(world, "{\"identity\":\"entry_000000000001\",\"alias\":\"D-10\",\"type\":\"decision\",\"source\":\"mirrored\"}");
        // On every entry PR the author commits the sidecar and CI adds the register row after merge,
        // so demanding coverage here would red each one.
        AddCommandTest.Run plain = run(world, "check");
        assertEquals(0, plain.exit, plain.err);
        assertFalse(plain.out.contains("unassigned"), plain.out);
        AddCommandTest.Run coverage = run(world, "check", "--coverage");
        assertEquals(0, coverage.exit, coverage.err);
        assertTrue(coverage.out.contains("\"unassigned\":[{\"identity\":\"entry_000000000002\",\"id\":\"D-11\"}],"
                + "\"unassigned_count\":1}"), coverage.out);
    }

    @Test
    void checkReportsEveryWayARegisterCanBeWrong(@TempDir Path tmp) throws Exception {
        Path world = world(tmp);
        identity(world, "wf-a", "entry_0000000000aa", "D-10", null);
        register(world,
                // one alias, two identities: the guard, restated as an invariant of the file
                "{\"identity\":\"entry_0000000000aa\",\"alias\":\"D-500\",\"type\":\"decision\",\"source\":\"mirrored\"}",
                "{\"identity\":\"entry_0000000000bb\",\"alias\":\"D-500\",\"type\":\"decision\",\"source\":\"assigned\"}",
                // an identity that is not a content-address, and a record missing two fields
                "{\"identity\":\"D-500\",\"alias\":\"D-501\",\"type\":\"decision\",\"source\":\"mirrored\"}",
                "{\"identity\":\"entry_0000000000cc\",\"alias\":\"D-502\"}");
        AddCommandTest.Run r = run(world, "check");
        assertEquals(1, r.exit, r.out);
        assertTrue(r.out.contains("\"ok\":false"), r.out);
        List<String> kinds = List.of("malformed_record", "malformed_identity", "alias_claimed_twice",
                "alias_does_not_mirror_sidecar", "identity_not_in_sidecars");
        for (String kind : kinds) {
            assertTrue(r.out.contains("\"kind\":\"" + kind + "\""), kind + " missing from " + r.out);
        }
        // The mirror invariant names the id the sidecar actually recorded, not the one claimed.
        assertTrue(r.out.contains("\"kind\":\"alias_does_not_mirror_sidecar\",\"identity\":\"entry_0000000000aa\","
                + "\"alias\":\"D-500\",\"sidecar_id\":\"D-10\""), r.out);
        // The problems come out in a fixed order: malformed_record first, corroboration last.
        assertTrue(r.out.indexOf("malformed_record") < r.out.indexOf("malformed_identity"), r.out);
        assertTrue(r.out.indexOf("alias_claimed_twice") < r.out.indexOf("alias_does_not_mirror_sidecar"), r.out);
    }

    @Test
    void oneIdentityWithTwoAliasesIsAlsoAProblem(@TempDir Path tmp) throws Exception {
        Path world = world(tmp);
        register(world,
                "{\"identity\":\"entry_0000000000aa\",\"alias\":\"D-500\",\"type\":\"decision\",\"source\":\"mirrored\"}",
                "{\"identity\":\"entry_0000000000aa\",\"alias\":\"D-501\",\"type\":\"decision\",\"source\":\"mirrored\"}");
        AddCommandTest.Run r = run(world, "check");
        assertEquals(1, r.exit);
        assertTrue(r.out.contains("\"kind\":\"identity_assigned_twice\",\"identity\":\"entry_0000000000aa\","
                + "\"aliases\":[\"D-500\",\"D-501\"]"), r.out);
    }

    @Test
    void anIdentityOfAnotherGraphSharingTheSidecarDirIsNotThisGraphs(@TempDir Path tmp) throws Exception {
        Path world = world(tmp);
        identity(world, "wf-a", "entry_000000000001", "D-10", null);
        identity(world, "wf-a", "entry_000000000009", "TC-CL-01", null);
        register(world, "{\"identity\":\"entry_000000000001\",\"alias\":\"D-10\",\"type\":\"decision\",\"source\":\"mirrored\"}");
        // tgraph (docs/log) and tclusters (docs/clusters) derive the same identity dir, as pdlc and
        // pdlc-clusters do: the id shape is what tells the two apart.
        assertTrue(run(world, "check").out.contains("\"identities_seen\":1"), "tgraph sees only its own");
        assertTrue(run(world, "check", "--graph", "tclusters").out.contains("\"identities_seen\":1"), "and so does tclusters");
    }

    @Test
    void resolveAnswersBothWaysAndReportsAMissRatherThanAnEmptyString(@TempDir Path tmp) throws Exception {
        Path world = world(tmp);
        register(world, "{\"identity\":\"entry_000000000001\",\"alias\":\"D-10\",\"type\":\"decision\",\"source\":\"mirrored\"}");
        assertEquals("D-10\n", run(world, "resolve", "entry_000000000001").out);
        assertEquals("entry_000000000001\n", run(world, "resolve", "D-10").out);
        AddCommandTest.Run miss = run(world, "resolve", "D-999");
        assertEquals(1, miss.exit);
        assertEquals("{\"error\":\"not in the alias register\",\"details\":{\"query\":\"D-999\",\"graph\":\"tgraph\"}}\n", miss.err);
        AddCommandTest.Run bare = run(world, "resolve");
        assertEquals(2, bare.exit);
        assertEquals("{\"error\":\"resolve needs an entry_<hash> or an alias\"}\n", bare.err);
    }

    @Test
    void everyRegisteredGraphGetsItsOwnRegisterPath(@TempDir Path tmp) throws Exception {
        Path world = world(tmp);
        AddCommandTest.Run paths = new AddCommandTest.Run("alias-register", "paths",
                "--config", world.resolve("mdalog.config.json").toString());
        assertEquals(0, paths.exit, paths.err);
        // Repo-root-relative, so a CI guard can compare them against `git diff --name-only` without
        // normalising, and two graphs under one parent directory still get two files.
        assertEquals("docs/entry-aliases-tclusters.jsonl\ndocs/entry-aliases-tgraph.jsonl\n", paths.out);
        AddCommandTest.Run path = new AddCommandTest.Run("alias-register", "path",
                "--config", world.resolve("mdalog.config.json").toString());
        assertEquals(world.resolve("docs/entry-aliases-tgraph.jsonl") + "\n", path.out);
    }

    @Test
    void checkAllRanksTheExitCodesSoACleanGraphCannotMaskABrokenOne(@TempDir Path tmp) throws Exception {
        Path world = world(tmp);
        Files.createDirectories(world.resolve("docs"));
        // The broken register belongs to the graph iterated first (ids come out sorted, so tclusters
        // precedes tgraph); a last-wins exit code would return tgraph's clean 0.
        Files.writeString(world.resolve("docs/entry-aliases-tclusters.jsonl"),
                "{\"identity\":\"entry_0000000000aa\",\"alias\":\"TC-CL-01\",\"type\":\"cluster\",\"source\":\"mirrored\"}\n"
                        + "{\"identity\":\"entry_0000000000bb\",\"alias\":\"TC-CL-01\",\"type\":\"cluster\",\"source\":\"mirrored\"}\n");
        AddCommandTest.Run r = new AddCommandTest.Run("alias-register", "check", "--all",
                "--config", world.resolve("mdalog.config.json").toString(),
                "--identity-dir", world.resolve("ident").toString());
        assertEquals(1, r.exit, r.out);
        assertEquals(2, r.out.lines().count(), "one envelope per graph: " + r.out);
        assertTrue(r.out.lines().toList().get(0).contains("\"graph\":\"tclusters\",\"register\":\""), r.out);
    }

    @Test
    void invocationErrorsAreExitTwoAndAssignSaysWhoOwnsIt(@TempDir Path tmp) throws Exception {
        Path world = world(tmp);
        AddCommandTest.Run unknownGraph = run(world, "check", "--graph", "nosuch");
        assertEquals(2, unknownGraph.exit);
        assertEquals("{\"error\":\"unknown graph\",\"details\":{\"graph\":\"nosuch\"}}\n", unknownGraph.err);

        // --register names one file, so pairing it with --all would merge two id namespaces.
        AddCommandTest.Run both = new AddCommandTest.Run("alias-register", "check", "--all",
                "--register", world.resolve("reg.jsonl").toString(),
                "--config", world.resolve("mdalog.config.json").toString());
        assertEquals(2, both.exit);
        assertEquals("{\"error\":\"--all and --register are mutually exclusive "
                + "(one file cannot hold every graph)\"}\n", both.err);

        AddCommandTest.Run missingConfig = new AddCommandTest.Run("alias-register", "check", "--config", "/nope/config.json");
        assertEquals(3, missingConfig.exit);
        assertEquals("{\"error\":\"config not readable\",\"details\":{\"path\":\"/nope/config.json\"}}\n", missingConfig.err);

        AddCommandTest.Run bogus = run(world, "bogus");
        assertEquals(2, bogus.exit);
        assertEquals("{\"error\":\"unknown command 'bogus'\"}\n", bogus.err);

        // Assignment is CI's: the command reads the register and never writes it, and says so instead
        // of answering `unknown command`.
        AddCommandTest.Run assign = run(world, "assign");
        assertEquals(2, assign.exit);
        assertTrue(assign.err.contains("assign is CI's"), assign.err);
        assertFalse(Files.exists(world.resolve("reg.jsonl")), "and it wrote nothing");
    }
}
