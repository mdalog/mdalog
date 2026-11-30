package com.mdalog.core.write;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.io.MemorySink;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** The ULID encoding, checked against a known id and the timestamp of the event carrying it. */
class UlidsTest {

    @Test
    void timestampPrefixDecodesToTheEventsMillis() {
        // A genesis event line:
        // {"id":"01M23SBTSBYGTJN2WEEPWFP6GV","ts":"2026-09-09T19:12:24.377Z",...}
        // The id's clock reading precedes the event's `ts`: the id is 14 ms older.
        long millis = Instant.parse("2026-09-09T19:12:24.363Z").toEpochMilli();
        assertEquals("01M23SBTSB", Ulids.encodeUint(millis, 10));
        assertEquals(millis, Ulids.decode("01M23SBTSB"));
        assertEquals(14, Instant.parse("2026-09-09T19:12:24.377Z").toEpochMilli()
                - Ulids.decode("01M23SBTSBYGTJN2WEEPWFP6GV".substring(0, 10)), "the real genesis id decodes 14 ms before its ts");
        assertEquals("00000000000000000000000000", Ulids.encode(0, new byte[10]));
        assertEquals("7ZZZZZZZZZZZZZZZZZZZZZZZZZ", Ulids.encode((1L << 48) - 1, new byte[] {
            -1, -1, -1, -1, -1, -1, -1, -1, -1, -1}));
    }

    @Test
    void freshUlidsAreCrockfordAndTwentySixLong() {
        Ulids u = Ulids.system();
        String a = u.next();
        assertTrue(Ulids.isUlid(a), a);
        assertFalse(Ulids.isUlid("01M23SBTSBYGTJN2WEEPWFP6G"));
        assertFalse(Ulids.isUlid("01M23SBTSBYGTJN2WEEPWFP6GI"), "I is not Crockford");
    }

    @Test
    void monotonicAgainstTheStateFileByBumpingTheSuffix() {
        MemorySink sink = new MemorySink();
        Clock fixed = Clock.fixed(Instant.parse("2026-09-09T19:12:24.377Z"), ZoneOffset.UTC);
        Ulids u = new Ulids(fixed, new Random(42));
        String first = u.next(sink, "wf/last_ulid.txt");
        assertEquals(first, sink.files.get("wf/last_ulid.txt"), "written without a trailing newline");
        // A lower random suffix in the same millisecond would sort before `first`: the stored one is bumped instead.
        Ulids low = new Ulids(fixed, new Random() {
            @Override
            public void nextBytes(byte[] bytes) {
                java.util.Arrays.fill(bytes, (byte) 0);
            }
        });
        String second = low.next(sink, "wf/last_ulid.txt");
        assertTrue(second.compareTo(first) > 0, second + " > " + first);
        assertEquals(first.substring(0, 10), second.substring(0, 10), "same millisecond");
        assertEquals(Ulids.increment(first), second);
    }

    @Test
    void suffixOverflowCarriesIntoTheTimestamp() {
        assertEquals("01M23SBTSC0000000000000000", Ulids.increment("01M23SBTSBZZZZZZZZZZZZZZZZ"));
        assertEquals("01M23SBTSB000000000000000Z", Ulids.increment("01M23SBTSB000000000000000Y"));
    }
}
