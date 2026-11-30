package com.mdalog.core.query.named;

/**
 * An invocation (2) or infrastructure (3) failure on the named-query path: one
 * JSON line on stderr, the exit code, and nothing on stdout. The line is carried
 * verbatim (some of them interpolate the offending argument unescaped).
 */
public final class QueryExit extends RuntimeException {

    private final int code;

    public QueryExit(int code, String stderrLine) {
        super(stderrLine, null, false, false);
        this.code = code;
    }

    public int code() {
        return code;
    }

    /** The stderr text, newline-terminated. */
    public String stderr() {
        return getMessage() + "\n";
    }
}
