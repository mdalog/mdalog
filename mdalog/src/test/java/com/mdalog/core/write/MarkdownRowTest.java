package com.mdalog.core.write;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mdalog.core.model.Edge;
import com.mdalog.core.model.Status;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The Markdown row a record renders to, form by form. */
class MarkdownRowTest {

    @Test
    void amendsAndTypedEdgeRow() {
        EntryRecord r = new EntryRecord("entry_9ccf601fe66a", "decision", Status.SETTLED,
                "Promotes the plain citation in D-133 to a typed edge — relates-to:Q-73.", "backfill",
                List.of(Edge.of("amends", "D-133"), Edge.of("relates-to", "Q-73")));
        assertEquals("| entry_9ccf601fe66a | Promotes the plain citation in D-133 to a typed edge — relates-to:Q-73. "
                + "| backfill | @amends(D-133) @relates-to(Q-73) |", MarkdownRow.render(r));
    }

    @Test
    void supersedeRowCarriesTheJustificationInTheContent() {
        String content = "supersedes entry_8e5ea4cb0a66: the storage choice reverses; the file layout and the naming rule "
                + "of D-252 carry over unchanged. The earlier choice was made on write latency alone.";
        EntryRecord r = new EntryRecord("entry_88380dcdea33", "decision", Status.SETTLED, content, "storage",
                List.of(Edge.of("refines", "D-252"), Edge.of("references", "D-13"), Edge.of("supersedes", "entry_8e5ea4cb0a66")));
        assertEquals("| entry_88380dcdea33 | " + content + " | storage | @refines(D-252) @references(D-13) @supersedes(entry_8e5ea4cb0a66) |",
                MarkdownRow.render(r));
    }

    @Test
    void pipesAreEscapedInContentAndSectionAndThreeCellFormWithoutEdges() {
        EntryRecord r = new EntryRecord("entry_d19257ea7955", "finding", Status.SETTLED,
                "a bundle-written `| D-31 |` beside an add-written `| entry_… |`", "a|b", List.of());
        assertEquals("| entry_d19257ea7955 | a bundle-written `\\| D-31 \\|` beside an add-written `\\| entry_… \\|` | a\\|b |",
                MarkdownRow.render(r));
        assertEquals("| D-09 | plain | — |", MarkdownRow.render(new EntryRecord("D-09", "decision", Status.SETTLED, "plain", "—", List.of())));
    }

    @Test
    void retractsRendersTheTriple() {
        EntryRecord r = new EntryRecord("entry_000000000000", "decision", Status.SETTLED, "c", "—",
                List.of(Edge.of("amends", "D-104"), Edge.retracts("D-104", "supersedes", "Q-64"), Edge.of("resolves", "Q-64")));
        assertEquals("| entry_000000000000 | c | — | @amends(D-104) @retracts(D-104,supersedes,Q-64) @resolves(Q-64) |", MarkdownRow.render(r));
    }

    @Test
    void shardHeaderIsTheRealOne() {
        // The header a new shard starts with, compared byte for byte.
        String expected = "# Workflow native-storage-T8VC9A — entry log\n"
                + "\n"
                + "Per-workflow log shard. Each row is one agent-authored entry emitted via\n"
                + "`mdalog add`. Do not hand-edit — append-only.\n"
                + "\n"
                + "See the lock in `docs/log.md` (multi-agent parallel-writer session).\n"
                + "\n"
                + "| ID | Content | Section | Edges |\n"
                + "|----|---------|---------|-------|\n";
        assertEquals(expected, MarkdownRow.shardHeader("native-storage-T8VC9A"));
    }

    @Test
    void nativeRecordShape() {
        EntryRecord r = new EntryRecord("entry_000000000000", "question", EntryRecord.statusFor("question"), "why?", "—",
                List.of(Edge.of("references", "D-01"), Edge.retracts("D-05", "supports", "D-03")));
        Map<String, Object> json = r.toJson();
        assertEquals(List.of("id", "type", "status", "content", "section", "edges"), List.copyOf(json.keySet()));
        assertEquals("open", json.get("status"));
        assertEquals(List.of(Map.of("type", "references", "target", "D-01"),
                Map.of("type", "retracts", "entry", "D-05", "edgeType", "supports", "target", "D-03")), json.get("edges"));
        assertEquals(Status.SETTLED, EntryRecord.statusFor("finding"));
    }
}
