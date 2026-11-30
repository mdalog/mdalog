package com.mdalog.core.query;

/**
 * A query that ends on stderr with one of the query exit codes: 1 (a by-id miss, or a flag
 * without its value), 2 (invocation), 3 (infrastructure: index or registry
 * unreadable), 5 (a jq runtime error).
 * {@link #stderr()} is the exact line printed, without its trailing newline.
 */
public class QueryException extends RuntimeException {

    private final int exitCode;
    private final String stdout;
    private final String stderr;

    public QueryException(int exitCode, String stderr) {
        this(exitCode, "", stderr);
    }

    /** A failure that still prints something ({@code by-id}'s {@code null} on a miss). */
    public QueryException(int exitCode, String stdout, String stderr) {
        super(stderr);
        this.exitCode = exitCode;
        this.stdout = stdout;
        this.stderr = stderr;
    }

    /** Already newline-terminated where non-empty. */
    public String stdout() {
        return stdout;
    }

    public int exitCode() {
        return exitCode;
    }

    public String stderr() {
        return stderr;
    }
}
