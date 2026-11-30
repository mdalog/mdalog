package com.mdalog.mcp;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The in-process write queue. Every {@code entries.add} and {@code entries.commit_bundle} runs in
 * this critical section, and the id counter advances inside it, so concurrent writes cannot race
 * the scan-mint-append window. The write path's {@code AssignLock} covers other processes.
 *
 * <p>FIFO comes from a fair {@link ReentrantLock}; a failing task does not poison the queue.
 */
public class WriteQueue {

    /** Splits "D-99" / "PD-D-12" into prefix and number. A content-address has neither. */
    private static final Pattern ID = Pattern.compile("^([A-Z]+(?:-[A-Z]+)*)-(\\d+)$");

    /** Thrown when a committed id does not strictly increase its prefix's counter. */
    public static class IdMonotonicityException extends RuntimeException {
        public IdMonotonicityException(String id, String prefix, int lastSeen) {
            super("entry id " + id + " is not strictly monotonic: prefix " + prefix + " already reached "
                    + prefix + "-" + lastSeen + ". Refusing a would-be id collision (the write itself "
                    + "committed on disk; inspect the shard before retrying).");
        }
    }

    private final ReentrantLock lock = new ReentrantLock(true);
    private final Map<String, Integer> counters = new ConcurrentHashMap<>();

    public <T> T run(Supplier<T> task) {
        lock.lock();
        try {
            return task.get();
        } finally {
            lock.unlock();
        }
    }

    /** Advance the counter from a committed id; must be called inside {@link #run}. */
    public void advance(String id) {
        Matcher m = ID.matcher(id);
        if (!m.matches()) {
            // A content-address carries no number: the write layer validates its shape separately.
            return;
        }
        String prefix = m.group(1);
        int n = Integer.parseInt(m.group(2));
        int last = counters.getOrDefault(prefix, 0);
        if (n <= last) {
            throw new IdMonotonicityException(id, prefix, last);
        }
        counters.put(prefix, n);
    }

    /** Last committed number for a prefix (0 when none seen). Diagnostic. */
    public int lastCommitted(String prefix) {
        return counters.getOrDefault(prefix, 0);
    }
}
