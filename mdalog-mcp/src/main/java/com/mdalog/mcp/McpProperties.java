package com.mdalog.mcp;

import java.nio.file.Path;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The server's own configuration, {@code mdalog.mcp.*}. Everything the server touches is derived
 * from {@link #getRepoRoot()} and the graph registry; nothing here names a file outside it.
 */
@ConfigurationProperties(prefix = "mdalog.mcp")
public class McpProperties {

    /** Repo root the server serves. Default: the process's working directory. */
    private Path repoRoot = Path.of("").toAbsolutePath().normalize();

    /** Graph id from {@code mdalog.config.json}; empty resolves through the registry default. */
    private String graph = "";

    /** Watcher debounce window, ms. */
    private long debounceMs = 100;

    /** Index-dump cadence, ms. */
    private long dumpIntervalMs = 30_000;

    /** How long {@code entries.ask} blocks on the host agent before {@code agent_unavailable}. */
    private long askTimeoutMs = 60_000;

    /**
     * The most {@code entries.ask} handoffs parked at once. Each holds a servlet thread for up to
     * {@link #askTimeoutMs}; past the cap a call is refused with {@code agent_unavailable}.
     */
    private int askMaxConcurrent = AskRequestSender.DEFAULT_MAX_CONCURRENT;

    /** Disable the watcher (tests drive reloads explicitly). */
    private boolean watcherEnabled = true;

    /** Disable the periodic dump (tests assert the cadence explicitly). */
    private boolean dumpEnabled = true;

    /**
     * Non-loopback browser origins allowed to reach the MCP endpoint ({@code scheme://host[:port]},
     * matched verbatim). Empty means loopback origins only, plus clients that send no
     * {@code Origin}. See {@link OriginGuard}.
     */
    private List<String> allowedOrigins = List.of();

    public Path getRepoRoot() {
        return repoRoot;
    }

    public void setRepoRoot(Path repoRoot) {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
    }

    public String getGraph() {
        return graph;
    }

    public void setGraph(String graph) {
        this.graph = graph == null ? "" : graph;
    }

    public long getDebounceMs() {
        return debounceMs;
    }

    public void setDebounceMs(long debounceMs) {
        this.debounceMs = debounceMs;
    }

    public long getDumpIntervalMs() {
        return dumpIntervalMs;
    }

    public void setDumpIntervalMs(long dumpIntervalMs) {
        this.dumpIntervalMs = dumpIntervalMs;
    }

    public long getAskTimeoutMs() {
        return askTimeoutMs;
    }

    public void setAskTimeoutMs(long askTimeoutMs) {
        this.askTimeoutMs = askTimeoutMs;
    }

    public int getAskMaxConcurrent() {
        return askMaxConcurrent;
    }

    public void setAskMaxConcurrent(int askMaxConcurrent) {
        this.askMaxConcurrent = askMaxConcurrent;
    }

    public boolean isWatcherEnabled() {
        return watcherEnabled;
    }

    public void setWatcherEnabled(boolean watcherEnabled) {
        this.watcherEnabled = watcherEnabled;
    }

    public List<String> getAllowedOrigins() {
        return allowedOrigins;
    }

    public void setAllowedOrigins(List<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
    }

    public boolean isDumpEnabled() {
        return dumpEnabled;
    }

    public void setDumpEnabled(boolean dumpEnabled) {
        this.dumpEnabled = dumpEnabled;
    }
}
