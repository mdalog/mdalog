package com.mdalog.core.io;

import com.mdalog.core.identity.JqCompactJson;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * jq 1.7's output encodings over {@link Json}'s plain trees: {@link #pretty} is {@code jq .}
 * (two-space indent, empty {@code []} and {@code {}} inline) and {@link #compact} is {@code jq -c}.
 * Neither adds the trailing newline.
 *
 * <p>Strings use jq's escaping ({@link JqCompactJson}). A {@link BigDecimal} from
 * {@link Json#parseExact} prints via {@code toString()}, which matches how jq 1.7 prints a
 * preserved literal ({@code 1.0}, {@code 1E+2}); an integral {@code Double} prints as an integer.
 */
public final class JqPretty {

    private JqPretty() {
    }

    public static String pretty(Object tree) {
        StringBuilder sb = new StringBuilder(256);
        write(sb, tree, 0, true);
        return sb.toString();
    }

    public static String compact(Object tree) {
        StringBuilder sb = new StringBuilder(256);
        write(sb, tree, 0, false);
        return sb.toString();
    }

    private static void write(StringBuilder sb, Object v, int depth, boolean pretty) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof String s) {
            sb.append(JqCompactJson.string(s));
        } else if (v instanceof Boolean b) {
            sb.append(b ? "true" : "false");
        } else if (v instanceof Map<?, ?> m) {
            if (m.isEmpty()) {
                sb.append("{}");
                return;
            }
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                if (pretty) {
                    newline(sb, depth + 1);
                }
                sb.append(JqCompactJson.string(String.valueOf(e.getKey())));
                sb.append(pretty ? ": " : ":");
                write(sb, e.getValue(), depth + 1, pretty);
            }
            if (pretty) {
                newline(sb, depth);
            }
            sb.append('}');
        } else if (v instanceof List<?> l) {
            if (l.isEmpty()) {
                sb.append("[]");
                return;
            }
            sb.append('[');
            boolean first = true;
            for (Object o : l) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                if (pretty) {
                    newline(sb, depth + 1);
                }
                write(sb, o, depth + 1, pretty);
            }
            if (pretty) {
                newline(sb, depth);
            }
            sb.append(']');
        } else if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                sb.append("null");
            } else if (d == Math.rint(d) && Math.abs(d) < 1e17) {
                sb.append((long) d);
            } else {
                sb.append(BigDecimal.valueOf(d).toString());
            }
        } else if (v instanceof Number n) {
            sb.append(n.toString()); // Integer, Long, BigInteger, BigDecimal
        } else {
            sb.append(JqCompactJson.string(v.toString()));
        }
    }

    private static void newline(StringBuilder sb, int depth) {
        sb.append('\n');
        for (int i = 0; i < depth; i++) {
            sb.append("  ");
        }
    }
}
