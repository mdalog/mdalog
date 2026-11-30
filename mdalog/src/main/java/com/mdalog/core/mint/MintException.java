package com.mdalog.core.mint;

import com.mdalog.core.io.Json;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A mint that must not proceed: the checkout is shallow or the base ref is unreadable, and
 * {@code MDALOG_ALLOW_STALE=1} was not set. The CLI maps it to exit 3 and prints {@link #stderrLine()}.
 */
public class MintException extends RuntimeException {

    private final Map<String, Object> details;

    public MintException(String message) {
        this(message, Map.of());
    }

    public MintException(String message, Map<String, Object> details) {
        super(message);
        this.details = new LinkedHashMap<>(details);
    }

    public Map<String, Object> details() {
        return details;
    }

    /** {@code {"error":<message>}} or {@code {"error":<message>,"details":{...}}} in the given order. */
    public String stderrLine() {
        String head = "{\"error\":" + Json.compact(getMessage());
        return details.isEmpty() ? head + "}" : head + ",\"details\":" + Json.compact(details) + "}";
    }
}
