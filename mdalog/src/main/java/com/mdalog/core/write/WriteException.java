package com.mdalog.core.write;

import com.mdalog.core.io.Json;
import java.util.List;
import java.util.Map;

/**
 * A refused or failed write with its exit code and stderr lines: 2 for an invocation error (bad
 * args, a failed pre-check), 3 for an infra error (the lock, a failed write, a cap exceeded). The
 * CLI prints {@link #stderrLines()} verbatim, one JSON object per line.
 */
public class WriteException extends RuntimeException {

    private final int exitCode;
    private final List<String> stderrLines;

    public WriteException(int exitCode, List<String> stderrLines) {
        super(String.join("\n", stderrLines));
        this.exitCode = exitCode;
        this.stderrLines = List.copyOf(stderrLines);
    }

    public WriteException(int exitCode, String stderrLine) {
        this(exitCode, List.of(stderrLine));
    }

    public int exitCode() {
        return exitCode;
    }

    public List<String> stderrLines() {
        return stderrLines;
    }

    /** {@code {"error":<message>}}. */
    public static WriteException invocation(String message) {
        return new WriteException(2, "{\"error\":" + Json.compact(message) + "}");
    }

    /** {@code {"error":<message>,"details":{...}}} with the details in the given order. */
    public static WriteException invocation(String message, Map<String, Object> details) {
        return new WriteException(2, withDetails(message, details));
    }

    public static WriteException infra(String message) {
        return new WriteException(3, "{\"error\":" + Json.compact(message) + "}");
    }

    public static WriteException infra(String message, Map<String, Object> details) {
        return new WriteException(3, withDetails(message, details));
    }

    static String withDetails(String message, Map<String, Object> details) {
        return "{\"error\":" + Json.compact(message) + ",\"details\":" + Json.compact(details) + "}";
    }
}
