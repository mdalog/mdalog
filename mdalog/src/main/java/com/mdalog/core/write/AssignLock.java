package com.mdalog.core.write;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The entry-assign mutex: a {@code mkdir} of {@code <coordDir>/.entry-assign.lock}, held from the
 * pre-checks through the emit. Retried every 500 ms; a lock older than the TTL (60 s by default)
 * is reaped as stale. The coord dir is {@code <git common dir>/mdalog}, so all worktrees of a repo
 * share one lock, or {@code docs/} outside a git checkout.
 *
 * <p>Environment overrides: {@code ENTRY_ASSIGN_LOCK_TTL_S} and {@code ENTRY_ASSIGN_LOCK_RETRIES}.
 */
public final class AssignLock implements AutoCloseable {

    public static final String NAME = ".entry-assign.lock";
    public static final long DEFAULT_TTL_S = 60;
    public static final int DEFAULT_RETRIES = 120;
    static final long SLEEP_MS = 500;

    private final Path lockDir;
    private boolean held;

    private AssignLock(Path lockDir) {
        this.lockDir = lockDir;
        this.held = true;
    }

    public Path path() {
        return lockDir;
    }

    /** Acquires {@code <coordDir>/.entry-assign.lock} with the default TTL and retry count (env-overridable). */
    public static AssignLock acquire(Path coordDir) {
        return acquire(coordDir, envLong("ENTRY_ASSIGN_LOCK_TTL_S", DEFAULT_TTL_S),
                (int) envLong("ENTRY_ASSIGN_LOCK_RETRIES", DEFAULT_RETRIES), Clock.systemUTC(), SLEEP_MS);
    }

    /**
     * @throws WriteException exit 3, {@code failed to acquire entry-assign lock}, after {@code retries} sleeps
     */
    public static AssignLock acquire(Path coordDir, long ttlSeconds, int retries, Clock clock, long sleepMs) {
        Path lock = coordDir.resolve(NAME);
        try {
            Files.createDirectories(coordDir);
        } catch (IOException ignored) {
            // creating the coord dir is best effort; the lock's own mkdir below decides
        }
        int attempt = 0;
        while (attempt < retries) {
            if (tryMkdir(lock)) {
                return new AssignLock(lock);
            }
            if (Files.isDirectory(lock)) {
                long mtime = mtimeSeconds(lock);
                long age = clock.millis() / 1000 - mtime;
                if (age > ttlSeconds) {
                    if (reap(lock)) {
                        continue; // a reaped (or already-gone) lock is a free retry
                    }
                    // A stale lock that cannot be removed still counts as an attempt, so retries stay bounded.
                }
            }
            try {
                Thread.sleep(sleepMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            attempt++;
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("path", lock.toString());
        details.put("ttl_s", ttlSeconds);
        throw WriteException.infra("failed to acquire entry-assign lock", details);
    }

    /** Removes the lock dir; true when it is gone afterwards, whoever removed it. */
    private static boolean reap(Path lock) {
        try {
            Files.deleteIfExists(lock); // rmdir: only an empty dir goes
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean tryMkdir(Path lock) {
        try {
            Files.createDirectory(lock);
            return true;
        } catch (FileAlreadyExistsException e) {
            return false;
        } catch (IOException e) {
            return false;
        }
    }

    private static long mtimeSeconds(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis() / 1000;
        } catch (IOException e) {
            return 0;
        }
    }

    private static long envLong(String name, long dflt) {
        String v = System.getenv(name);
        if (v == null || v.isEmpty()) {
            return dflt;
        }
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            return dflt;
        }
    }

    @Override
    public void close() {
        if (held) {
            held = false;
            try {
                Files.deleteIfExists(lockDir);
            } catch (IOException ignored) {
                // a lock that cannot be removed is left to the stale-lock reaper
            }
        }
    }
}
