package com.mdalog.core.write;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AssignLockTest {

    private static final Clock NOW = Clock.fixed(Instant.parse("2026-09-10T12:00:00Z"), ZoneOffset.UTC);

    @Test
    void acquireIsAMkdirAndCloseRemovesIt(@TempDir Path tmp) {
        Path coord = tmp.resolve(".git/mdalog");
        try (AssignLock lock = AssignLock.acquire(coord, 60, 1, NOW, 1)) {
            assertEquals(coord.resolve(".entry-assign.lock"), lock.path());
            assertTrue(Files.isDirectory(lock.path()));
        }
        assertFalse(Files.exists(coord.resolve(".entry-assign.lock")));
    }

    @Test
    void aFreshLockHeldByAnotherWriterFailsWithExitThree(@TempDir Path tmp) throws Exception {
        Path lock = tmp.resolve(".entry-assign.lock");
        Files.createDirectory(lock);
        Files.setLastModifiedTime(lock, FileTime.from(NOW.instant()));
        WriteException e = assertThrows(WriteException.class, () -> AssignLock.acquire(tmp, 60, 2, NOW, 1));
        assertEquals(3, e.exitCode());
        assertEquals("{\"error\":\"failed to acquire entry-assign lock\",\"details\":{\"path\":" + q(lock) + ",\"ttl_s\":60}}",
                e.stderrLines().get(0));
        assertTrue(Files.isDirectory(lock), "the other writer's lock is left alone");
    }

    @Test
    void aStaleLockIsReaped(@TempDir Path tmp) throws Exception {
        Path lock = tmp.resolve(".entry-assign.lock");
        Files.createDirectory(lock);
        Files.setLastModifiedTime(lock, FileTime.from(NOW.instant().minusSeconds(61)));
        try (AssignLock held = AssignLock.acquire(tmp, 60, 1, NOW, 1)) {
            assertTrue(Files.isDirectory(held.path()));
        }
        assertFalse(Files.exists(lock));
    }

    /** A stale lock that cannot be removed counts its attempts and gives up with exit 3 instead of spinning. */
    @Test
    void aStaleLockThatCannotBeReapedCountsTheAttemptsInsteadOfSpinning(@TempDir Path tmp) throws Exception {
        Path lock = tmp.resolve(".entry-assign.lock");
        Files.createDirectories(lock.resolve("not-empty"));
        Files.setLastModifiedTime(lock, FileTime.from(NOW.instant().minusSeconds(61)));
        WriteException e = assertThrows(WriteException.class, () -> AssignLock.acquire(tmp, 60, 3, NOW, 1));
        assertEquals(3, e.exitCode());
        assertTrue(Files.isDirectory(lock.resolve("not-empty")), "nothing of the other writer's is touched");
    }

    private static String q(Path p) {
        return "\"" + p.toString().replace("\\", "\\\\") + "\"";
    }
}
