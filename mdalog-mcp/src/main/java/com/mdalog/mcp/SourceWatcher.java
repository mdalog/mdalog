package com.mdalog.mcp;

import com.mdalog.core.store.GraphStore;
import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Debounced file watching that reloads the {@link GraphStore} when a source changes.
 *
 * <p>{@link WatchService} registers directories, so a source file is watched through its parent.
 * The shard dir is watched whole (depth 1) and picked up when its parent reports it created.
 * {@code FileSink}'s {@code *.tmp.<pid>} files and non-{@code .md} files in the shard dir are
 * ignored. Events inside the debounce window collapse to one reload.
 *
 * <p>A {@link WatchKey} dies with its directory (e.g. a {@code git checkout} that removes
 * {@code docs/log}). A dead key is forgotten, and an idle rescue re-registers any wanted directory
 * that is back on disk and reloads once, since changes made while it was unwatched emitted no event.
 */
public class SourceWatcher implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(SourceWatcher.class);

    /** {@code FileSink}'s copy-tmp sibling: {@code <name>.tmp.<pid>}. */
    static final Pattern COPY_TMP = Pattern.compile("\\.tmp\\.\\d+$");

    /** How often the idle rescue looks for a wanted directory that came back. */
    static final long RESCUE_INTERVAL_MS = 1_000;

    private final GraphStore store;
    private final long debounceMs;
    private final WatchService watchService;
    /** The live registration per directory; a dead key is removed, never kept as "already watched". */
    private final Map<Path, WatchKey> keys = new HashMap<>();
    /** Every directory we want registered, whether or not it exists right now. */
    private final Set<Path> wantedDirs = new LinkedHashSet<>();
    private final Set<Path> watchedFiles = new HashSet<>();
    private final Set<Path> shardDirs = new HashSet<>();
    private final Thread thread;
    private volatile boolean running = true;
    private long lastRescueAt;

    public SourceWatcher(GraphStore store, long debounceMs) throws IOException {
        this.store = store;
        this.debounceMs = debounceMs;
        this.watchService = FileSystems.getDefault().newWatchService();
        List<Path> targets = store.watchTargets();
        Path shardDir = store.repoRoot().resolve(store.graph().shardDir());
        shardDirs.add(shardDir);
        for (Path t : targets) {
            if (t.equals(shardDir)) {
                want(t);
                want(t.getParent());
            } else {
                watchedFiles.add(t);
                want(t.getParent());
            }
        }
        this.thread = new Thread(this::loop, "mdalog-mcp-watcher");
        this.thread.setDaemon(true);
        this.thread.start();
    }

    /** Record a directory as wanted and register it if it is there now. */
    private void want(Path dir) {
        if (dir == null) {
            return;
        }
        wantedDirs.add(dir);
        register(dir);
    }

    /** Registers a wanted directory. True when this call created a new live registration. */
    private boolean register(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) {
            return false;
        }
        WatchKey existing = keys.get(dir);
        if (existing != null && existing.isValid()) {
            return false;
        }
        try {
            keys.put(dir, dir.register(watchService, StandardWatchEventKinds.ENTRY_CREATE,
                    StandardWatchEventKinds.ENTRY_MODIFY, StandardWatchEventKinds.ENTRY_DELETE));
            return true;
        } catch (IOException e) {
            keys.remove(dir);
            log.warn("[entry-store] cannot watch {}: {}", dir, e.toString());
            return false;
        }
    }

    /**
     * The idle rescue: re-register every wanted directory that is on disk and not validly watched.
     * True when something came back, in which case the caller reloads.
     */
    private boolean rescueRegistrations() {
        boolean recovered = false;
        for (Path dir : wantedDirs) {
            WatchKey key = keys.get(dir);
            if (key != null && key.isValid()) {
                continue;
            }
            if (register(dir)) {
                recovered = true;
                log.info("[entry-store] (re-)registered {}", dir);
            }
        }
        return recovered;
    }

    /** The directories with a live registration, for tests. */
    Set<Path> liveWatches() {
        Set<Path> live = new HashSet<>();
        for (Map.Entry<Path, WatchKey> e : keys.entrySet()) {
            if (e.getValue().isValid()) {
                live.add(e.getKey());
            }
        }
        return live;
    }

    /** True when a changed path should trigger a reload. */
    boolean relevant(Path path) {
        String name = path.getFileName().toString();
        if (COPY_TMP.matcher(name).find()) {
            return false;
        }
        Path parent = path.getParent();
        if (parent != null && shardDirs.contains(parent)) {
            return name.endsWith(".md");
        }
        if (shardDirs.contains(path)) {
            return true;
        }
        return watchedFiles.contains(path);
    }

    private void loop() {
        while (running) {
            WatchKey key;
            try {
                key = watchService.poll(200, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (ClosedWatchServiceException e) {
                return;
            }
            if (key == null) {
                if (rescueDue() && rescueRegistrations()) {
                    store.reload();
                }
                continue;
            }
            boolean hit = drain(key);
            // Debounce: keep draining until the window passes with nothing new, then reload once.
            while (running) {
                WatchKey next;
                try {
                    next = watchService.poll(debounceMs, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (ClosedWatchServiceException e) {
                    return;
                }
                if (next == null) {
                    break;
                }
                hit |= drain(next);
            }
            if (hit) {
                store.reload();
            }
        }
    }

    private boolean rescueDue() {
        long now = System.nanoTime() / 1_000_000L;
        if (now - lastRescueAt < RESCUE_INTERVAL_MS) {
            return false;
        }
        lastRescueAt = now;
        return true;
    }

    private boolean drain(WatchKey key) {
        Path dir = (Path) key.watchable();
        boolean hit = drainEvents(dir, key.pollEvents());
        if (!key.reset()) {
            // The directory is gone (or otherwise unwatchable): forget it so the rescue, or a
            // create event from its parent, can register it again when it comes back.
            keys.remove(dir);
            log.info("[entry-store] watch on {} became invalid; awaiting its return", dir);
        }
        return hit;
    }

    /** The event loop's body without the key, package-visible so a test can pass OVERFLOW. */
    boolean drainEvents(Path dir, List<WatchEvent<?>> events) {
        boolean hit = false;
        for (WatchEvent<?> event : events) {
            if (event.kind() == StandardWatchEventKinds.OVERFLOW) {
                hit = true;
                continue;
            }
            Path changed = dir.resolve((Path) event.context());
            // A shard dir created after start: pick it up now.
            if (shardDirs.contains(changed) && Files.isDirectory(changed)) {
                register(changed);
            }
            if (relevant(changed)) {
                hit = true;
            }
        }
        return hit;
    }

    @Override
    public void close() {
        running = false;
        try {
            watchService.close();
        } catch (IOException e) {
            log.debug("[entry-store] watcher close: {}", e.toString());
        }
        thread.interrupt();
    }
}
