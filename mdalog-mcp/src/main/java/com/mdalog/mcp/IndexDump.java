package com.mdalog.mcp;

import com.mdalog.core.store.GraphStore;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Rewrites the index file at a fixed interval when the snapshot's {@code generated_at} has moved
 * since the last dump. A reload already dumps (see {@link GraphStore#reload()}); this timer covers
 * a dump that failed and a snapshot that changed without one.
 */
public class IndexDump implements AutoCloseable {

    private final GraphStore store;
    private final ScheduledExecutorService timer;
    private volatile String lastGeneratedAt;

    public IndexDump(GraphStore store, long intervalMs) {
        this.store = store;
        this.timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "mdalog-mcp-index-dump");
            t.setDaemon(true);
            return t;
        });
        this.timer.scheduleAtFixedRate(this::dumpOnce, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
    }

    /** One dump, skipped when nothing changed. Package-visible so a test can drive the cadence. */
    void dumpOnce() {
        store.snapshot().ifPresent(env -> {
            String generatedAt = env.generatedAt().toString();
            if (generatedAt.equals(lastGeneratedAt)) {
                return;
            }
            lastGeneratedAt = generatedAt;
            store.dump();
        });
    }

    @Override
    public void close() {
        timer.shutdownNow();
    }
}
