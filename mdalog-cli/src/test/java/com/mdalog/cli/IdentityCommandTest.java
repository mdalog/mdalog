package com.mdalog.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code mdalog identity} through the real command tree: its three verbs.
 *
 * <p>The sidecar directory follows {@code MDALOG_IDENTITY_DIR}, which an in-process test cannot
 * set, so every case runs against the default {@code docs/entry-identity} under its own temporary
 * {@code --scope}.
 */
class IdentityCommandTest {

    private static AddCommandTest.Run identity(String... argv) {
        String[] full = new String[argv.length + 1];
        full[0] = "identity";
        System.arraycopy(argv, 0, full, 1, argv.length);
        return new AddCommandTest.Run(full);
    }

    private static Path contentFile(Path tmp, String name, String content) throws Exception {
        Path file = tmp.resolve(name);
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    private static String compute(Path tmp, String workflow, String seq, String content) throws Exception {
        Path file = contentFile(tmp, "c-" + Math.abs((workflow + seq + content).hashCode()), content);
        AddCommandTest.Run r = identity("compute", "--workflow", workflow, "--seq", seq, "--content-file", file.toString());
        assertEquals(0, r.exit, r.err);
        return r.out.strip();
    }

    @Test
    void theAddressIsDeterministicAndSaltedByWorkflowAndSequence(@TempDir Path tmp) throws Exception {
        String a = compute(tmp, "wf-AAA111", "1", "a decision about caching");
        assertEquals(a, compute(tmp, "wf-AAA111", "1", "a decision about caching"), "deterministic");
        assertTrue(a.matches("^entry_[0-9a-f]{12}$"), a);
        // If any of the three salt components collapsed, uniqueness would be probabilistic.
        assertNotEquals(a, compute(tmp, "wf-BBB222", "1", "a decision about caching"), "another workflow");
        assertNotEquals(a, compute(tmp, "wf-AAA111", "2", "a decision about caching"), "another sequence");
        assertNotEquals(a, compute(tmp, "wf-AAA111", "1", "a decision about something else"), "other content");
        // JSON framing, not a delimiter join: content that looks like the separator cannot forge it.
        assertNotEquals(a, compute(tmp, "wf-AAA111", "1", "x\", \"s\": \"9"), "not forgeable");
    }

    @Test
    void sequenceIsCountedPerWorkflowAndAdvancesOnlyForTheOneThatRecorded(@TempDir Path tmp) throws Exception {
        AddCommandTest.Run first = identity("seq-for", "--workflow", "wf-CCC333", "--scope", tmp.toString());
        assertEquals(0, first.exit, first.err);
        assertEquals("1\n", first.out);

        Path file = contentFile(tmp, "first", "first entry");
        AddCommandTest.Run recorded = identity("record", "--workflow", "wf-CCC333", "--seq", "1",
                "--content-file", file.toString(), "--id", "D-900", "--scope", tmp.toString());
        assertEquals(0, recorded.exit, recorded.err);
        assertEquals(recorded.out.strip(), compute(tmp, "wf-CCC333", "1", "first entry"), "record prints the address it wrote");
        assertEquals("2\n", identity("seq-for", "--workflow", "wf-CCC333", "--scope", tmp.toString()).out);
        assertEquals("1\n", identity("seq-for", "--workflow", "wf-DDD444", "--scope", tmp.toString()).out,
                "another workflow never contends — that is what salting with the id buys");

        // Append-only: a workflow's identities accumulate, one line per entry.
        Path second = contentFile(tmp, "second", "second entry");
        assertEquals(0, identity("record", "--workflow", "wf-CCC333", "--seq", "2", "--content-file", second.toString(),
                "--id", "D-902", "--scope", tmp.toString()).exit);
        assertEquals(2, Files.readAllLines(tmp.resolve("docs/entry-identity/wf-CCC333.jsonl")).size());
    }

    @Test
    void theRecordCarriesTheTypeAndOmitsItWhenNoneIsDeclared(@TempDir Path tmp) throws Exception {
        Path file = contentFile(tmp, "c", "a decision about caching");
        AddCommandTest.Run typed = identity("record", "--workflow", "wf-TYP001", "--seq", "1",
                "--content-file", file.toString(), "--id", "D-01", "--type", "decision", "--scope", tmp.toString());
        assertEquals(0, typed.exit, typed.err);
        assertEquals("{\"hash\":\"" + typed.out.strip() + "\",\"id\":\"D-01\",\"workflow_id\":\"wf-TYP001\",\"seq\":1,"
                + "\"type\":\"decision\"}", Files.readString(tmp.resolve("docs/entry-identity/wf-TYP001.jsonl")).strip());

        AddCommandTest.Run untyped = identity("record", "--workflow", "wf-TYP002", "--seq", "1",
                "--content-file", file.toString(), "--id", "D-01", "--scope", tmp.toString());
        assertEquals(0, untyped.exit, untyped.err);
        // Omitted, not written empty: a reader must be able to tell "not declared" from
        // "declared as nothing".
        assertEquals("{\"hash\":\"" + untyped.out.strip() + "\",\"id\":\"D-01\",\"workflow_id\":\"wf-TYP002\",\"seq\":1}",
                Files.readString(tmp.resolve("docs/entry-identity/wf-TYP002.jsonl")).strip());
        // And the type is metadata on the record, never an input to the digest: if it leaked in,
        // every content-address already recorded for a landed entry would change.
        assertEquals(compute(tmp, "wf-TYP001", "1", "a decision about caching"), typed.out.strip());
    }

    @Test
    void theEmptyWorkflowIsALegalHashInputButNotALegalSidecarName(@TempDir Path tmp) throws Exception {
        Path file = contentFile(tmp, "c", "a pre-author entry");
        // An empty workflow id is a legitimate hash input, so `--workflow ""` computes ...
        AddCommandTest.Run computed = identity("compute", "--workflow", "", "--seq", "7", "--content-file", file.toString());
        assertEquals(0, computed.exit, computed.err);
        assertTrue(computed.out.strip().startsWith("entry_"), computed.out);
        // ... and only `record`, which turns it into a filename, refuses it.
        AddCommandTest.Run recorded = identity("record", "--workflow", "", "--seq", "7",
                "--content-file", file.toString(), "--id", "D-01", "--scope", tmp.toString());
        assertEquals(2, recorded.exit);
        assertEquals("{\"error\":\"--workflow must be non-empty to record\"}\n", recorded.err);
    }

    @Test
    void invocationErrorsAreExitTwoWithIdentitysMessages(@TempDir Path tmp) throws Exception {
        Path file = contentFile(tmp, "c", "x");
        AddCommandTest.Run r = identity("compute", "--seq", "1", "--content-file", file.toString());
        assertEquals(2, r.exit);
        assertEquals("{\"error\":\"--workflow is required\"}\n", r.err);

        r = identity("compute", "--workflow", "wf-X", "--content-file", file.toString());
        assertEquals(2, r.exit);
        assertEquals("{\"error\":\"--seq is required\"}\n", r.err);

        r = identity("compute", "--workflow", "wf-X", "--seq", "1", "--content-file", tmp.resolve("nope").toString());
        assertEquals(2, r.exit);
        assertEquals("{\"error\":\"--content-file must be readable\"}\n", r.err);

        r = identity("seq-for");
        assertEquals(2, r.exit);
        assertEquals("{\"error\":\"--workflow is required\"}\n", r.err);

        r = identity("record", "--workflow", "wf-X", "--seq", "1", "--content-file", file.toString());
        assertEquals(2, r.exit);
        assertEquals("{\"error\":\"--id is required\"}\n", r.err);

        r = identity("bogus");
        assertEquals(2, r.exit);
        assertEquals("{\"error\":\"unknown command 'bogus'\"}\n", r.err);

        r = identity("compute", "--nope", "x");
        assertEquals(2, r.exit);
        assertEquals("{\"error\":\"unknown argument '--nope'\"}\n", r.err);

        // No verb at all prints the header and is still an invocation error; --help is exit 0.
        r = identity();
        assertEquals(2, r.exit);
        assertTrue(r.out.contains("mdalog identity compute --workflow"), r.out);
        assertEquals(0, identity("--help").exit);
    }
}
