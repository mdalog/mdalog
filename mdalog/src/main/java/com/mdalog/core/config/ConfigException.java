package com.mdalog.core.config;

import com.mdalog.core.io.JqPretty;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Invocation-class error (exit 2): bad config, unknown graph, no sources at all.
 *
 * <p>{@link #code()} is what lands in {@code .error} and {@link #details()} is the object under
 * {@code .details} (empty when the error has none). {@link #getMessage()} is a readable one-liner
 * for logs and for callers that only surface a string, such as the MCP {@code invalid_args}
 * payload.
 */
public class ConfigException extends RuntimeException {

    private final String code;
    private final transient Map<String, Object> details;

    /** A bare error with no {@code details} object: {@code {"error":"<msg>"}}. */
    public ConfigException(String message) {
        super(message);
        this.code = message;
        this.details = Map.of();
    }

    /**
     * @param code the {@code .error} string, printed verbatim
     * @param details the {@code .details} object; its key order is kept
     * @param message the readable form ({@code code} plus the details, for logs)
     */
    public ConfigException(String code, Map<String, Object> details, String message) {
        super(message);
        this.code = code;
        this.details = new LinkedHashMap<>(details);
    }

    public String code() {
        return code;
    }

    public Map<String, Object> details() {
        return details;
    }

    /** The stderr line the CLI prints: {@code {"error":...,"details":{...}}}, jq-compact. */
    public String envelope() {
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("error", code);
        if (!details.isEmpty()) {
            env.put("details", details);
        }
        return JqPretty.compact(env);
    }
}
