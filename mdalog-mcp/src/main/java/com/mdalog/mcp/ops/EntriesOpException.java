package com.mdalog.mcp.ops;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A domain failure of an {@code entries.*} op: a stable code, a message and optional details.
 * The codes include {@code invalid_args},
 * {@code entry_not_found}, {@code agent_unavailable}, {@code ask_invalid}, {@code invalid_result},
 * {@code write_failed}.
 */
public class EntriesOpException extends RuntimeException {

    private final String code;
    private final Map<String, Object> details;

    public EntriesOpException(String code, String message) {
        this(code, message, Map.of());
    }

    public EntriesOpException(String code, String message, Map<String, Object> details) {
        super(message);
        this.code = code;
        this.details = Map.copyOf(details);
    }

    public String code() {
        return code;
    }

    public Map<String, Object> details() {
        return details;
    }

    /** The error payload the tool call returns. */
    public Map<String, Object> payload() {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", getMessage());
        if (!details.isEmpty()) {
            error.put("details", details);
        }
        return Map.of("error", error);
    }
}
