package com.mdalog.mcp;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * A bounded, insertion-ordered TTL cache keyed on {@code request_id}. The TTL is the op's
 * {@code idempotencyMs} from the contract; zero disables caching, so reads are never cached and a
 * write ({@code entries.add}, {@code entries.commit_bundle}: 600000 ms) runs once per request id
 * while its entry is live.
 */
public class IdempotencyCache {

    public static final int MAX_ENTRIES = 5000;

    private record Entry(Object result, long expiresAt) {
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final int maxEntries;
    private final LongSupplier now;

    public IdempotencyCache() {
        this(MAX_ENTRIES, System::currentTimeMillis);
    }

    public IdempotencyCache(int maxEntries, LongSupplier now) {
        this.maxEntries = maxEntries;
        this.now = now;
    }

    /** The cached result, or empty on miss or expiry. */
    public synchronized Optional<Object> get(String requestId) {
        Entry hit = entries.get(requestId);
        if (hit == null) {
            return Optional.empty();
        }
        if (hit.expiresAt() <= now.getAsLong()) {
            entries.remove(requestId);
            return Optional.empty();
        }
        return Optional.of(hit.result());
    }

    /** Store a result for replay. A ttl of 0 or less is a no-op. */
    public synchronized void put(String requestId, Object result, long ttlMs) {
        if (ttlMs <= 0) {
            return;
        }
        entries.remove(requestId);
        if (entries.size() >= maxEntries) {
            String oldest = entries.keySet().iterator().next();
            entries.remove(oldest);
        }
        entries.put(requestId, new Entry(result, now.getAsLong() + ttlMs));
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized void clear() {
        entries.clear();
    }
}
