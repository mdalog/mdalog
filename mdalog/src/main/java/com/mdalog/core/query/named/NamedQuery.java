package com.mdalog.core.query.named;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/**
 * One entry of the named-query catalogue. Each implementation reproduces a jq program, including
 * its traversal order, {@code //} and {@code index} semantics and errors; {@link NamedQueryRunner}
 * wraps the output in the response envelope.
 */
public interface NamedQuery {

    /** The dotted catalogue name ({@code entries.by-type}). */
    String name();

    /**
     * The {@code $params} the jq program references, in program order. Every
     * {@code key=value} is bound as a string; a referenced param that was not bound is a jq compile
     * error, which the runner reports through {@link #missingParamMessage()} before anything runs.
     */
    List<String> params();

    /**
     * jq 1.7's stderr for the program compiled without its param, verbatim including trailing
     * spaces, since the envelope carries it as the diagnostic message. Empty for a query without
     * params.
     */
    String missingParamMessage();

    /**
     * Runs the program over the index with the (normalised) params bound.
     *
     * @return the program's single output, or Java {@code null} when the program outputs nothing
     *         (the envelope then carries {@code data: null}); JSON null is a {@code NullNode}
     * @throws JqError for what would be a jq runtime error (its message, without the location prefix)
     */
    JsonNode run(IndexView index, Map<String, String> params);
}
