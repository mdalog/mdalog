package com.mdalog.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** The write queue and its monotonic id counter. */
class WriteQueueTest {

    @Test
    @Timeout(30)
    void writesRunOneAtATime() throws Exception {
        WriteQueue queue = new WriteQueue();
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        List<Integer> order = new CopyOnWriteArrayList<>();
        int writers = 8;
        CountDownLatch done = new CountDownLatch(writers);
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        try {
            for (int i = 0; i < writers; i++) {
                int n = i;
                pool.execute(() -> {
                    queue.run(() -> {
                        maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
                        try {
                            Thread.sleep(5);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        order.add(n);
                        inFlight.decrementAndGet();
                        return n;
                    });
                    done.countDown();
                });
            }
            assertTrue(done.await(20, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, maxInFlight.get(), "the critical section admits one writer at a time");
        assertEquals(writers, order.size());
        assertEquals(writers, order.stream().distinct().count(), "every writer ran exactly once");
    }

    /**
     * Concurrent {@code entries.add} calls through the op surface: every writer gets its own id and
     * every row reaches the shard.
     */
    @Test
    @Timeout(180)
    void concurrentAddsMintDistinctIdsAndLoseNoRow(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        int writers = 6;
        List<String> ids = new CopyOnWriteArrayList<>();
        List<String> failures = new CopyOnWriteArrayList<>();
        CountDownLatch go = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(writers);
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        try {
            for (int i = 0; i < writers; i++) {
                int n = i;
                pool.execute(() -> {
                    try {
                        go.await();
                        Object r = w.ops().call("entries.add", Map.of("type", "decision",
                                "content", "Concurrent write " + n, "section", "S1",
                                "workflow_id", Fixture.WORKFLOW), Optional.empty());
                        ids.add(String.valueOf(((Map<?, ?>) r).get("id")));
                    } catch (RuntimeException | InterruptedException e) {
                        failures.add(e.toString());
                    } finally {
                        done.countDown();
                    }
                });
            }
            go.countDown();
            assertTrue(done.await(150, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(List.of(), failures);
        assertEquals(writers, ids.size());
        assertEquals(writers, ids.stream().distinct().count(), "no two writers minted the same id");
        String shard = Files.readString(repo.resolve("docs/log/" + Fixture.WORKFLOW + ".md"));
        for (String id : ids) {
            assertTrue(shard.contains("| " + id + " |"), id + " is missing from the shard");
        }
        for (int n = 0; n < writers; n++) {
            assertTrue(shard.contains("Concurrent write " + n), "row " + n + " was lost");
        }
    }

    @Test
    void aFailedWriteDoesNotPoisonTheQueue() {
        WriteQueue queue = new WriteQueue();
        assertThrows(IllegalStateException.class, () -> queue.run(() -> {
            throw new IllegalStateException("boom");
        }));
        assertEquals("fine", queue.run(() -> "fine"));
    }

    @Test
    void theCounterRefusesAnIdThatWouldCollide() {
        WriteQueue queue = new WriteQueue();
        queue.advance("D-12");
        queue.advance("PD-D-3");
        assertEquals(12, queue.lastCommitted("D"));
        assertEquals(3, queue.lastCommitted("PD-D"));
        WriteQueue.IdMonotonicityException e =
                assertThrows(WriteQueue.IdMonotonicityException.class, () -> queue.advance("D-12"));
        assertTrue(e.getMessage().contains("not strictly monotonic"), e.getMessage());
        // A content-address carries no number, so it never moves a counter.
        queue.advance("entry_3588998fc3ed");
        assertEquals(12, queue.lastCommitted("D"));
    }
}
