package com.mdalog.core.query.named;

/**
 * A jq error raised while a named query runs; it becomes an {@code ok:false} envelope (exit 2).
 * A runtime error carries only the message ({@code Cannot iterate over null (null)}), and
 * {@link NamedQueryRunner} adds the {@code jq: error (at <file>:<line>): } prefix. A
 * {@link #located()} error (unparsable input) already carries its full text.
 */
public final class JqError extends RuntimeException {

    private final boolean located;

    public JqError(String message) {
        this(message, false);
    }

    public JqError(String message, boolean located) {
        super(message, null, false, false);
        this.located = located;
    }

    public boolean located() {
        return located;
    }
}
