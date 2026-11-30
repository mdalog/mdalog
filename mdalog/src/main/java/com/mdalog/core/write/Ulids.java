package com.mdalog.core.write;

import com.mdalog.core.io.Sink;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Optional;
import java.util.Random;

/**
 * ULID minting: 26 Crockford base32 characters, ten of millisecond timestamp and sixteen of
 * randomness. Monotonic per workflow through {@code <workflowDir>/last_ulid.txt}: when a fresh ULID
 * would not sort after the stored one, the stored one's random suffix is incremented instead.
 */
public final class Ulids {

    public static final String CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

    private final Clock clock;
    private final Random random;

    public Ulids(Clock clock, Random random) {
        this.clock = clock;
        this.random = random;
    }

    public static Ulids system() {
        return new Ulids(Clock.systemUTC(), new SecureRandom());
    }

    /** A ULID with no state read or written. */
    public String next() {
        return fresh();
    }

    /** Monotonic against {@code stateFile}; rewrites the file. */
    public String next(Sink sink, String stateFile) {
        String candidate = fresh();
        Optional<String> last = sink.read(stateFile).map(String::strip).filter(s -> s.length() == 26);
        if (last.isPresent() && candidate.compareTo(last.get()) <= 0) {
            candidate = increment(last.get());
        }
        sink.write(stateFile, candidate);
        return candidate;
    }

    private String fresh() {
        byte[] rand = new byte[10];
        random.nextBytes(rand);
        return encode(clock.millis(), rand);
    }

    /** Timestamp (48 bits, 10 chars) + randomness (80 bits, 16 chars). */
    public static String encode(long millis, byte[] rand10) {
        if (rand10.length != 10) {
            throw new IllegalArgumentException("ULID randomness is 10 bytes");
        }
        StringBuilder sb = new StringBuilder(26);
        sb.append(encodeUint(millis, 10));
        long hi = 0;
        long lo = 0;
        for (int i = 0; i < 5; i++) {
            hi = (hi << 8) | (rand10[i] & 0xff);
        }
        for (int i = 5; i < 10; i++) {
            lo = (lo << 8) | (rand10[i] & 0xff);
        }
        sb.append(encodeUint(hi, 8)).append(encodeUint(lo, 8));
        return sb.toString();
    }

    static String encodeUint(long n, int width) {
        char[] out = new char[width];
        for (int i = width - 1; i >= 0; i--) {
            out[i] = CROCKFORD.charAt((int) (n & 31));
            n >>>= 5;
        }
        return new String(out);
    }

    static long decode(String s) {
        long n = 0;
        for (int i = 0; i < s.length(); i++) {
            n = n * 32 + CROCKFORD.indexOf(s.charAt(i));
        }
        return n;
    }

    /** Adds one to the 16 random chars, carrying into the timestamp on overflow. */
    static String increment(String last) {
        char[] suffix = last.substring(10).toCharArray();
        int carry = 1;
        for (int i = suffix.length - 1; i >= 0 && carry > 0; i--) {
            int v = CROCKFORD.indexOf(suffix[i]) + carry;
            carry = v / 32;
            suffix[i] = CROCKFORD.charAt(v % 32);
        }
        String ts = last.substring(0, 10);
        if (carry > 0) {
            ts = encodeUint(decode(ts) + 1, 10);
        }
        return ts + new String(suffix);
    }

    public static boolean isUlid(String s) {
        if (s == null || s.length() != 26) {
            return false;
        }
        for (int i = 0; i < 26; i++) {
            if (CROCKFORD.indexOf(s.charAt(i)) < 0) {
                return false;
            }
        }
        return true;
    }
}
