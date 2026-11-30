package com.mdalog.core.ingest;

import java.util.Objects;

/**
 * An already-linked PR event: the caller knows the type, the target entry and a stable revision
 * key, so {@link LinkedPrEventOp} writes it without the ingest pipeline.
 *
 * @param type           a type the target graph declares, as {@code --type} takes
 * @param content        the row body, as {@code --content} takes
 * @param reference      the existing entry id this event links to; becomes a {@code references} edge
 * @param sourceRevision a stable revision key for the external event (e.g. a commit SHA); with
 *                       {@code reference} it forms the replay key
 */
public record LinkedPrEvent(String type, String content, String reference, String sourceRevision) {

    public LinkedPrEvent {
        // A null field becomes "" so the caller gets a blank-field error instead of an NPE.
        type = Objects.requireNonNullElse(type, "");
        content = Objects.requireNonNullElse(content, "");
        reference = Objects.requireNonNullElse(reference, "");
        sourceRevision = Objects.requireNonNullElse(sourceRevision, "");
        requireNonBlank("type", type);
        requireNonBlank("content", content);
        requireNonBlank("reference", reference);
        requireNonBlank("sourceRevision", sourceRevision);
        rejectRowBreaks("sourceRevision", sourceRevision);
    }

    private static void requireNonBlank(String field, String value) {
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }

    /** The revision is only hashed, but a newline in it signals malformed input. */
    private static void rejectRowBreaks(String field, String value) {
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw new IllegalArgumentException(field + " must not contain newlines");
        }
    }
}
