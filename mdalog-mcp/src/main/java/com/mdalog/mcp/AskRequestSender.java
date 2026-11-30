package com.mdalog.mcp;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Park, release and timeout for the two-step {@code entries.ask} handoff. {@link #request} blocks
 * until the host agent calls {@code entries.ask.complete} with the matching {@code request_id}, or
 * the window closes with {@code agent_unavailable}. The request is parked before the notification
 * goes out, so an instant completion is not lost.
 *
 * <p>Each parked ask holds a Tomcat worker thread, so admission is capped
 * ({@code mdalog.mcp.ask-max-concurrent}, passed per call). A request past the cap is refused at
 * once with {@code agent_unavailable}.
 */
public class AskRequestSender {

    public static final long DEFAULT_TIMEOUT_MS = 60_000;

    /** Default cap on parked asks. Each holds a servlet thread, and an agent answers in seconds. */
    public static final int DEFAULT_MAX_CONCURRENT = 8;

    /** The request was not answered inside its window, or was not admitted. */
    public static class AgentUnavailableException extends RuntimeException {
        public AgentUnavailableException() {
            this("no agent answered the question within the timeout");
        }

        public AgentUnavailableException(String message) {
            super(message);
        }
    }

    private record Pending(CountDownLatch latch, AtomicReference<Object> payload) {
    }

    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    /** Permits in flight; also bounds the size of {@code pending}. */
    private final AtomicInteger admitted = new AtomicInteger();
    private final Consumer<Map<String, Object>> emitter;

    /** @param emitter broadcasts the grounding pack to every connected session */
    public AskRequestSender(Consumer<Map<String, Object>> emitter) {
        this.emitter = emitter;
    }

    /** Broadcast and block, with the default admission cap. */
    public Object request(Map<String, Object> pack, long timeoutMs) {
        return request(pack, timeoutMs, DEFAULT_MAX_CONCURRENT);
    }

    /**
     * Broadcast the pack and block until completion or timeout.
     *
     * @param maxConcurrent the most asks that may be parked at once; a request past it is refused
     *                      without parking or emitting
     * @throws AgentUnavailableException when the cap is reached, or when no agent answered inside
     *                                   {@code timeoutMs}
     */
    public Object request(Map<String, Object> pack, long timeoutMs, int maxConcurrent) {
        int cap = Math.max(1, maxConcurrent);
        if (!admit(cap)) {
            throw new AgentUnavailableException("too many entries.ask handoffs are already parked ("
                    + cap + "); no agent thread is free to take this question");
        }
        String requestId = (String) pack.get("request_id");
        Pending entry = new Pending(new CountDownLatch(1), new AtomicReference<>());
        try {
            pending.put(requestId, entry);
            try {
                emitter.accept(pack);
            } catch (RuntimeException e) {
                // Another session may still complete; otherwise the window closes.
            }
            try {
                if (!entry.latch().await(timeoutMs, TimeUnit.MILLISECONDS)) {
                    throw new AgentUnavailableException();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AgentUnavailableException();
            }
            return entry.payload().get();
        } finally {
            // Remove on every exit so the map never outgrows the permits in flight.
            pending.remove(requestId);
            admitted.decrementAndGet();
        }
    }

    /** Takes a permit if fewer than {@code cap} are in flight. */
    private boolean admit(int cap) {
        while (true) {
            int current = admitted.get();
            if (current >= cap) {
                return false;
            }
            if (admitted.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }

    /** Release the parked request. Unknown ids are ignored. */
    public void complete(String requestId, Object payload) {
        Pending entry = pending.get(requestId);
        if (entry == null) {
            return;
        }
        entry.payload().set(payload);
        entry.latch().countDown();
    }

    /** Number of parked requests; never exceeds the admission cap. */
    public int parked() {
        return pending.size();
    }
}
