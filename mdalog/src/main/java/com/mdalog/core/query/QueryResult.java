package com.mdalog.core.query;

/** What one invocation prints and returns: stdout and stderr text, each already newline-terminated where non-empty. */
public record QueryResult(int exitCode, String stdout, String stderr) {

    public static QueryResult ok(String stdout) {
        return new QueryResult(0, stdout, "");
    }

    public static QueryResult of(QueryException e) {
        return new QueryResult(e.exitCode(), "", e.stderr().isEmpty() ? "" : e.stderr() + "\n");
    }
}
