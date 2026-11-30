package com.mdalog.core.grammar;

import com.mdalog.core.model.Edge;
import com.mdalog.core.model.EdgeType;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Locates the edge cell by row form and reads {@code @type(target)} tokens,
 * {@code @retracts(entry,type,target)} triples and the legacy bare-id {@code derived_from} column
 * from it.
 *
 * <p>In a name-stripped principle row the edge cell is the second cell; in every other row it is
 * the last real field, if that field passes {@code isEdgeCell}. Edge types are hyphenated: an
 * underscore-spelled token ({@code @derived_from(...)}) is not read as an edge.
 */
public final class EdgeCell {

    // `[a-z-]*` without underscore: an underscore-spelled type is prose and stays in the scan
    // string. EDGE_CELL_MARK uses the same character class.
    private static final Pattern TYPED_EDGE = Pattern.compile("@[a-z][a-z-]*\\((" + Ids.ID_ALT + ")\\)");
    private static final Pattern EDGE_CELL_MARK = Pattern.compile("@[a-z][a-z-]*\\((?:" + Ids.ID_ALT + ")\\)");
    private static final Pattern RETRACTS_OPEN = Pattern.compile("@retracts\\(");
    private static final Pattern EDGE_TYPE_TOKEN = Pattern.compile("^[a-z][a-z-]*$");
    private static final Pattern BARE_ID_LIST = Pattern.compile(
            "^(?:" + Ids.ID_ALT + ")(?:[ \\t,]+(?:" + Ids.ID_ALT + "))*$");

    private EdgeCell() {
    }

    /** Splits on {@code |}: a literal single-character separator, trailing empties kept. */
    static String[] cells(String body) {
        return body.split("\\|", -1);
    }

    /** Field count after dropping trailing blank fields (the closing bar's empty field). */
    static int realFields(String[] cells) {
        int n = cells.length;
        while (n > 0 && Text.trim(cells[n - 1]).isEmpty()) {
            n--;
        }
        return n;
    }

    /** A cell carrying at least one {@code @type(id)} token (hyphenated types only) or a retraction. */
    static boolean isEdgeCell(String cell) {
        return EDGE_CELL_MARK.matcher(cell).find() || RETRACTS_OPEN.matcher(cell).find();
    }

    /**
     * The content cell. A canonical-width row (3 real fields or fewer) is the first field; a row
     * widened by a raw bar rejoins the surplus into the content, anchoring edges (when the last
     * field is one) and section from the right.
     */
    static String anchoredContent(String body) {
        String[] arr = cells(body);
        int n = realFields(arr);
        String out;
        if (n <= 3) {
            out = n == 0 ? "" : arr[0];
        } else {
            int tail = isEdgeCell(arr[n - 1]) ? 2 : 1;
            StringBuilder b = new StringBuilder(arr[0]);
            for (int i = 1; i < n - tail; i++) {
                b.append('|').append(arr[i]);
            }
            out = b.toString();
        }
        return Text.trim(out);
    }

    /**
     * Typed edges from the row body, in cell order: retractions first (they are scanned in a
     * separate pass), then {@code @type(target)} tokens, then, for a name-stripped principle row
     * with no typed edges, bare ids as {@code derived-from}.
     *
     * @param body         the (pipe-protected) row body after the id cell, name cell already stripped
     *                     when {@code nameStripped}
     * @param nameStripped the row form: true for a principle row whose name sits in its own cell
     */
    public static List<Edge> extract(String body, boolean nameStripped) {
        String[] arr = cells(body);
        String edgeCell = "";
        if (nameStripped) {
            if (arr.length >= 2) {
                edgeCell = arr[1];
            }
        } else {
            int n = realFields(arr);
            if (n >= 3 && isEdgeCell(arr[n - 1])) {
                edgeCell = arr[n - 1];
            }
        }
        edgeCell = Text.trim(edgeCell);
        if (edgeCell.isEmpty()) {
            return List.of();
        }

        List<Edge> out = new ArrayList<>();
        String scan = edgeCell;

        // --- @retracts(entry,type,target): excised from the scan string, appended in order.
        Matcher r;
        while ((r = RETRACTS_OPEN.matcher(scan)).find()) {
            String before = scan.substring(0, r.start());
            String afterOpen = scan.substring(r.end());
            int close = afterOpen.indexOf(')');
            if (close < 0) {
                scan = before + afterOpen;
                break;
            }
            String inner = afterOpen.substring(0, close);
            String tail = afterOpen.substring(close + 1);
            String[] parts = inner.split(",", -1);
            if (parts.length == 3) {
                String entry = Text.trim(parts[0]);
                // An underscored type fails EDGE_TYPE_TOKEN, so the whole retraction is dropped
                // like any other malformed argument.
                String type = Text.trim(parts[1]);
                String target = Text.trim(parts[2]);
                if (Ids.WHOLE_ID.matcher(entry).matches() && EDGE_TYPE_TOKEN.matcher(type).matches()
                        && Ids.WHOLE_ID.matcher(target).matches()) {
                    out.add(Edge.retracts(Ids.normalize(entry), type, Ids.normalize(target)));
                }
            }
            scan = before + tail;
        }

        // --- @type(target), either keying. Hyphen form only, see TYPED_EDGE.
        Matcher m = TYPED_EDGE.matcher(scan);
        while (m.find()) {
            String found = m.group().substring(1);
            int open = found.indexOf('(');
            String type = found.substring(0, open);
            String target = Ids.normalize(found.substring(open + 1, found.length() - 1));
            out.add(Edge.of(type, target));
        }

        // --- Legacy principle library: a bare id list in the derived_from column.
        if (out.isEmpty() && nameStripped && BARE_ID_LIST.matcher(edgeCell).matches()) {
            Matcher ids = Ids.ID.matcher(edgeCell);
            while (ids.find()) {
                out.add(Edge.of(EdgeType.DERIVED_FROM, Ids.normalize(ids.group())));
            }
        }
        return out;
    }
}
