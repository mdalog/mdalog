package com.mdalog.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.io.GitFacade;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code mdalog add} through the real command tree: exit codes, the stdout line, the files, and a build afterwards. */
class AddCommandTest {

    static final String WF = "cli-test-ABCDEF";

    /** The fixture corpus as the scope (no git checkout: the mutex falls back to docs/). */
    private static Path scope(Path tmp) throws Exception {
        Path src = Path.of(System.getProperty("entries.fixtures", "../mdalog/src/test/resources/fixtures")).resolve("entries-corpus").toAbsolutePath().normalize();
        Files.createDirectories(tmp.resolve("docs"));
        for (String f : List.of("log.md", "sdlc-design.md", "tech-spec.md")) {
            Files.copy(src.resolve("docs").resolve(f), tmp.resolve("docs").resolve(f));
        }
        return tmp;
    }

    /** Runs the tree with stdout and stderr captured. */
    static final class Run {
        final int exit;
        final String out;
        final String err;

        Run(String... args) {
            PrintStream o = System.out;
            PrintStream e = System.err;
            ByteArrayOutputStream ob = new ByteArrayOutputStream();
            ByteArrayOutputStream eb = new ByteArrayOutputStream();
            try {
                System.setOut(new PrintStream(ob, true, StandardCharsets.UTF_8));
                System.setErr(new PrintStream(eb, true, StandardCharsets.UTF_8));
                exit = MdalogCli.run(args);
            } finally {
                System.setOut(o);
                System.setErr(e);
            }
            out = ob.toString(StandardCharsets.UTF_8);
            err = eb.toString(StandardCharsets.UTF_8);
        }

        /** A run that happened elsewhere (the {@code MDALOG_BIN} binary, see {@link CliHarness#entries}). */
        Run(int exit, String out, String err) {
            this.exit = exit;
            this.out = out;
            this.err = err;
        }
    }

    @Test
    void addWritesShardSidecarAndJournalAndBuildReadsTheEntryBack(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        Run r = new Run("add", "--type", "decision", "--content", "A decision on the CLI path, citing D-01", "--section", "§9",
                "--relationships", "references:D-01,supports:D-03", "--workflow-id", WF, "--scope", scope.toString());
        assertEquals(0, r.exit, r.err);
        assertTrue(r.out.matches("\\{\"id\":\"(entry_[0-9a-f]{12})\",\"intent_id\":\"[0-9A-HJKMNP-TV-Z]{26}\",\"status\":\"committed\",\"identity\":\"\\1\"\\}\n"), r.out);
        assertEquals("", r.err, "a typed edge: no warning");
        String id = r.out.substring(7, 25);

        String shard = Files.readString(scope.resolve("docs/log/" + WF + ".md"));
        assertTrue(shard.startsWith("# Workflow " + WF + " — entry log\n"), shard);
        assertTrue(shard.endsWith("| " + id + " | A decision on the CLI path, citing D-01 | §9 | @references(D-01) @supports(D-03) |\n"), shard);
        assertEquals("{\"hash\":\"" + id + "\",\"id\":\"\",\"workflow_id\":\"" + WF + "\",\"seq\":1,\"type\":\"decision\"}\n",
                Files.readString(scope.resolve("docs/entry-identity/" + WF + ".jsonl")));
        List<String> events = Files.readAllLines(scope.resolve(".workflow/" + WF + "/workflow-events.jsonl"));
        assertEquals(2, events.size());
        assertTrue(events.get(0).contains("\"type\":\"workflow.started\",\"schema_version\":1,\"caused_by\":null"));
        assertTrue(events.get(1).contains("\"type\":\"decision.recorded\",\"schema_version\":1,\"caused_by\":\"" + events.get(0).substring(7, 33) + "\",\"entry_ref\":\"" + id + "\""));
        assertTrue(Files.isRegularFile(scope.resolve(".workflow/" + WF + "/last_ulid.txt")));
        assertTrue(Files.isDirectory(scope.resolve(".workflow/" + WF + "/intents")));
        assertEquals(0, Files.list(scope.resolve(".workflow/" + WF + "/intents")).count(), "intent consumed");
        assertFalse(Files.exists(scope.resolve("docs/.entry-assign.lock")), "mutex released");

        // The second entry warns and chains; then a build sees both with the sidecar's type.
        Run second = new Run("add", "--type", "question", "--content", "Open?", "--workflow-id", WF, "--scope", scope.toString());
        assertEquals(0, second.exit, second.err);
        assertTrue(second.err.startsWith("mdalog add: entry_") && second.err.contains("no typed edge and no --standalone marker"), second.err);
        Run build = new Run("build", "--scope", scope.toString(), "--out", tmp.resolve("out/entries.json").toString());
        assertEquals(0, build.exit, build.err);
        String env = Files.readString(tmp.resolve("out/entries.json"));
        assertTrue(env.contains("\"id\": \"" + id + "\""), env);
        assertTrue(env.contains("\"total\": 14"), env);
        assertTrue(env.contains("\"source_files\": [\n    \"docs/sdlc-design.md\",\n    \"docs/tech-spec.md\",\n    \"docs/log.md\",\n    \"docs/log/" + WF + ".md\"\n  ]"), env);
    }

    @Test
    void invocationErrorsAreExitTwo(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        Run r = new Run("add", "--content", "x", "--workflow-id", WF, "--scope", scope.toString());
        assertEquals(2, r.exit);
        assertEquals("{\"error\":\"--type required\"}\n", r.err);
        r = new Run("add", "--type", "decision", "--content", "x", "--workflow-id", "nope", "--scope", scope.toString());
        assertEquals(2, r.exit);
        assertEquals("{\"error\":\"invalid workflow_id (expected compound <slug>-<6-char-ULID-suffix>)\",\"details\":{\"got\":\"nope\"}}\n", r.err);
        r = new Run("add", "--type", "decision", "--content", "x", "--workflow-id", WF, "--supersede", "D-04", "--justification", "j", "--scope", scope.toString());
        assertEquals(2, r.exit);
        assertEquals("{\"error\":\"double-supersede: target already superseded\",\"details\":{\"target\":\"D-04\"}}\n", r.err);
        assertEquals(2, new Run("add", "--type", "decision", "--content", "x", "--workflow-id", WF, "--graph", "nope", "--scope", scope.toString()).exit);
        assertEquals(2, new Run("add", "--bogus").exit);
        assertEquals(2, new Run("add", "--type", "decision", "--content", "x", "--workflow-id", WF, "--scope", tmp.resolve("missing").toString()).exit);
        assertFalse(Files.exists(scope.resolve(".workflow")), "nothing journaled on a refused invocation");
    }

    /** pdlc is a built-in graph, so {@code add} mints {@code PD-D-01} into docs/product/log with no config; the mark lands under docs/. */
    @Test
    void pdlcIsBuiltInWithoutAConfigAndMintsUnderDocs(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        Run r = new Run("add", "--type", "decision", "--content", "a product decision", "--workflow-id", WF, "--graph", "pdlc",
                "--standalone", "--scope", scope.toString());
        assertEquals(0, r.exit, r.err);
        assertTrue(r.out.startsWith("{\"id\":\"PD-D-01\","), r.out);
        assertTrue(Files.readString(scope.resolve("docs/product/log/" + WF + ".md")).endsWith("| PD-D-01 | a product decision | — |\n"));
        assertEquals("1\n", Files.readString(scope.resolve("docs/hwm/PD_D")), "COORD_DIR=$DOCS_DIR outside a checkout: lock and HWM together");
        assertEquals("{\"error\":\"invalid --graph or --type (or invalid mdalog.config.json)\",\"details\":{\"graph\":\"pdlc\",\"type\":\"thesis\"}}\n",
                new Run("add", "--type", "thesis", "--content", "x", "--workflow-id", WF, "--graph", "pdlc", "--scope", scope.toString()).err,
                "pdlc resolves through graph-cli even without a config, so its rejection is graph-cli's");
    }

    /**
     * A numbered graph on a shallow clone refuses right after the flag checks (before the type
     * resolves, the shard header is seeded or the mutex is taken) with the envelope verbatim; an
     * address-keyed graph only warns.
     */
    @Test
    void numberedGraphOnAShallowCloneRefusesBeforeSeedingTheShard(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        List<String> gitCalls = new ArrayList<>();
        var previous = AddCommand.gitFactory;
        AddCommand.gitFactory = root -> new GitFacade(root) {
            @Override
            protected Optional<String> run(String... args) {
                gitCalls.add(String.join(" ", args));
                return String.join(" ", args).equals("rev-parse --is-shallow-repository") ? Optional.of("true\n") : Optional.empty();
            }
        };
        try {
            Run r = new Run("add", "--type", "decision", "--content", "x", "--workflow-id", WF, "--graph", "pdlc", "--scope", scope.toString());
            assertEquals(3, r.exit, r.err);
            assertEquals("{\"error\":\"refusing to mint from a shallow clone\",\"details\":{\"why\":\"the local shard scan cannot see "
                    + "origin/main, so both the next free ID and whether this decision already exists are unknowable\","
                    + "\"fix\":\"git fetch --unshallow\",\"override\":\"MDALOG_ALLOW_STALE=1\"}}\n", r.err);
            assertEquals("", r.out);
            assertFalse(Files.exists(scope.resolve("docs/product")), "refused before the shard header was seeded");
            assertFalse(Files.exists(scope.resolve("docs/.entry-assign.lock")), "and before the mutex");
            assertFalse(Files.exists(scope.resolve(".workflow")));
            assertTrue(gitCalls.stream().noneMatch(c -> c.startsWith("grep ")), "no floor scan either: " + gitCalls);

            // Flag-shape errors still come first; type errors come after.
            Run flags = new Run("add", "--type", "decision", "--content", "x", "--workflow-id", WF, "--graph", "pdlc",
                    "--supersede", "PD-D-01", "--scope", scope.toString());
            assertEquals(2, flags.exit);
            assertEquals("{\"error\":\"--justification required when --supersede is set\"}\n", flags.err);
            Run type = new Run("add", "--type", "thesis", "--content", "x", "--workflow-id", WF, "--graph", "pdlc", "--scope", scope.toString());
            assertEquals(3, type.exit, "the shallow refusal precedes type resolution");

            // An address-keyed graph warns and emits.
            Run sdlc = new Run("add", "--type", "decision", "--content", "x", "--workflow-id", WF, "--standalone", "--scope", scope.toString());
            assertEquals(0, sdlc.exit, sdlc.err);
            assertTrue(sdlc.err.startsWith("mdalog add: emitting from a SHALLOW clone. The id is a content-address and is unaffected"), sdlc.err);
        } finally {
            AddCommand.gitFactory = previous;
        }
    }

    @Test
    void nativeFlagWritesTheJsonlBesideTheShard(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        Run r = new Run("add", "--type", "finding", "--content", "native | record", "--workflow-id", WF, "--standalone", "--native", "--scope", scope.toString());
        assertEquals(0, r.exit, r.err);
        String id = r.out.substring(7, 25);
        assertEquals("{\"id\":\"" + id + "\",\"type\":\"finding\",\"status\":\"settled\",\"content\":\"native | record\",\"section\":\"—\",\"edges\":[]}\n",
                Files.readString(scope.resolve("docs/log/" + WF + ".jsonl")));
        assertTrue(Files.readString(scope.resolve("docs/log/" + WF + ".md")).endsWith("| " + id + " | native \\| record | — |\n"));
        Run build = new Run("build", "--scope", scope.toString(), "--out", tmp.resolve("out/entries.json").toString());
        assertEquals(0, build.exit, build.err);
        assertTrue(Files.readString(tmp.resolve("out/entries.json")).contains("\"content\": \"native | record\""), "the frozen reader reads the rendered row, in jq's bytes");
    }
}
