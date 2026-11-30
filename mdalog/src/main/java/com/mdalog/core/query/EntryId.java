package com.mdalog.core.query;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ID normalisation and the content-address shape for query arguments. Only the query input
 * is normalised, never the stored form.
 */
public final class EntryId {

    /** {@code ^(.+)-0*([0-9]+)$}: greedy head, so the split is on the final {@code -<digits>} segment. */
    private static final Pattern PADDABLE = Pattern.compile("^(.+)-0*([0-9]+)$");
    /** A content-address: {@code entry_} plus 12 lowercase hex digits. */
    private static final Pattern ADDRESS = Pattern.compile("^entry_[0-9a-f]{12}$");

    private EntryId() {
    }

    /**
     * Zero-pads the final numeric segment to a minimum width of 2 ({@code D-7} to {@code D-07},
     * {@code PD-D-6} to {@code PD-D-06}, {@code D-0194} to {@code D-194}); anything not ID-shaped
     * comes back unchanged. Padding is by string length, never arithmetic.
     */
    public static String normalize(String raw) {
        Matcher m = PADDABLE.matcher(raw);
        if (!m.matches()) {
            return raw;
        }
        String num = m.group(2);
        if (num.length() < 2) {
            num = "0" + num;
        }
        return m.group(1) + "-" + num;
    }

    public static boolean isAddress(String raw) {
        return ADDRESS.matcher(raw).matches();
    }
}
