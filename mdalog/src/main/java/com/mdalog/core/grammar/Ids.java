package com.mdalog.core.grammar;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Entry-id shapes and the best-effort reference scan.
 *
 * <p>The reference vocabulary is a literal one: bare sdlc ids, cross-graph {@code PD-} ids
 * and content-addresses, independent of the graph registry. The {@code PD-} alternative comes
 * first so a bare {@code D-06} is not matched inside {@code PD-D-06}.
 */
public final class Ids {

    /** One id, either keying. */
    static final String ID_ALT = "PD-[DHFRQPU]-[0-9]+|[DPQTFO]-[0-9]+|entry_[0-9a-f]+";
    static final Pattern ID = Pattern.compile(ID_ALT);
    static final Pattern WHOLE_ID = Pattern.compile("^(?:" + ID_ALT + ")$");

    private static final Pattern NUMERIC_TAIL = Pattern.compile("-([0-9]+)$");

    private Ids() {
    }

    /**
     * The canonical two-digit zero-padded form, {@code sprintf("%s-%02d", prefix, num)}. Built by
     * hand because {@code String.format} would use the default locale's digits
     * ({@code D-٠١} under ar-EG).
     */
    public static String padded(String head, int num) {
        String digits = Integer.toString(num);
        return num >= 0 && num < 10 ? head + "-0" + digits : head + "-" + digits;
    }

    /**
     * Zero-pads the final {@code -NN} segment, preserving any graph prefix: {@code PD-D-6} becomes
     * {@code PD-D-06}. Anything without a numeric tail (an address) is unchanged.
     */
    public static String normalize(String ref) {
        Matcher m = NUMERIC_TAIL.matcher(ref);
        if (!m.find()) {
            return ref;
        }
        String head = ref.substring(0, m.start());
        return padded(head, parseNum(m.group(1)));
    }

    /** The digits as a decimal number, leading zeros dropped; huge tails saturate. */
    static int parseNum(String digits) {
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }

    /**
     * Every id mentioned in {@code s}, normalised, first-mention order, deduplicated, excluding
     * {@code selfId}. A match glued to a preceding ASCII letter or digit is a substring of a longer
     * token ({@code PEP-668} contains {@code P-668}) and is skipped whole.
     */
    public static List<String> references(String s, String selfId) {
        Set<String> seen = new LinkedHashSet<>();
        Matcher m = ID.matcher(s);
        int from = 0;
        while (from <= s.length() && m.find(from)) {
            int start = m.start();
            // The guard only looks at characters after the previous match.
            if (start > from && Text.isAsciiAlnum(s.charAt(start - 1))) {
                from = m.end();
                continue;
            }
            String ref = normalize(m.group());
            if (!ref.equals(selfId)) {
                seen.add(ref);
            }
            from = m.end();
        }
        return new ArrayList<>(seen);
    }
}
