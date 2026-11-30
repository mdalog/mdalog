package com.mdalog.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.mcp.ops.EntriesOpException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Every op end to end through {@link com.mdalog.mcp.ops.EntriesOps} over a fixture repo. */
class EntriesOpsIntegrationTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o) {
        return (List<Object>) o;
    }

    @Test
    void queryRunsBothModesThroughTheDispatcher(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));

        Object byId = w.ops().call("entries.query", Map.of("subcommand", "by-id", "id", "D-01"), Optional.empty());
        assertEquals("D-01", map(byId).get("id"));
        assertEquals("decision", map(byId).get("type"));

        Object byType = w.ops().call("entries.query", Map.of("subcommand", "by-type", "type", "question"), Optional.empty());
        assertFalse(list(byType).isEmpty());
        for (Object row : list(byType)) {
            assertEquals("question", map(row).get("type"));
        }

        Object relatingTo = w.ops().call("entries.query",
                Map.of("subcommand", "relating-to", "id", "D-03", "edge_type", "supports"), Optional.empty());
        assertTrue(list(relatingTo).stream().anyMatch(r -> "D-05".equals(map(r).get("id"))), String.valueOf(relatingTo));

        // Mode B: the named-query catalogue, envelope and all.
        Object named = w.ops().call("entries.query", Map.of("name", "entries.by-type", "params", Map.of("type", "decision")),
                Optional.empty());
        assertEquals("entries.by-type", map(named).get("query"));
        assertTrue(map(named).containsKey("data"), String.valueOf(named));
    }

    @Test
    void queryRejectsArgumentsTheContractRejects(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        // A malformed id fails the declared id pattern.
        EntriesOpException bad = assertThrows(EntriesOpException.class,
                () -> w.ops().call("entries.query", Map.of("subcommand", "by-id", "id", "nope"), Optional.empty()));
        assertEquals("invalid_args", bad.code());
        // "One of subcommand or name" is not in the contract's schema; the handler enforces it.
        EntriesOpException neither = assertThrows(EntriesOpException.class,
                () -> w.ops().call("entries.query", Map.of(), Optional.empty()));
        assertEquals("exactly one of `subcommand` or `name` must be set", neither.getMessage());
        EntriesOpException both = assertThrows(EntriesOpException.class, () -> w.ops().call("entries.query",
                Map.of("subcommand", "by-id", "id", "D-01", "name", "entries.by-type"), Optional.empty()));
        assertEquals("exactly one of `subcommand` or `name` must be set", both.getMessage());
    }

    @Test
    void aQueryAgainstAGraphWhoseIndexIsNotBuiltIsHonestlyEmpty(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        // The fixture has no pdlc index, so by-id answers null and list forms [], without error
        // and without falling back to the sdlc graph.
        assertEquals(null, w.ops().call("entries.query",
                Map.of("subcommand", "by-id", "id", "PD-D-3", "graph", "pdlc"), Optional.empty()));
        assertEquals(List.of(), w.ops().call("entries.query",
                Map.of("subcommand", "by-type", "type", "hypothesis", "graph", "pdlc"), Optional.empty()));
        // The sdlc graph still answers from its own index.
        assertEquals("D-01", map(w.ops().call("entries.query",
                Map.of("subcommand", "by-id", "id", "D-01", "graph", "sdlc"), Optional.empty())).get("id"));
    }

    @Test
    void foldWalksBothDirectionsAndReportsTruncation(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));

        Map<String, Object> depth0 = map(w.ops().call("entries.fold", Map.of("root", "D-03", "depth", 0), Optional.empty()));
        assertEquals(true, depth0.get("found"));
        assertEquals(1, list(depth0.get("nodes")).size());
        assertEquals(List.of(), depth0.get("edges"));
        assertEquals(true, depth0.get("truncated"));

        Map<String, Object> depth1 = map(w.ops().call("entries.fold", Map.of("root", "D-03", "depth", 1), Optional.empty()));
        assertTrue(list(depth1.get("nodes")).size() > 1);
        assertTrue(list(depth1.get("edges")).stream().anyMatch(e ->
                "D-05".equals(map(e).get("from")) && "D-03".equals(map(e).get("to")) && "supports".equals(map(e).get("type"))),
                String.valueOf(depth1.get("edges")));

        Map<String, Object> missing = map(w.ops().call("entries.fold", Map.of("root", "D-99"), Optional.empty()));
        assertEquals(false, missing.get("found"));
        assertEquals(List.of(), missing.get("nodes"));
        assertEquals(2, missing.get("depth"), "server default depth");
    }

    @Test
    void occurrencesGrepsTheRepoAndClassifiesSurfaces(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        Map<String, Object> result = map(w.ops().call("entries.occurrences", Map.of("id", "D-01"), Optional.empty()));
        List<Object> hits = list(result.get("occurrences"));
        assertFalse(hits.isEmpty());
        assertTrue(hits.stream().allMatch(h -> "doc".equals(map(h).get("surface"))), String.valueOf(hits));
        assertTrue(hits.stream().anyMatch(h -> "docs/log.md".equals(map(h).get("path"))), String.valueOf(hits));

        Map<String, Object> none = map(w.ops().call("entries.occurrences", Map.of("id", "T-999"), Optional.empty()));
        assertEquals(List.of(), none.get("occurrences"));
    }

    @Test
    void referencedInGroupsByPathAndTagsResolves(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        Map<String, Object> result = map(w.ops().call("entries.referenced_in",
                Map.of("paths", List.of("docs/log.md")), Optional.empty()));
        List<Object> refs = list(result.get("refs"));
        assertFalse(refs.isEmpty());
        assertTrue(refs.stream().anyMatch(r -> "D-01".equals(map(r).get("entry_id")) && Boolean.TRUE.equals(map(r).get("resolves"))),
                String.valueOf(refs));
        assertTrue(map(result.get("by_path")).containsKey("docs/log.md"));

        EntriesOpException escape = assertThrows(EntriesOpException.class, () -> w.ops().call("entries.referenced_in",
                Map.of("paths", List.of("../outside.md")), Optional.empty()));
        assertEquals("invalid_args", escape.code());
    }

    @Test
    void addGoesThroughTheWritePathAndPublishes(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        Map<String, Object> result = map(w.ops().call("entries.add", Map.of(
                "workflow_id", Fixture.WORKFLOW,
                "type", "decision",
                "content", "A decision recorded over MCP, citing D-01",
                "section", "S9",
                "relationships", List.of(Map.of("type", "references", "target", "D-01"))), Optional.empty()));
        assertEquals("committed", result.get("status"));
        String id = String.valueOf(result.get("id"));
        assertTrue(id.matches("entry_[0-9a-f]{12}"), id);
        assertTrue(String.valueOf(result.get("intent_id")).matches("[0-9A-HJKMNP-TV-Z]{26}"));

        String shard = Files.readString(repo.resolve("docs/log/" + Fixture.WORKFLOW + ".md"));
        assertTrue(shard.endsWith("| " + id + " | A decision recorded over MCP, citing D-01 | S9 | @references(D-01) |\n"), shard);
        assertTrue(Files.isRegularFile(repo.resolve("docs/entry-identity/" + Fixture.WORKFLOW + ".jsonl")));
        assertEquals(1, w.published().size());
        assertEquals("entry.added", w.published().get(0).get("type"));
        assertEquals("entries/graph", w.published().get(0).get("channel"));

        // The write reloaded the store, so the new row is queryable.
        Object back = w.ops().call("entries.query", Map.of("subcommand", "by-id", "id", id), Optional.empty());
        assertEquals(id, map(back).get("id"));
    }

    @Test
    void addReplaysUnderTheContractsIdempotencyWindow(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        Map<String, Object> args = Map.of("workflow_id", Fixture.WORKFLOW, "type", "decision",
                "content", "An idempotent decision", "relationships", List.of(Map.of("type", "references", "target", "D-01")));
        Map<String, Object> first = map(w.ops().call("entries.add", args, Optional.of("req-1")));
        Map<String, Object> second = map(w.ops().call("entries.add", args, Optional.of("req-1")));
        assertEquals(first.get("id"), second.get("id"));
        // The replay stamp goes in `_meta` beside the result, since the declared result is closed.
        assertEquals(Map.of("replayed", true), second.get("_meta"));
        assertFalse(first.containsKey("_meta"));
        assertFalse(second.containsKey("replayed"));
        Map<String, Object> body = new java.util.LinkedHashMap<>(second);
        body.remove("_meta");
        assertEquals(first, body, "the replayed result is the cached result, validated the same way");
        assertEquals(1, Files.readAllLines(repo.resolve("docs/entry-identity/" + Fixture.WORKFLOW + ".jsonl")).size(),
                "the handler ran once for the request id");
        // entries.query declares idempotencyMs 0, so it is never served from the cache.
        assertEquals(600_000, w.ops().idempotencyMs("entries.add"));
        assertEquals(0, w.ops().idempotencyMs("entries.query"));
    }

    @Test
    void commitBundleResolvesSiblingPlaceholdersInOneCriticalSection(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        Map<String, Object> result = map(w.ops().call("entries.commit_bundle", Map.of(
                "workflow_id", Fixture.WORKFLOW,
                "entries", List.of(
                        Map.of("type", "decision", "content", "The first bundled decision",
                                "relationships", List.of(Map.of("type", "references", "target", "D-01"))),
                        Map.of("type", "finding", "content", "A finding derived from the first",
                                "relationships", List.of(Map.of("type", "derived-from", "target", "#1"))))),
                Optional.empty()));
        assertEquals("committed", result.get("status"));
        List<Object> entries = list(result.get("entries"));
        assertEquals(2, entries.size());
        String first = String.valueOf(map(entries.get(0)).get("id"));
        String shard = Files.readString(repo.resolve("docs/log/" + Fixture.WORKFLOW + ".md"));
        assertTrue(shard.contains("@derived-from(" + first + ")"), shard);
        assertEquals(1, w.published().size());
        assertEquals("entries.bundle_committed", w.published().get(0).get("type"));
    }

    @Test
    void commitBundlePreflightsEverySpecBeforeWritingAny(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        EntriesOpException e = assertThrows(EntriesOpException.class, () -> w.ops().call("entries.commit_bundle", Map.of(
                "workflow_id", Fixture.WORKFLOW,
                "entries", List.of(
                        Map.of("type", "decision", "content", "A good first row"),
                        // A newline in `content` passes the contract's JSON schema
                        // and fails the write path's own check.
                        Map.of("type", "thesis", "content", "A row that\nspans two lines"))),
                Optional.empty()));
        assertEquals("invalid_args", e.code());
        assertTrue(e.getMessage().contains("must not contain newlines"), e.getMessage());
        assertFalse(Files.exists(repo.resolve("docs/entry-identity/" + Fixture.WORKFLOW + ".jsonl")),
                "nothing was written: the bundle failed its preflight");
    }

    @Test
    void aFailedAddIsCachedSoARetryDoesNotWriteASecondRow(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        // The error reply is cached, so the retry gets the same answer without re-entering the
        // write path.
        Map<String, Object> args = Map.of("workflow_id", Fixture.WORKFLOW, "type", "decision",
                "content", "A decision that\ncannot be one row",
                "relationships", List.of(Map.of("type", "references", "target", "D-01")));
        EntriesOpException first = assertThrows(EntriesOpException.class,
                () -> w.ops().call("entries.add", args, Optional.of("req-err")));
        EntriesOpException replayed = assertThrows(EntriesOpException.class,
                () -> w.ops().call("entries.add", args, Optional.of("req-err")));
        assertEquals("invalid_args", first.code());
        assertEquals(first.code(), replayed.code());
        assertEquals(first.getMessage(), replayed.getMessage());
        assertFalse(Files.exists(repo.resolve("docs/entry-identity/" + Fixture.WORKFLOW + ".jsonl")));

        // A cached success is not re-run either.
        Map<String, Object> good = Map.of("workflow_id", Fixture.WORKFLOW, "type", "decision",
                "content", "A decision that is one row", "relationships",
                List.of(Map.of("type", "references", "target", "D-01")));
        w.ops().call("entries.add", good, Optional.of("req-ok"));
        w.ops().call("entries.add", good, Optional.of("req-ok"));
        assertEquals(1, Files.readAllLines(repo.resolve("docs/entry-identity/" + Fixture.WORKFLOW + ".jsonl")).size());
    }

    @Test
    void aNewlineInContentIsAnArgumentRejectionNotAWriteFailure(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        EntriesOpException e = assertThrows(EntriesOpException.class, () -> w.ops().call("entries.add", Map.of(
                "workflow_id", Fixture.WORKFLOW, "type", "decision",
                "content", "A row that\nspans two lines"), Optional.empty()));
        // The contract's schema does not catch it; the preflight rejects it as invalid_args.
        assertEquals("invalid_args", e.code());
        assertTrue(e.getMessage().contains("must not contain newlines"), e.getMessage());
        assertFalse(Files.exists(repo.resolve("docs/entry-identity/" + Fixture.WORKFLOW + ".jsonl")));
    }

    @Test
    void bundleSpecsMayReferenceEachOtherInBothDirections(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        // A cites B while B cites A. Every content address is computed before the first row is
        // written, so a forward `#N` resolves like a backward one.
        Map<String, Object> result = map(w.ops().call("entries.commit_bundle", Map.of(
                "workflow_id", Fixture.WORKFLOW,
                "entries", List.of(
                        Map.of("type", "decision", "content", "The decision the finding leans on",
                                "relationships", List.of(Map.of("type", "references", "target", "#2"))),
                        Map.of("type", "finding", "content", "The finding the decision cites",
                                "relationships", List.of(Map.of("type", "derived-from", "target", "#1"))))),
                Optional.empty()));
        List<Object> entries = list(result.get("entries"));
        String first = String.valueOf(map(entries.get(0)).get("id"));
        String second = String.valueOf(map(entries.get(1)).get("id"));
        String shard = Files.readString(repo.resolve("docs/log/" + Fixture.WORKFLOW + ".md"));
        assertTrue(shard.contains("@references(" + second + ")"), shard);
        assertTrue(shard.contains("@derived-from(" + first + ")"), shard);
        // Both rows are queryable, and each resolves the other.
        assertEquals(first, map(w.ops().call("entries.query", Map.of("subcommand", "by-id", "id", first),
                Optional.empty())).get("id"));
        assertTrue(list(w.ops().call("entries.query", Map.of("subcommand", "relating-to", "id", second),
                Optional.empty())).stream().anyMatch(r -> first.equals(map(r).get("id"))));
    }

    @Test
    void aPlaceholderNoSpecCanSatisfyIsRejectedBeforeAnythingIsWritten(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        EntriesOpException e = assertThrows(EntriesOpException.class, () -> w.ops().call("entries.commit_bundle", Map.of(
                "workflow_id", Fixture.WORKFLOW,
                "entries", List.of(Map.of("type", "decision", "content", "cites a sibling that is not there",
                        "relationships", List.of(Map.of("type", "references", "target", "#9"))))),
                Optional.empty()));
        assertEquals("invalid_args", e.code());
        assertTrue(e.getMessage().contains("#9"), e.getMessage());
        assertFalse(Files.exists(repo.resolve("docs/entry-identity/" + Fixture.WORKFLOW + ".jsonl")));
    }

    @Test
    void theCapsTheContractCannotExpressAreEnforcedAtValidation(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        List<Map<String, Object>> tooMany = new java.util.ArrayList<>();
        for (int i = 0; i <= com.mdalog.mcp.ops.EntriesOps.MAX_BUNDLE_ENTRIES; i++) {
            tooMany.add(Map.of("type", "decision", "content", "bundled row " + i));
        }
        EntriesOpException big = assertThrows(EntriesOpException.class, () -> w.ops().call("entries.commit_bundle",
                Map.of("workflow_id", Fixture.WORKFLOW, "entries", tooMany), Optional.empty()));
        assertEquals("invalid_args", big.code());
        assertTrue(big.getMessage().contains(String.valueOf(com.mdalog.mcp.ops.EntriesOps.MAX_BUNDLE_ENTRIES)),
                big.getMessage());

        String huge = "x".repeat(com.mdalog.mcp.ops.EntriesOps.MAX_CONTENT_CHARS + 1);
        EntriesOpException longAdd = assertThrows(EntriesOpException.class, () -> w.ops().call("entries.add",
                Map.of("workflow_id", Fixture.WORKFLOW, "type", "decision", "content", huge), Optional.empty()));
        assertEquals("invalid_args", longAdd.code());
        EntriesOpException longBundle = assertThrows(EntriesOpException.class, () -> w.ops().call("entries.commit_bundle",
                Map.of("workflow_id", Fixture.WORKFLOW, "entries", List.of(
                        Map.of("type", "decision", "content", huge))), Optional.empty()));
        assertEquals("invalid_args", longBundle.code());
        assertFalse(Files.exists(repo.resolve("docs/entry-identity/" + Fixture.WORKFLOW + ".jsonl")),
                "a rejected bundle writes nothing at all");
    }
}
