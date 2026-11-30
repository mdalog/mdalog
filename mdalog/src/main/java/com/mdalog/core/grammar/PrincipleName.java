package com.mdalog.core.grammar;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The three accepted shapes of an authored principle name at the head of the row body, and the
 * cell strip that follows when the name sits in its own cell.
 *
 * <ol>
 *   <li>backticked: {@code `vertical-slice` | statement | ...} (design-doc table)</li>
 *   <li>bare, followed by a bar: {@code vertical-slice | architecture |} (tech-spec table)</li>
 *   <li>bare kebab (two or more segments), followed by an em-dash: {@code name — statement | ...}
 *       (shard row, name fused into the content cell)</li>
 * </ol>
 */
public final class PrincipleName {

    private static final Pattern BACKTICKED = Pattern.compile("^[ \\t]*`[a-z0-9-]+`");
    private static final Pattern BARE_BEFORE_BAR = Pattern.compile("^[ \\t]*[a-z][a-z0-9-]*[ \\t]*\\|");
    private static final Pattern KEBAB_BEFORE_DASH = Pattern.compile("^[ \\t]*[a-z][a-z0-9]*(-[a-z0-9]+)+[ \\t]*\u2014[ \\t]");
    /** The name-cell strip; only matches when the name is followed by a bar. */
    private static final Pattern NAME_CELL = Pattern.compile("^[ \\t]*`?[a-z][a-z0-9-]*`?[ \\t]*\\|[ \\t]*");

    private PrincipleName() {
    }

    /** The authored name, or empty string when the body starts with none of the three shapes. */
    public static String extract(String body) {
        Matcher m = BACKTICKED.matcher(body);
        if (m.find()) {
            String tmp = m.group().replaceFirst("^[ \\t]*`", "");
            return tmp.substring(0, tmp.length() - 1);
        }
        m = BARE_BEFORE_BAR.matcher(body);
        if (m.find()) {
            return m.group().replaceFirst("^[ \\t]*", "").replaceFirst("[ \\t]*\\|$", "");
        }
        m = KEBAB_BEFORE_DASH.matcher(body);
        if (m.find()) {
            return m.group().replaceFirst("^[ \\t]*", "").replaceFirst("[ \\t]*\u2014[ \\t]*$", "");
        }
        return "";
    }

    /**
     * Removes the name cell when it is its own cell (name followed by a bar). Empty in the shard
     * form, where the name is fused into the content; the caller uses presence as
     * {@code nameStripped}.
     */
    static Optional<String> stripNameCell(String body) {
        Matcher m = NAME_CELL.matcher(body);
        return m.find() ? Optional.of(body.substring(m.end())) : Optional.empty();
    }
}
