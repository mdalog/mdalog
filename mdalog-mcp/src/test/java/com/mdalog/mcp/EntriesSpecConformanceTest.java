package com.mdalog.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mdalog.mcp.contract.EntriesContract;
import com.mdalog.mcp.ops.EntriesOps;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Checks every {@code entries.*} op against {@code entries-api-spec.json}: the op is served, its
 * version and {@code idempotencyMs} match, a representative request validates against the argument
 * schema, and its result satisfies the result schema.
 */
class EntriesSpecConformanceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The contract restated here, so an edit to the spec file is caught too. */
    private static final Map<String, int[]> DECLARED = Map.of(
            // op -> { version, idempotencyMs }
            "entries.query", new int[]{1, 0},
            "entries.fold", new int[]{1, 0},
            "entries.occurrences", new int[]{1, 0},
            "entries.referenced_in", new int[]{1, 0},
            "entries.add", new int[]{1, 600_000},
            "entries.commit_bundle", new int[]{1, 600_000},
            "entries.ask", new int[]{1, 0});

    private static final Map<String, List<String>> PUBLISHES = Map.of(
            "entries.query", List.of(),
            "entries.fold", List.of(),
            "entries.occurrences", List.of(),
            "entries.referenced_in", List.of(),
            "entries.add", List.of("entries/graph"),
            "entries.commit_bundle", List.of("entries/graph"),
            "entries.ask", List.of());

    /** One representative request per op. */
    private static Map<String, Map<String, Object>> requests() {
        Map<String, Map<String, Object>> r = new LinkedHashMap<>();
        r.put("entries.query", Map.of("subcommand", "by-id", "id", "D-01"));
        r.put("entries.fold", Map.of("root", "D-03", "depth", 1));
        r.put("entries.occurrences", Map.of("id", "D-01"));
        r.put("entries.referenced_in", Map.of("paths", List.of("docs/log.md")));
        r.put("entries.add", Map.of("workflow_id", Fixture.WORKFLOW, "type", "decision",
                "content", "A conformance decision", "section", "S1",
                "relationships", List.of(Map.of("type", "references", "target", "D-01"))));
        r.put("entries.commit_bundle", Map.of("workflow_id", Fixture.WORKFLOW,
                "entries", List.of(Map.of("type", "finding", "content", "A conformance finding",
                        "relationships", List.of(Map.of("type", "references", "target", "D-01"))))));
        // entries.ask is a two-step handoff; its round trip is a separate test.
        r.put("entries.ask", Map.of("workflow_id", Fixture.WORKFLOW, "entry_id", "D-03",
                "question", "What is this decision about?"));
        return r;
    }

    @Test
    void everyContractOpExistsWithItsDeclaredVersionAndIdempotency(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        EntriesContract contract = EntriesContract.pinned();

        assertEquals(DECLARED.keySet(), contract.ops().keySet(), "exactly the seven entries.* ops");
        assertTrue(w.ops().opNames().containsAll(DECLARED.keySet()), "every contract op is served");
        assertTrue(w.ops().opNames().contains(EntriesOps.ASK_COMPLETE), "the internal completion op is served");

        for (Map.Entry<String, int[]> e : DECLARED.entrySet()) {
            String op = e.getKey();
            EntriesContract.Op declared = contract.op(op);
            assertEquals(e.getValue()[0], declared.version(), op + " version");
            assertEquals(e.getValue()[1], declared.idempotencyMs(), op + " idempotencyMs");
            assertEquals(PUBLISHES.get(op), declared.publishes(), op + " publishes");
            assertEquals(e.getValue()[0], w.ops().version(op), op + ": the server publishes the declared version");
            assertEquals(e.getValue()[1], w.ops().idempotencyMs(op), op + ": the server uses the declared window");
            assertNotNull(declared.argsSchema(), op + " has an argument schema");
            assertNotNull(declared.resultSchema(), op + " has a result schema");
        }
    }

    @Test
    void everyRepresentativeRequestValidatesAndProducesAValidResult(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        EntriesContract contract = EntriesContract.pinned();

        for (Map.Entry<String, Map<String, Object>> e : requests().entrySet()) {
            String op = e.getKey();
            JsonNode args = MAPPER.valueToTree(e.getValue());
            assertEquals(List.of(), contract.validateArgs(op, args), op + ": the representative request validates");
            if ("entries.ask".equals(op)) {
                continue; // driven as a round trip below
            }
            Object result = w.ops().call(op, e.getValue(), Optional.empty());
            assertEquals(List.of(), contract.validateResult(op, MAPPER.valueToTree(result)),
                    op + ": the result satisfies the declared result schema");
        }
    }

    @Test
    void theAskRoundTripProducesAResultThatSatisfiesTheDeclaredSchema(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        EntriesContract contract = EntriesContract.pinned();
        java.util.concurrent.CompletableFuture<Object> asked = java.util.concurrent.CompletableFuture.supplyAsync(
                () -> w.ops().call("entries.ask", requests().get("entries.ask"), Optional.empty()));
        for (int i = 0; i < 200 && w.asked().isEmpty(); i++) {
            Thread.sleep(25);
        }
        assertEquals(1, w.asked().size());
        w.ops().call(EntriesOps.ASK_COMPLETE, Map.of(
                "request_id", w.asked().get(0).get("request_id"),
                "answer", Map.of("answer", "It is the table-cell decision D-03.", "citations", List.of("D-03"),
                        "bandLabel", "typed edges + reverse refs", "empty", false)), Optional.empty());
        Object answer = asked.get(20, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(List.of(), contract.validateResult("entries.ask", MAPPER.valueToTree(answer)));
    }
}
