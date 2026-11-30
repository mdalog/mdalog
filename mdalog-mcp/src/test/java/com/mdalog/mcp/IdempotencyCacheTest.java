package com.mdalog.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** The bounded TTL replay cache. */
class IdempotencyCacheTest {

    @Test
    void aZeroTtlDisablesCachingEntirely() {
        IdempotencyCache cache = new IdempotencyCache();
        cache.put("r1", Map.of("id", "D-1"), 0);
        assertEquals(Optional.empty(), cache.get("r1"));
        assertEquals(0, cache.size());
    }

    @Test
    void anEntryExpiresWithItsWindow() {
        AtomicLong now = new AtomicLong(1_000);
        IdempotencyCache cache = new IdempotencyCache(10, now::get);
        cache.put("r1", Map.of("id", "D-1"), 600_000);
        assertTrue(cache.get("r1").isPresent());
        now.set(1_000 + 600_000);
        assertEquals(Optional.empty(), cache.get("r1"), "expired at the boundary");
        assertEquals(0, cache.size());
    }

    @Test
    void insertionOrderEvictionBoundsTheCache() {
        IdempotencyCache cache = new IdempotencyCache(3, () -> 0L);
        for (int i = 0; i < 5; i++) {
            cache.put("r" + i, Map.of("n", i), 600_000);
        }
        assertEquals(3, cache.size());
        assertEquals(Optional.empty(), cache.get("r0"), "the oldest entry was evicted");
        assertTrue(cache.get("r4").isPresent());
    }
}
