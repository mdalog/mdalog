package com.mdalog.core.grammar;

import com.mdalog.core.model.Status;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A {@code | status |} cell anywhere in the row body, as a question status table writes it.
 * Checked in a fixed order and applied to every type: a decision row with an {@code | open |}
 * cell reads as open.
 */
final class RowStatus {

    private static final Pattern RESOLVED = Pattern.compile("\\| *resolved *\\|");
    private static final Pattern PARTIALLY_RESOLVED = Pattern.compile("\\| *partially[- ]resolved *\\|");
    private static final Pattern PARTIAL = Pattern.compile("\\| *partial *\\|");
    private static final Pattern OPEN = Pattern.compile("\\| *open *\\|");
    private static final Pattern REVERSED = Pattern.compile("\\| *reversed *\\|");

    private RowStatus() {
    }

    static Optional<Status> fromCells(String protectedRest) {
        if (RESOLVED.matcher(protectedRest).find()) {
            return Optional.of(Status.RESOLVED);
        }
        if (PARTIALLY_RESOLVED.matcher(protectedRest).find()) {
            return Optional.of(Status.PARTIALLY_RESOLVED);
        }
        if (PARTIAL.matcher(protectedRest).find()) {
            return Optional.of(Status.PARTIALLY_RESOLVED);
        }
        if (OPEN.matcher(protectedRest).find()) {
            return Optional.of(Status.OPEN);
        }
        if (REVERSED.matcher(protectedRest).find()) {
            return Optional.of(Status.REVERSED);
        }
        return Optional.empty();
    }

    /** The default when no cell says otherwise: questions open, everything else settled. */
    static Status defaultFor(String type) {
        return "question".equals(type) ? Status.OPEN : Status.SETTLED;
    }
}
