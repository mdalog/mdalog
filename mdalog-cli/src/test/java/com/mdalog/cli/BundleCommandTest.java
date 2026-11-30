package com.mdalog.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code mdalog bundle} through the real command tree: its envelope, its exit
 * codes, the rows it writes under one mutex hold, and the rollback that leaves nothing behind.
 */
class BundleCommandTest {

    static final String WF = "cli-bundle-ABCDEF";
    static final Pattern ID = Pattern.compile("\"id\":\"(entry_[0-9a-f]{12})\"");

    /** The fixture corpus as the scope (no git checkout: the mutex falls back to docs/). */
    private static Path scope(Path tmp) throws Exception {
        Path src = Path.of(System.getProperty("entries.fixtures", "../mdalog/src/test/resources/fixtures"))
                .resolve("entries-corpus").toAbsolutePath().normalize();
        Files.createDirectories(tmp.resolve("docs"));
        for (String f : List.of("log.md", "sdlc-design.md", "tech-spec.md")) {
            Files.copy(src.resolve("docs").resolve(f), tmp.resolve("docs").resolve(f));
        }
        return tmp;
    }

    /** One bundle run with {@code specs} on stdin. */
    private static AddCommandTest.Run bundle(Path scope, String specs, String... extra) {
        InputStream saved = System.in;
        try {
            System.setIn(new ByteArrayInputStream(specs.getBytes(StandardCharsets.UTF_8)));
            String[] argv = Stream.concat(
                    Stream.of("bundle", "--workflow-id", WF, "--scope", scope.toString()),
                    Stream.of(extra)).toArray(String[]::new);
            return new AddCommandTest.Run(argv);
        } finally {
            System.setIn(saved);
        }
    }

    private static List<String> ids(String stdout) {
        Matcher m = ID.matcher(stdout);
        return m.results().map(r -> r.group(1)).toList();
    }

    @Test
    void aBundleLandsEveryRowUnderOneHoldWithItsSiblingReferencesResolved(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        AddCommandTest.Run r = bundle(scope, """
                [{"type":"decision","content":"first bundle entry","section":"§A"},
                 {"type":"decision","content":"second bundle entry","section":"§B","relationships":["supports:#1"]},
                 {"type":"question","content":"q references first decision","relationships":[{"type":"references","target":"#1"}]}]
                """);
        assertEquals(0, r.exit, r.err);
        List<String> ids = ids(r.out);
        assertEquals(3, ids.size(), r.out);
        assertTrue(r.out.startsWith("{\"status\":\"committed\",\"entries\":[{\"id\":\""), r.out);
        assertTrue(r.out.endsWith("}]}\n"), r.out);
        assertEquals(3, ids.stream().distinct().count(), "no slot is handed another's address");

        String shard = Files.readString(scope.resolve("docs/log/" + WF + ".md"));
        assertTrue(shard.contains("| " + ids.get(0) + " | first bundle entry | §A |\n"), shard);
        assertTrue(shard.contains("| " + ids.get(1) + " | second bundle entry | §B | @supports(" + ids.get(0) + ") |\n"), shard);
        // The MCP object form of a relationship resolves the same `#N` as the bare string form.
        assertTrue(shard.contains("@references(" + ids.get(0) + ")"), shard);
        assertFalse(shard.contains("#1"), "the placeholder is gone from the row: " + shard);

        // The sidecar carries the type the id does not encode, an empty alias (CI assigns it at
        // landing) and one sequence per slot.
        List<String> sidecar = Files.readAllLines(scope.resolve("docs/entry-identity/" + WF + ".jsonl"));
        assertEquals(3, sidecar.size());
        for (int i = 0; i < 3; i++) {
            assertEquals("{\"hash\":\"" + ids.get(i) + "\",\"id\":\"\",\"workflow_id\":\"" + WF + "\",\"seq\":" + (i + 1)
                    + ",\"type\":\"" + (i == 2 ? "question" : "decision") + "\"}", sidecar.get(i));
        }
        // Genesis + one decision.recorded per entry, each caused_by the line above it.
        List<String> events = Files.readAllLines(scope.resolve(".workflow/" + WF + "/workflow-events.jsonl"));
        assertEquals(4, events.size());
        assertTrue(events.get(0).contains("\"type\":\"workflow.started\",\"schema_version\":1,\"caused_by\":null"), events.get(0));
        for (int i = 1; i < 4; i++) {
            assertTrue(events.get(i).contains("\"caused_by\":\"" + events.get(i - 1).substring(7, 33) + "\""), events.get(i));
        }
        assertEquals(0, Files.list(scope.resolve(".workflow/" + WF + "/intents")).count(), "intents consumed");
        assertFalse(Files.exists(scope.resolve("docs/.entry-assign.lock")), "mutex released");

        // A second bundle continues the sequence rather than restarting it, so the four addresses differ.
        AddCommandTest.Run second = bundle(scope, "[{\"type\":\"decision\",\"content\":\"first bundle entry\"}]");
        assertEquals(0, second.exit, second.err);
        assertNotEquals(ids.get(0), ids(second.out).get(0), "same content, later sequence, different address");
        assertEquals(4, Files.readAllLines(scope.resolve("docs/entry-identity/" + WF + ".jsonl")).size());
    }

    @Test
    void identicalContentInTwoSlotsStillGetsTwoAddresses(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        AddCommandTest.Run r = bundle(scope, """
                [{"type":"decision","content":"the very same words"},
                 {"type":"decision","content":"the very same words"}]
                """);
        assertEquals(0, r.exit, r.err);
        List<String> ids = ids(r.out);
        // The salt varies across the bundle because the sequence does: a per-slot `seq-for` would
        // hand both the same one and unique_by(.id) would absorb one of two different entries.
        assertNotEquals(ids.get(0), ids.get(1));
    }

    @Test
    void anInvalidSpecIsExitTwoWithNothingWritten(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        record Case(String specs, String stderr) {
        }
        List<Case> cases = List.of(
                new Case("{\"not\":\"an array\"}", "{\"error\":\"stdin must be a JSON array of entry specs\"}\n"),
                new Case("not json at all", "{\"error\":\"stdin must be a JSON array of entry specs\"}\n"),
                new Case("[]", "{\"error\":\"bundle must contain at least one spec\"}\n"),
                new Case("[{\"type\":\"decision\",\"content\":\"ok\"},{\"type\":\"imaginary\",\"content\":\"bad\"}]",
                        "{\"error\":\"invalid type at slot 2\",\"details\":{\"got\":\"imaginary\"}}\n"),
                new Case("[{\"type\":\"decision\",\"content\":\"\"}]", "{\"error\":\"content required at slot 1\"}\n"),
                new Case("[{\"type\":\"decision\",\"content\":\"line one\\nline two\"}]",
                        "{\"error\":\"content must not contain newlines at slot 1\"}\n"),
                new Case("[{\"type\":\"decision\",\"content\":\"x\",\"section\":\"a\\nb\"}]",
                        "{\"error\":\"section must not contain newlines at slot 1\"}\n"),
                new Case("[{\"type\":\"decision\",\"content\":\"x\",\"relationships\":\"nope\"}]",
                        "{\"error\":\"relationships must be an array at slot 1\"}\n"),
                new Case("[{\"type\":\"decision\",\"content\":\"a\"},{\"type\":\"decision\",\"content\":\"b\",\"relationships\":[\"supports:#5\"]}]",
                        "{\"error\":\"sibling reference out of range\",\"details\":{\"ref\":\"#5\",\"bundle_size\":2}}\n"),
                // A content-address is a legal target, but its shape is still checked: 11 hex digits is malformed.
                new Case("[{\"type\":\"decision\",\"content\":\"x\",\"relationships\":[\"references:entry_3588998fc3e\"]}]",
                        "{\"error\":\"malformed relationship target\",\"details\":{\"got\":\"references:entry_3588998fc3e\"}}\n"),
                new Case("[{\"type\":\"decision\",\"content\":\"x\",\"relationships\":[\"BAD:D-01\"]}]",
                        "{\"error\":\"malformed relationship type\",\"details\":{\"got\":\"BAD:D-01\"}}\n"));
        for (Case c : cases) {
            AddCommandTest.Run r = bundle(scope, c.specs());
            assertEquals(2, r.exit, c.specs());
            assertEquals(c.stderr(), r.err, c.specs());
            assertEquals("", r.out, c.specs());
        }
        assertFalse(Files.exists(scope.resolve("docs/entry-identity/" + WF + ".jsonl")), "no identity consumed");
        assertFalse(Files.exists(scope.resolve(".workflow/" + WF + "/workflow-events.jsonl")), "no event emitted");
        if (Files.exists(scope.resolve("docs/log/" + WF + ".md"))) {
            assertFalse(Files.readString(scope.resolve("docs/log/" + WF + ".md")).contains("| entry_"), "no row landed");
        }
    }

    @Test
    void badWorkflowIdAndUnknownFlagsAreRefused(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        InputStream saved = System.in;
        try {
            System.setIn(new ByteArrayInputStream("[{\"type\":\"decision\",\"content\":\"x\"}]".getBytes(StandardCharsets.UTF_8)));
            AddCommandTest.Run bad = new AddCommandTest.Run("bundle", "--workflow-id", "short-id", "--scope", scope.toString());
            assertEquals(2, bad.exit);
            assertEquals("{\"error\":\"invalid workflow_id (expected compound <slug>-<6-char-ULID-suffix>)\","
                    + "\"details\":{\"got\":\"short-id\"}}\n", bad.err);
            System.setIn(new ByteArrayInputStream("[{\"type\":\"decision\",\"content\":\"x\"}]".getBytes(StandardCharsets.UTF_8)));
            AddCommandTest.Run unknown = new AddCommandTest.Run("bundle", "--workflow-id", WF, "--nope", "x");
            assertEquals(2, unknown.exit);
            assertEquals("{\"error\":\"unknown arg\",\"details\":{\"arg\":\"--nope\"}}\n", unknown.err);
        } finally {
            System.setIn(saved);
        }
    }

    @Test
    void aBareAddressIsALegalNonSiblingTarget(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        // An entry is named by its address until CI aliases it, so a
        // bundle citing recent work has no number to cite.
        AddCommandTest.Run r = bundle(scope, "[{\"type\":\"decision\",\"content\":\"cites an already-landed hash-keyed entry\","
                + "\"relationships\":[\"references:entry_3588998fc3ed\"]}]");
        assertEquals(0, r.exit, r.err);
        assertTrue(Files.readString(scope.resolve("docs/log/" + WF + ".md")).contains("@references(entry_3588998fc3ed)"));
    }

    @Test
    void aMidBundleFailureRollsEverythingBackAndConsumesNoSequence(@TempDir Path tmp) throws Exception {
        Path scope = scope(tmp);
        // One bundle lands first, so the rollback has non-zero byte marks to restore rather than
        // an empty file it could "restore" by doing nothing.
        AddCommandTest.Run first = bundle(scope, "[{\"type\":\"decision\",\"content\":\"already landed\"}]");
        assertEquals(0, first.exit, first.err);
        String shardBefore = Files.readString(scope.resolve("docs/log/" + WF + ".md"));
        String eventsBefore = Files.readString(scope.resolve(".workflow/" + WF + "/workflow-events.jsonl"));
        String sidecarBefore = Files.readString(scope.resolve("docs/entry-identity/" + WF + ".jsonl"));

        AddCommandTest.Run crashed = withCrashHook("2", () -> bundle(scope, """
                [{"type":"decision","content":"a"},{"type":"decision","content":"b"},{"type":"decision","content":"c"}]
                """));
        assertEquals(3, crashed.exit, crashed.err);
        assertTrue(crashed.err.startsWith("{\"error\":\"simulated crash hook\",\"details\":{\"slot\":3,\"entry_id\":\"entry_"), crashed.err);
        assertEquals(shardBefore, Files.readString(scope.resolve("docs/log/" + WF + ".md")), "shard at its pre-bundle bytes");
        assertEquals(eventsBefore, Files.readString(scope.resolve(".workflow/" + WF + "/workflow-events.jsonl")), "journal too");
        assertEquals(sidecarBefore, Files.readString(scope.resolve("docs/entry-identity/" + WF + ".jsonl")), "and the sidecar");
        assertEquals(0, Files.list(scope.resolve(".workflow/" + WF + "/intents")).count(), "no intent left to be replayed");

        // The retry gets the address the rolled-back entry would have had: a rollback that consumed a
        // sequence would make the id a function of how many times the write was attempted.
        AddCommandTest.Run retry = bundle(scope, "[{\"type\":\"decision\",\"content\":\"a\"}]");
        assertEquals(0, retry.exit, retry.err);
        assertEquals(2, Files.readAllLines(scope.resolve("docs/entry-identity/" + WF + ".jsonl")).size());
        assertTrue(Files.readString(scope.resolve("docs/entry-identity/" + WF + ".jsonl")).contains("\"seq\":2"), "seq 2, not 4");
    }

    /**
     * The {@code BUNDLE_CRASH_AFTER_N} hook is an environment variable, which an in-process run
     * cannot set, so the command reads it through a seam and the test drives that (as with
     * {@code AddCommand.gitFactory}).
     */
    private static AddCommandTest.Run withCrashHook(String value, java.util.function.Supplier<AddCommandTest.Run> body) {
        java.util.function.Supplier<String> saved = BundleCommand.crashHookValue;
        BundleCommand.crashHookValue = () -> value;
        try {
            return body.get();
        } finally {
            BundleCommand.crashHookValue = saved;
        }
    }
}
