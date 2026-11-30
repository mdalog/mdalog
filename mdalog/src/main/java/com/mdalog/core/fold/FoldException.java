package com.mdalog.core.fold;

import com.mdalog.core.io.JqPretty;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Infra-class error (exit 3): the fold refused the corpus (double-supersede, ambiguous
 * amendment, an unreadable {@code annotations.json}).
 *
 * <p>Same code/details split as {@link com.mdalog.core.config.ConfigException}: a single message
 * gives {@code {"error":"<msg>"}}, the code-and-details form adds a {@code .details} object.
 */
public class FoldException extends RuntimeException {

    private final String code;
    private final transient Map<String, Object> details;

    /** A bare error with no {@code details} object: {@code {"error":"<msg>"}}. */
    public FoldException(String message) {
        super(message);
        this.code = message;
        this.details = Map.of();
    }

    /**
     * @param code the {@code .error} string, printed verbatim
     * @param details the {@code .details} object; its key order is kept
     * @param message the readable form ({@code code} plus the details, for logs)
     */
    public FoldException(String code, Map<String, Object> details, String message) {
        super(message);
        this.code = code;
        this.details = new LinkedHashMap<>(details);
    }

    public Map<String, Object> details() {
        return details;
    }

    /** The stderr line the CLI prints: {@code {"error":...}} or {@code {"error":...,"details":{...}}}, jq-compact. */
    public String envelope() {
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("error", code);
        if (!details.isEmpty()) {
            env.put("details", details);
        }
        return JqPretty.compact(env);
    }
}
