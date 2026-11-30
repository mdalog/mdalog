package com.mdalog.core.write;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.Fixtures;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.index.IndexBuilder;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.model.Entry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The preflight's messages, verbatim and in check order; the pre-checks against the fixture corpus's fold. */
class WritePreflightTest {

    static final GraphDef SDLC = GraphRegistry.sdlcFallback();
    static final String WF = "test-wf-ABCDEF";

    private static String reject(AddRequest req) {
        WriteException e = assertThrows(WriteException.class, () -> WritePreflight.plan(req, SDLC, false));
        assertEquals(2, e.exitCode());
        assertEquals(1, e.stderrLines().size());
        return e.stderrLines().get(0);
    }

    @Test
    void requiredFlagsAreCheckedInOrder() {
        assertEquals("{\"error\":\"--type required\"}", reject(AddRequest.of("", "", "")));
        assertEquals("{\"error\":\"--content required\"}", reject(AddRequest.of("decision", "", "")));
        assertEquals("{\"error\":\"--workflow-id required (or WORKFLOW_ID env)\"}", reject(AddRequest.of("decision", "x", "")));
    }

    @Test
    void supersedeAndJustificationGoTogether() {
        assertEquals("{\"error\":\"--supersede target must be an entry id: ^([DPQTFO]|PD-[DHFRQPU])-[0-9]+$ or ^entry_[0-9a-f]{12}$\","
                + "\"details\":{\"got\":\"X-1\"}}", reject(AddRequest.of("decision", "x", WF).withSupersede("X-1", "why")));
        assertEquals("{\"error\":\"--justification required when --supersede is set\"}",
                reject(AddRequest.of("decision", "x", WF).withSupersede("D-03", "")));
        assertEquals("{\"error\":\"--justification must not contain newlines (single-row only)\"}",
                reject(AddRequest.of("decision", "x", WF).withSupersede("D-03", "a\nb")));
        assertEquals("{\"error\":\"--justification given without --supersede\"}",
                reject(AddRequest.of("decision", "x", WF).withSupersede("", "why")));
        assertEquals("{\"error\":\"--amends and --supersede name the same entry — amending an entry does not supersede it "
                + "(D-232 is additive-only)\"}", reject(AddRequest.of("decision", "x", WF).withSupersede("D-03", "why").withAmends("D-03")));
        assertEquals("{\"error\":\"--amends target must be an entry id: ^([DPQTFO]|PD-[DHFRQPU])-[0-9]+$ or ^entry_[0-9a-f]{12}$\","
                + "\"details\":{\"got\":\"entry_short\"}}", reject(AddRequest.of("decision", "x", WF).withAmends("entry_short")));
    }

    @Test
    void retractsShape() {
        String msg = "{\"error\":\"--retracts must be <entry>,<type>,<target> (e.g. D-104,supersedes,Q-64)\",\"details\":{\"got\":";
        assertEquals(msg + "\"D-104,supersedes\"}}", reject(AddRequest.of("decision", "x", WF).withRetracts("D-104,supersedes")));
        assertEquals(msg + "\"D-104,Supersedes,Q-64\"}}", reject(AddRequest.of("decision", "x", WF).withRetracts("D-104,Supersedes,Q-64")));
        assertEquals(msg + "\"d-104,supersedes,Q-64\"}}", reject(AddRequest.of("decision", "x", WF).withRetracts("d-104,supersedes,Q-64")));
    }

    @Test
    void typeContentAndWorkflowIdShapes() {
        assertEquals("{\"error\":\"invalid --type\",\"details\":{\"got\":\"idea\",\"valid\":[\"decision\",\"principle\",\"question\","
                + "\"finding\",\"thesis\",\"observation\"]}}", reject(AddRequest.of("idea", "x", WF)));
        WriteException cfg = assertThrows(WriteException.class, () -> WritePreflight.plan(AddRequest.of("idea", "x", WF), SDLC, true));
        assertEquals("{\"error\":\"invalid --graph or --type (or invalid mdalog.config.json)\",\"details\":{\"graph\":\"sdlc\",\"type\":\"idea\"}}",
                cfg.stderrLines().get(0));
        assertEquals("{\"error\":\"--content must not contain newlines (single table row only)\"}", reject(AddRequest.of("decision", "a\nb", WF)));
        assertEquals("{\"error\":\"invalid workflow_id (expected compound <slug>-<6-char-ULID-suffix>)\",\"details\":{\"got\":\"Test-WF\"}}",
                reject(AddRequest.of("decision", "x", "Test-WF")));
        assertEquals("{\"error\":\"invalid workflow_id (expected compound <slug>-<6-char-ULID-suffix>)\",\"details\":{\"got\":\"wf-abcdef\"}}",
                reject(AddRequest.of("decision", "x", "wf-abcdef")), "suffix must be upper-case Crockford");
    }

    /**
     * {@code --section} is a row-injection vector: {@link MarkdownRow} escapes only pipes, so a
     * section with a line break and a forged row would append forged rows and edges to the shard.
     * The guard covers the carriage return too, which every shard reader treats as a line break.
     */
    @Test
    void sectionCannotCarryAForgedRow() {
        String forged = "S1\n| D-99 | forged by a section | S1 | @supersedes(D-01) |";
        assertEquals("{\"error\":\"--section must not contain newlines (single table row only)\"}",
                reject(section("decision", "x", forged, WF)));
        assertEquals("{\"error\":\"--section must not contain newlines (single table row only)\"}",
                reject(section("decision", "x", "S1\r| D-99 | forged | S1 | |", WF)));
        // The check is in checkFlags, so the bundle preflight sees it too, before any row is written.
        WriteException e = assertThrows(WriteException.class,
                () -> WritePreflight.checkFlags(section("decision", "x", forged, WF)));
        assertEquals(2, e.exitCode());
        // A carriage return in --content and --justification is refused with their newline messages.
        assertEquals("{\"error\":\"--content must not contain newlines (single table row only)\"}",
                reject(AddRequest.of("decision", "a\rb", WF)));
        assertEquals("{\"error\":\"--justification must not contain newlines (single-row only)\"}",
                reject(AddRequest.of("decision", "x", WF).withSupersede("D-03", "a\rb")));
        // An ordinary section still passes, pipes included (MarkdownRow escapes those).
        assertEquals("S1 | S2", WritePreflight.plan(section("decision", "x", "S1 | S2", WF), SDLC, false).section());
    }

    private static AddRequest section(String type, String content, String section, String workflowId) {
        return new AddRequest(type, content, section, "", workflowId, Optional.empty(), "", "", "", "", false, false);
    }

    @Test
    void relationshipsAreParsedInOrderTrimmedAndAnyLowercaseTypePasses() {
        WritePreflight.Plan p = WritePreflight.plan(AddRequest.of("decision", "  x  ", WF)
                .withRelationships(" supports:D-03 , relates-to:Q-01,,references:entry_8e5ea4cb0a66 "), SDLC, false);
        assertEquals("x", p.content());
        assertEquals("D", p.typeLetter());
        assertEquals("@supports(D-03) @relates-to(Q-01) @references(entry_8e5ea4cb0a66)",
                MarkdownRow.edgeCell(new EntryRecord("x", "decision", EntryRecord.statusFor("decision"), "x", "—", p.edges())));
        assertTrue(p.hasTypedEdge());
        assertFalse(p.needsSnapshot());
        assertEquals("{\"error\":\"malformed relationship\",\"details\":{\"got\":\"supports:D-3x\",\"expected\":"
                + "\"type:target (e.g. supports:D-12 or realized-by:PD-D-01)\"}}",
                reject(AddRequest.of("decision", "x", WF).withRelationships("supports:D-3x")));
        assertEquals("{\"error\":\"malformed relationship\",\"details\":{\"got\":\"Supports:D-03\",\"expected\":"
                + "\"type:target (e.g. supports:D-12 or realized-by:PD-D-01)\"}}",
                reject(AddRequest.of("decision", "x", WF).withRelationships("Supports:D-03")));
        // The test is on the raw flag: an all-blank --relationships still counts as "typed".
        assertTrue(WritePreflight.plan(AddRequest.of("decision", "x", WF).withRelationships(" , "), SDLC, false).hasTypedEdge());
        assertFalse(WritePreflight.plan(AddRequest.of("decision", "x", WF), SDLC, false).hasTypedEdge());
    }

    @Test
    void cellOrderIsAmendsRelationshipsSupersedesRetractsAndTheContentIsPrefixed() {
        WritePreflight.Plan p = WritePreflight.plan(AddRequest.of("decision", "new model", WF)
                .withRelationships("references:D-01")
                .withSupersede("D-03", "it was wrong")
                .withAmends("D-05")
                .withRetracts("D-05,supports,D-03"), SDLC, false);
        assertEquals("supersedes D-03: it was wrong. new model", p.content());
        assertEquals("@amends(D-05) @references(D-01) @supersedes(D-03) @retracts(D-05,supports,D-03)",
                MarkdownRow.edgeCell(new EntryRecord("x", "decision", EntryRecord.statusFor("decision"), "x", "—", p.edges())));
        assertTrue(p.needsSnapshot());
    }

    private static List<Entry> snapshot() {
        return IndexBuilder.build(SDLC, new FileCorpus(Fixtures.dir("entries-corpus")), Instant.EPOCH).envelope().entries();
    }

    private static String rejectCheck(AddRequest req) {
        WritePreflight.Plan p = WritePreflight.plan(req, SDLC, false);
        WriteException e = assertThrows(WriteException.class, () -> WritePreflight.check(p, snapshot()));
        assertEquals(2, e.exitCode());
        return e.stderrLines().get(0);
    }

    @Test
    void preChecksAgainstTheFixtureFold() {
        List<Entry> entries = snapshot();
        WritePreflight.check(WritePreflight.plan(AddRequest.of("decision", "x", WF).withSupersede("D-03", "why"), SDLC, false), entries);
        WritePreflight.check(WritePreflight.plan(AddRequest.of("decision", "x", WF).withSupersede("D-3", "why"), SDLC, false), entries);
        WritePreflight.check(WritePreflight.plan(AddRequest.of("decision", "x", WF).withAmends("P-02"), SDLC, false), entries);
        WritePreflight.check(WritePreflight.plan(AddRequest.of("decision", "x", WF).withRetracts("D-05,supports,D-03"), SDLC, false), entries);
        // D-07 declares @supersedes(D-04): the fixture's reversed entry.
        assertEquals("{\"error\":\"double-supersede: target already superseded\",\"details\":{\"target\":\"D-04\"}}",
                rejectCheck(AddRequest.of("decision", "x", WF).withSupersede("D-04", "why")));
        assertEquals("{\"error\":\"--supersede target not found in docs/\",\"details\":{\"target\":\"D-99\"}}",
                rejectCheck(AddRequest.of("decision", "x", WF).withSupersede("D-99", "why")));
        assertEquals("{\"error\":\"--amends target not found in docs/\",\"details\":{\"target\":\"Q-09\"}}",
                rejectCheck(AddRequest.of("decision", "x", WF).withAmends("Q-09")));
        assertEquals("{\"error\":\"--retracts entry not found in docs/\",\"details\":{\"entry\":\"D-99\"}}",
                rejectCheck(AddRequest.of("decision", "x", WF).withRetracts("D-99,supports,D-03")));
        assertEquals("{\"error\":\"--retracts target not found in docs/\",\"details\":{\"target\":\"D-98\"}}",
                rejectCheck(AddRequest.of("decision", "x", WF).withRetracts("D-05,supports,D-98")));
        assertEquals("{\"error\":\"--retracts names an edge nobody declared\",\"details\":{\"entry\":\"D-05\",\"type\":\"supports\",\"target\":\"D-04\"}}",
                rejectCheck(AddRequest.of("decision", "x", WF).withRetracts("D-05,supports,D-04")));
        // The fold-matched triple: @T(X) may be declared anywhere, not only on B's own row (D-06 declares the edge, not D-05).
        WritePreflight.check(WritePreflight.plan(AddRequest.of("decision", "x", WF).withRetracts("D-05,contradicts,D-04"), SDLC, false), entries);
        assertTrue(WritePreflight.exists(entries, "P-01"));
        assertFalse(WritePreflight.exists(entries, "P-03"));
        assertTrue(WritePreflight.declares(entries, "supersedes", "D-4"), "an unpadded target matches the fold's canonical D-04");
        assertFalse(WritePreflight.declares(entries, "supersedes", "D-3"), "D-03 is not superseded by anyone");
    }

    @Test
    void bashTrimIsAsciiSpaceOnly() {
        assertEquals("a b", WritePreflight.trimSpace(" \t\r\na b \f"));
        assertEquals(" a ", WritePreflight.trimSpace(" a "), "NBSP is not [[:space:]] in the C locale");
    }
}
