package com.mdalog.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.mcp.ops.EntriesOpException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The two-step handoff: {@code entries.ask} blocks, {@code entries.ask.complete} releases it, no
 * answer in time is {@code agent_unavailable}, and an ungrounded citation is refused.
 */
class AskHandoffTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    private static Map<String, Object> askArgs(String entryId) {
        return Map.of("workflow_id", Fixture.WORKFLOW, "entry_id", entryId, "question", "Why this decision?");
    }

    @Test
    @Timeout(30)
    void askBlocksUntilTheAgentCompletesIt(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        CompletableFuture<Object> asked = CompletableFuture.supplyAsync(
                () -> w.ops().call("entries.ask", askArgs("D-03"), Optional.empty()));

        // The pack is broadcast before the block; it names the entry and every citable neighbour.
        Map<String, Object> pack = waitForPack(w);
        assertEquals("D-03", pack.get("entry_id"));
        assertEquals("sdlc", pack.get("graph"));
        assertTrue(String.valueOf(pack.get("request_id")).startsWith("ask_"));
        assertEquals("D-03", map(pack.get("entry")).get("id"));
        assertTrue(((List<?>) pack.get("context")).stream()
                .anyMatch(row -> "D-05".equals(map(row).get("id"))), String.valueOf(pack.get("context")));

        Object ack = w.ops().call("entries.ask.complete", Map.of(
                "request_id", pack.get("request_id"),
                "answer", Map.of("answer", "Because D-05 supports it.", "citations", List.of("D-03", "D-05"),
                        "bandLabel", "typed edges + reverse refs")), Optional.empty());
        assertEquals(Map.of("ok", true), ack);

        Map<String, Object> answer = map(asked.get(20, TimeUnit.SECONDS));
        assertEquals("Because D-05 supports it.", answer.get("answer"));
        assertEquals(List.of("D-03", "D-05"), answer.get("citations"));
        assertEquals(0, w.askSender().parked(), "the parked request was released");
    }

    @Test
    @Timeout(30)
    void askTimesOutAsAgentUnavailableRatherThanInventingAnAnswer(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        w.properties().setAskTimeoutMs(150);
        EntriesOpException e = assertThrows(EntriesOpException.class,
                () -> w.ops().call("entries.ask", askArgs("D-03"), Optional.empty()));
        assertEquals("agent_unavailable", e.code());
        assertEquals(1, w.asked().size(), "the pack was broadcast before the window closed");
        assertEquals(0, w.askSender().parked());
    }

    @Test
    @Timeout(30)
    void askRefusesACitationThePackNeverContained(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        CompletableFuture<Object> asked = CompletableFuture.supplyAsync(
                () -> w.ops().call("entries.ask", askArgs("D-03"), Optional.empty()));
        Map<String, Object> pack = waitForPack(w);
        w.ops().call("entries.ask.complete", Map.of(
                "request_id", pack.get("request_id"),
                "answer", Map.of("answer", "Grounded in nothing.", "citations", List.of("D-02"))), Optional.empty());
        ExecutionException wrapped = assertThrows(ExecutionException.class, () -> asked.get(20, TimeUnit.SECONDS));
        EntriesOpException e = (EntriesOpException) wrapped.getCause();
        assertEquals("ask_invalid", e.code());
        assertEquals(List.of("D-02"), e.details().get("ungrounded"));
    }

    @Test
    @Timeout(30)
    void askIsHonestAboutAMissingEntry(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        EntriesOpException e = assertThrows(EntriesOpException.class,
                () -> w.ops().call("entries.ask", askArgs("D-4242"), Optional.empty()));
        assertEquals("entry_not_found", e.code());
        assertEquals(0, w.asked().size(), "nothing is broadcast for an entry that does not exist");
    }

    @Test
    void askCompleteShapeChecksTheAnswerAtTheWire(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        EntriesOpException e = assertThrows(EntriesOpException.class, () -> w.ops().call("entries.ask.complete",
                Map.of("request_id", "ask_nobody", "answer", Map.of("answer", "no citations field")), Optional.empty()));
        assertEquals("invalid_args", e.code());
        // An unknown request id is ignored: nothing is parked under it.
        assertEquals(Map.of("ok", true), w.ops().call("entries.ask.complete", Map.of(
                "request_id", "ask_nobody",
                "answer", Map.of("answer", "late", "citations", List.of())), Optional.empty()));
    }

    @Test
    @Timeout(30)
    void thePackIsBandedByHowEachNeighbourWasReachedAndCarriesTheRelation(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        CompletableFuture<Object> asked = CompletableFuture.supplyAsync(
                () -> w.ops().call("entries.ask", askArgs("D-06"), Optional.empty()));
        Map<String, Object> pack = waitForPack(w);
        List<?> context = (List<?>) pack.get("context");

        // Typed edges authored on the entry are banded typed-edge, with their edge type as rel.
        assertEquals(Map.of("id", "D-01", "band", "typed-edge", "rel", "derived-from"), row(context, "D-01"));
        assertEquals(Map.of("id", "D-04", "band", "typed-edge", "rel", "contradicts"), row(context, "D-04"));

        w.ops().call("entries.ask.complete", Map.of("request_id", pack.get("request_id"),
                "answer", Map.of("answer", "D-06 builds on D-01.", "citations", List.of("D-01"))), Optional.empty());
        asked.get(20, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(30)
    void aReverseNeighbourIsBandedReverseAndTheDanglingTargetIsNot(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        CompletableFuture<Object> asked = CompletableFuture.supplyAsync(
                () -> w.ops().call("entries.ask", askArgs("D-03"), Optional.empty()));
        Map<String, Object> pack = waitForPack(w);
        List<?> context = (List<?>) pack.get("context");
        // D-05 points at D-03 (@supports), so it is reached in reverse.
        assertEquals(Map.of("id", "D-05", "band", "reverse-edge", "rel", "relates-to"), row(context, "D-05"));

        // The pack carries only five fields of the entry, since it goes to every session.
        assertEquals(List.of("id", "type", "status", "content", "relationships"),
                List.copyOf(map(pack.get("entry")).keySet()));
        assertEquals("D-03", map(pack.get("entry")).get("id"));

        w.ops().call("entries.ask.complete", Map.of("request_id", pack.get("request_id"),
                "answer", Map.of("answer", "D-05 supports it.", "citations", List.of("D-05"))), Optional.empty());
        asked.get(20, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(30)
    void aDanglingTypedTargetIsStillATypedEdge(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        CompletableFuture<Object> asked = CompletableFuture.supplyAsync(
                () -> w.ops().call("entries.ask", askArgs("D-08"), Optional.empty()));
        Map<String, Object> pack = waitForPack(w);
        // PD-D-06 is not in the sdlc index, but it was reached along a typed edge on D-08.
        assertEquals(Map.of("id", "PD-D-06", "band", "typed-edge", "rel", "references"),
                row((List<?>) pack.get("context"), "PD-D-06"));
        w.ops().call("entries.ask.complete", Map.of("request_id", pack.get("request_id"),
                "answer", Map.of("answer", "It realizes a PDLC decision.", "citations", List.of("PD-D-06"))),
                Optional.empty());
        asked.get(20, TimeUnit.SECONDS);
    }

    @Test
    @Timeout(30)
    void askGroundsInTheGraphItWasAskedForRatherThanTheDefaultOne(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        // The fixture has no pdlc index, so the call is entry_not_found instead of grounding in sdlc.
        EntriesOpException e = assertThrows(EntriesOpException.class, () -> w.ops().call("entries.ask",
                Map.of("workflow_id", Fixture.WORKFLOW, "graph", "pdlc", "entry_id", "PD-D-06",
                        "question", "Why?"), Optional.empty()));
        assertEquals("entry_not_found", e.code());
        assertTrue(e.getMessage().contains("pdlc"), e.getMessage());
        assertEquals(0, w.asked().size(), "nothing is broadcast for a graph that cannot ground it");
    }

    @Test
    @Timeout(60)
    void concurrentAsksPastTheCapAreRefusedRatherThanPinningEveryServletThread(@TempDir Path tmp) throws Exception {
        Fixture.Wiring w = Fixture.wiring(Fixture.repo(tmp));
        w.properties().setAskMaxConcurrent(1);
        w.properties().setAskTimeoutMs(3_000);
        int callers = 5;
        CountDownLatch go = new CountDownLatch(1);
        List<CompletableFuture<String>> calls = new java.util.ArrayList<>();
        for (int i = 0; i < callers; i++) {
            calls.add(CompletableFuture.supplyAsync(() -> {
                try {
                    go.await();
                    w.ops().call("entries.ask", askArgs("D-03"), Optional.empty());
                    return "answered";
                } catch (EntriesOpException e) {
                    return e.code() + ": " + e.getMessage();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return "interrupted";
                }
            }));
        }
        go.countDown();
        List<String> outcomes = new java.util.ArrayList<>();
        for (CompletableFuture<String> call : calls) {
            outcomes.add(call.get(40, TimeUnit.SECONDS));
        }
        assertTrue(outcomes.stream().allMatch(o -> o.startsWith("agent_unavailable")), String.valueOf(outcomes));
        long refused = outcomes.stream().filter(o -> o.contains("already parked")).count();
        assertEquals(callers - 1, refused, String.valueOf(outcomes));
        assertEquals(1, w.asked().size(), "only the admitted ask ever broadcast a pack");
        assertEquals(0, w.askSender().parked(), "and the parking map is empty once the window closed");
    }

    private static Map<String, Object> row(List<?> context, String id) {
        return context.stream().map(AskHandoffTest::map).filter(r -> id.equals(r.get("id"))).findFirst()
                .orElseThrow(() -> new AssertionError("no context row for " + id + " in " + context));
    }

    private static Map<String, Object> waitForPack(Fixture.Wiring w) throws InterruptedException {
        for (int i = 0; i < 200 && w.asked().isEmpty(); i++) {
            Thread.sleep(25);
        }
        assertEquals(1, w.asked().size(), "the grounding pack was broadcast");
        return w.asked().get(0);
    }
}
