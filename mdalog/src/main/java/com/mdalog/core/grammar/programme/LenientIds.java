package com.mdalog.core.grammar.programme;

import com.mdalog.core.config.GraphDef;
import java.util.Comparator;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The id shapes the grammars for prefixed graphs scan with, as bare regex fragments: the literal
 * {@link #PD}, {@link #SDLC_BARE}, {@link #ADDRESS} and {@link #ANY_ID}, and the per-graph
 * {@link #idAlternation}.
 *
 * <p>The literal vocabularies are independent of the registry, so a sibling programme's id
 * ({@code CE-D-09} cited from a SAC entry) is read as the bare sdlc {@code D-09}.
 */
public final class LenientIds {

    public static final String ADDRESS = "entry_[0-9a-f]{12}";
    public static final String SDLC_BARE = "[DPQFTO]-[0-9]+";
    public static final String PD = "PD-[DHFRQPU]-[0-9]+";
    /** Any id: PD alias, sdlc alias, or content-address, in that order. */
    public static final String ANY_ID = "(?:" + PD + "|" + SDLC_BARE + "|" + ADDRESS + ")";

    private static final Pattern ADDRESS_WHOLE = Pattern.compile("^" + ADDRESS + "\\z");
    private static final Pattern NUMERIC_TAIL = Pattern.compile("^(.*-)([0-9]+)\\z");

    private LenientIds() {
    }

    /**
     * {@code <escaped idPrefix>[<all suffix letters>]-[0-9]+}. The suffixes are concatenated into
     * one character class, so multi-letter suffixes are read letter-wise (pdlc-clusters'
     * {@code CL}/{@code CM} become {@code [CLCM]}).
     */
    public static String idAlternation(GraphDef graph) {
        StringBuilder suffixes = new StringBuilder();
        for (String s : graph.types().values()) {
            suffixes.append(s);
        }
        return escape(graph.idPrefix()) + "[" + suffixes + "]-[0-9]+";
    }

    static String escape(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (".*+?^${}()|[]\\".indexOf(c) >= 0) {
                b.append('\\');
            }
            b.append(c);
        }
        return b.toString();
    }

    public static boolean isAddress(String id) {
        return ADDRESS_WHOLE.matcher(id).matches();
    }

    /**
     * Which declared suffix the id carries after the graph prefix, checked as {@code <suffix>-}
     * in declaration order.
     */
    public static Optional<String> typeSuffixOf(String id, GraphDef graph) {
        if (!id.startsWith(graph.idPrefix())) {
            return Optional.empty();
        }
        String after = id.substring(graph.idPrefix().length());
        for (String suffix : graph.types().values()) {
            if (after.startsWith(suffix + "-")) {
                return Optional.of(suffix);
            }
        }
        return Optional.empty();
    }

    /** Type name for a programme id, {@code unknown} when the suffix is undeclared. */
    public static String typeOf(String id, GraphDef graph) {
        return typeSuffixOf(id, graph).flatMap(graph::typeForLetter).orElse("unknown");
    }

    /**
     * The reference normalisation: a trailing {@code -<digits>} is zero-padded to two digits;
     * anything else passes through.
     */
    public static String normalize(String raw) {
        Matcher m = NUMERIC_TAIL.matcher(raw);
        if (!m.matches()) {
            return raw;
        }
        String num = m.group(2);
        return m.group(1) + (num.length() < 2 ? "0" + num : num);
    }

    /**
     * Numeric-aware order for entry ids: digit runs compare by value, everything else by code
     * point.
     */
    public static final Comparator<String> NUMERIC = LenientIds::compareNumeric;

    static int compareNumeric(String a, String b) {
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            char ca = a.charAt(i);
            char cb = b.charAt(j);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int si = i;
                int sj = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) {
                    i++;
                }
                while (j < b.length() && Character.isDigit(b.charAt(j))) {
                    j++;
                }
                String da = a.substring(si, i).replaceFirst("^0+(?=.)", "");
                String db = b.substring(sj, j).replaceFirst("^0+(?=.)", "");
                if (da.length() != db.length()) {
                    return da.length() - db.length();
                }
                int c = da.compareTo(db);
                if (c != 0) {
                    return c;
                }
            } else {
                if (ca != cb) {
                    return ca - cb;
                }
                i++;
                j++;
            }
        }
        return (a.length() - i) - (b.length() - j);
    }
}
