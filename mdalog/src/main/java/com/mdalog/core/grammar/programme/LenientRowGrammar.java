package com.mdalog.core.grammar.programme;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.grammar.Grammar;
import com.mdalog.core.grammar.NearMiss;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.model.Entry;
import com.mdalog.core.model.Edge;
import com.mdalog.core.model.SourceRef;
import com.mdalog.core.model.Status;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The strict {@code | <id> | content | section | edges |} row form, for the prefixed row-extractor
 * graphs ({@code pdlc}, {@code PD-}). Where it differs from {@code RowGrammar}:
 *
 * <ul>
 *   <li>head: {@code "| <id> |"} or {@code "| <id> (tag) |"} with single spaces, no bold unwrap;
 *       an {@code entry_<12 hex>} head is typed through the address map;</li>
 *   <li>status default: decision, principle, finding, thesis and observation settle, every other
 *       type opens; an explicit {@code | resolved |}-style cell wins, matched against whole
 *       unescaped cells in priority order;</li>
 *   <li>cells split on {@code |} honouring the GFM {@code \|} escape; wide rows right-anchored;</li>
 *   <li>edges: hyphenated types only, targets not zero-padded; retraction triples scanned
 *       first;</li>
 *   <li>references: {@link LenientIds#ANY_ID} over everything after the head, left-guarded, padded.</li>
 * </ul>
 */
public final class LenientRowGrammar implements Grammar {

    private static final Pattern REL = Pattern.compile("@([a-z][a-z-]*)\\((" + LenientIds.ANY_ID + ")\\)");
    private static final Pattern RETRACT = Pattern.compile(
            "@retracts\\((" + LenientIds.ANY_ID + "),([a-z][a-z-]*),(" + LenientIds.ANY_ID + ")\\)");
    private static final Pattern ID_REF = Pattern.compile("(?<![A-Za-z0-9])" + LenientIds.ANY_ID);
    private static final Pattern EDGE_CELL = Pattern.compile("@[a-z][a-z-]*\\(" + LenientIds.ANY_ID + "\\)");
    private static final Pattern BARE_DERIVED_FROM = Pattern.compile(
            "^" + LenientIds.ANY_ID + "([ \\t,]+" + LenientIds.ANY_ID + ")*\\z");
    private static final Pattern BARE_LIST_SEP = Pattern.compile("[ \\t,]+");
    private static final Pattern NAME_CELL_BACKTICK = Pattern.compile("^`([a-z][a-z0-9-]*)`\\z");
    private static final Pattern NAME_CELL_BARE = Pattern.compile("^[a-z][a-z0-9-]*\\z");
    private static final Pattern SHARD_NAME_BACKTICK = Pattern.compile("^`([a-z][a-z0-9-]*)`");
    private static final Pattern SHARD_NAME_KEBAB = Pattern.compile("^[a-z][a-z0-9]*(-[a-z0-9]+)+[ \\t]*\u2014[ \\t]");
    private static final Pattern SHARD_NAME_TAIL = Pattern.compile("[ \\t]*\u2014[ \\t]*\\z");
    private static final Pattern NUMERIC_TAIL = Pattern.compile("-([0-9]+)\\z");
    private static final List<String> EXPLICIT_STATUS_PRIORITY =
            List.of("resolved", "partially-resolved", "partial", "open", "reversed");
    private static final int SENTINEL_NUMBER = 999;

    private final GraphDef graph;
    private final Map<String, String> addressTypes;
    private final Pattern head;
    private final Pattern minter;

    public LenientRowGrammar(GraphDef graph) {
        this(graph, Map.of());
    }

    /** @param addressTypes {@code entry_<hash> -> type} from the identity sidecars */
    public LenientRowGrammar(GraphDef graph, Map<String, String> addressTypes) {
        this.graph = graph;
        this.addressTypes = Map.copyOf(addressTypes);
        String idAlt = LenientIds.idAlternation(graph);
        this.head = Pattern.compile("^\\| (" + idAlt + "|" + LenientIds.ADDRESS + ")(?: \\([^ ()\"\\t]+\\))? \\|");
        this.minter = Pattern.compile("^(?:\\| |- )?(?:\\*\\*)?(" + idAlt + ")(?![A-Za-z0-9_])");
    }

    @Override
    public List<Entry> parse(Corpus corpus, List<String> files) {
        List<Entry> out = new ArrayList<>();
        for (String file : files) {
            List<String> lines = FencedBlocks.strip(corpus.lines(file));
            for (int i = 0; i < lines.size(); i++) {
                parseLine(file, i + 1, lines.get(i)).ifPresent(out::add);
            }
        }
        return out;
    }

    /** Minter-counted lines the head regex rejected, over the fence-stripped view. */
    @Override
    public List<NearMiss> nearMisses(Corpus corpus, List<String> files) {
        List<NearMiss> out = new ArrayList<>();
        for (String file : files) {
            List<String> lines = FencedBlocks.strip(corpus.lines(file));
            for (int i = 0; i < lines.size(); i++) {
                nearMiss(file, i + 1, lines.get(i)).ifPresent(out::add);
            }
        }
        return out;
    }

    /** One (fence-stripped) line; empty when it is not a row this grammar reads. */
    public Optional<Entry> parseLine(String file, int lineNumber, String line) {
        Matcher h = head.matcher(line);
        if (!h.find()) {
            return Optional.empty();
        }
        String id = h.group(1);
        String type;
        if (LenientIds.isAddress(id)) {
            type = addressTypes.getOrDefault(id, "unknown");
        } else {
            int p = graph.idPrefix().length();
            type = graph.typeForLetter(id.substring(p, p + 1)).orElse("unknown");
        }

        List<String> cells = splitRowCells(line);
        List<String> fields = cells.size() > 3 ? cells.subList(2, cells.size() - 1) : List.of();

        String name = "";
        boolean nameStripped = false;
        String content;
        String edgeCell;
        if ("principle".equals(type)) {
            Optional<String> ownCell = principleNameCell(fields);
            if (ownCell.isPresent()) {
                name = ownCell.get();
                nameStripped = true;
                String[] ce = nameStrippedContentAndEdges(fields.subList(1, fields.size()));
                content = ce[0];
                edgeCell = ce[1];
            } else {
                String[] ce = fieldsToContentAndEdges(fields);
                content = ce[0];
                edgeCell = ce[1];
                name = shardPrincipleName(content);
            }
        } else {
            String[] ce = fieldsToContentAndEdges(fields);
            content = ce[0];
            edgeCell = ce[1];
        }

        List<Edge> relationships = new ArrayList<>();
        Matcher r = RETRACT.matcher(edgeCell);
        while (r.find()) {
            relationships.add(Edge.retracts(r.group(1), r.group(2), r.group(3)));
        }
        Matcher e = REL.matcher(edgeCell);
        while (e.find()) {
            relationships.add(Edge.of(e.group(1), e.group(2)));
        }
        String edgeTrim = LenientText.trim(edgeCell);
        if (relationships.isEmpty() && nameStripped && BARE_DERIVED_FROM.matcher(edgeTrim).find()) {
            for (String target : BARE_LIST_SEP.split(edgeTrim)) {
                relationships.add(Edge.of("derived-from", target));
            }
        }

        String afterId = line.substring(h.end());
        Set<String> refs = new LinkedHashSet<>();
        Matcher m = ID_REF.matcher(afterId);
        while (m.find()) {
            String ref = LenientIds.normalize(m.group());
            if (!ref.equals(id)) {
                refs.add(ref);
            }
        }

        Status status = explicitStatus(cells).orElse(statusFor(type));
        String slug = name.isEmpty() ? LenientSlug.derive(content) : name;
        return Optional.of(Entry.parsed(id, type, status, name.isEmpty() ? Optional.empty() : Optional.of(name),
                slug, content, new SourceRef(file, lineNumber), new ArrayList<>(refs), relationships));
    }

    /** One line's near-miss verdict: minter-shaped, not the sentinel, not a head this grammar reads. */
    public Optional<NearMiss> nearMiss(String file, int lineNumber, String line) {
        Matcher m = minter.matcher(line);
        if (!m.find()) {
            return Optional.empty();
        }
        String id = m.group(1);
        Matcher num = NUMERIC_TAIL.matcher(id);
        if (num.find() && parseNum(num.group(1)) == SENTINEL_NUMBER) {
            return Optional.empty();
        }
        if (head.matcher(line).find()) {
            return Optional.empty();
        }
        String t = line.replace('\t', ' ');
        if (t.length() > 200) {
            t = t.substring(0, 200);
        }
        return Optional.of(new NearMiss(id, file, lineNumber, t));
    }

    private static long parseNum(String digits) {
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static Status statusFor(String type) {
        switch (type) {
            case "decision", "principle", "finding", "thesis", "observation":
                return Status.SETTLED;
            default:
                return Status.OPEN;
        }
    }

    /** A whole trimmed cell equal to one of the five words, in priority order. */
    static Optional<Status> explicitStatus(List<String> cells) {
        List<String> trimmed = new ArrayList<>(cells.size());
        for (String c : cells) {
            trimmed.add(LenientText.trim(c));
        }
        for (String word : EXPLICIT_STATUS_PRIORITY) {
            if (trimmed.contains(word)) {
                return Status.fromString("partial".equals(word) ? "partially-resolved" : word);
            }
        }
        return Optional.empty();
    }

    /** Split on {@code |}, {@code \|} unescaped to a literal bar, untrimmed. */
    static List<String> splitRowCells(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\' && i + 1 < line.length() && line.charAt(i + 1) == '|') {
                cur.append('|');
                i++;
            } else if (c == '|') {
                cells.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        cells.add(cur.toString());
        return cells;
    }

    /** Positional at canonical width, right-anchored when a raw bar widened the row. */
    static String[] fieldsToContentAndEdges(List<String> fields) {
        if (fields.size() <= 3) {
            return new String[] {
                LenientText.trim(fields.isEmpty() ? "" : fields.get(0)),
                LenientText.trim(fields.size() > 2 ? fields.get(2) : "")
            };
        }
        String last = fields.get(fields.size() - 1);
        boolean hasEdges = EDGE_CELL.matcher(last).find();
        int tail = hasEdges ? 2 : 1;
        return new String[] {
            LenientText.trim(String.join("|", fields.subList(0, fields.size() - tail))),
            hasEdges ? LenientText.trim(last) : ""
        };
    }

    /** A (content, derived_from) two-field row, edges at index 1. */
    static String[] nameStrippedContentAndEdges(List<String> rest) {
        if (rest.size() <= 2) {
            return new String[] {
                LenientText.trim(rest.isEmpty() ? "" : rest.get(0)),
                LenientText.trim(rest.size() > 1 ? rest.get(1) : "")
            };
        }
        String last = rest.get(rest.size() - 1);
        boolean hasEdges = EDGE_CELL.matcher(last).find();
        int tail = hasEdges ? 1 : 0;
        return new String[] {
            LenientText.trim(String.join("|", rest.subList(0, rest.size() - tail))),
            hasEdges ? LenientText.trim(last) : ""
        };
    }

    /** The whole first field is a backticked or bare kebab name. */
    static Optional<String> principleNameCell(List<String> fields) {
        String first = LenientText.trim(fields.isEmpty() ? "" : fields.get(0));
        Matcher b = NAME_CELL_BACKTICK.matcher(first);
        if (b.find()) {
            return Optional.of(b.group(1));
        }
        if (NAME_CELL_BARE.matcher(first).find()) {
            return Optional.of(first);
        }
        return Optional.empty();
    }

    /** A fused {@code name — statement} opening, backtick first. */
    static String shardPrincipleName(String content) {
        Matcher b = SHARD_NAME_BACKTICK.matcher(content);
        if (b.find()) {
            return b.group(1);
        }
        Matcher k = SHARD_NAME_KEBAB.matcher(content);
        if (!k.find()) {
            return "";
        }
        return LenientText.trim(SHARD_NAME_TAIL.matcher(k.group()).replaceFirst(""));
    }
}
