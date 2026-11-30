package com.mdalog.core.grammar;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.model.Entry;
import com.mdalog.core.model.Edge;
import com.mdalog.core.model.SourceRef;
import com.mdalog.core.model.Status;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The sdlc definition grammar: head detection, the near-miss rule and the per-line assembly. One
 * instance per graph: the id letters come from the graph's declared types, the address-to-type map
 * from the identity sidecars. Six head forms, two keyings:
 * <pre>
 *   1) | D-NN | content | section | edges |     4) | entry_&lt;12 hex&gt; | content | section | edges |
 *   2) - D-NN — content                         5) - entry_&lt;12 hex&gt; — content
 *   3) D-NN — content                           6) entry_&lt;12 hex&gt; — content
 * </pre>
 * An annotation may sit between the id and the separator: a single token {@code (tag)} in the
 * table form, any unquoted parenthetical in the bullet/paragraph forms. The bold unwrap
 * ({@code **D-NN**} at a definition position) precedes every form.
 */
public final class RowGrammar implements Grammar {

    private static final String TABLE_TAG = "( +\\([^ \\t()\"|]+\\))?";
    private static final String DASH_TAG_SEP = "([ \\t]+\\([^()\"]+\\))?[ \\t]+(\u2014|-)[ \\t]+";
    private static final Pattern TABLE_AFTER_ID = Pattern.compile("^" + TABLE_TAG + " *\\| *");
    private static final Pattern DASH_AFTER_ID = Pattern.compile("^" + DASH_TAG_SEP);
    private static final Pattern ADDR_HEAD = Pattern.compile("^entry_[0-9a-f]+");
    private static final Pattern TABLE_ADDR = Pattern.compile("^\\| entry_[0-9a-f]+" + TABLE_TAG + " +\\| ");
    private static final Pattern BULLET_ADDR = Pattern.compile("^- entry_[0-9a-f]+" + DASH_TAG_SEP);
    private static final Pattern PARA_ADDR = Pattern.compile("^entry_[0-9a-f]+" + DASH_TAG_SEP);
    private static final int NEAR_MISS_TEXT_BYTES = 200;

    private final GraphDef graph;
    private final Map<String, String> addressTypes;
    private final Pattern boldHead;
    private final Pattern tableHead;
    private final Pattern bulletHead;
    private final Pattern paraHead;
    private final Pattern idInHead;
    private final Pattern minterHead;

    /** No hash-keyed rows can be typed without a sidecar map; every one reads as {@code unknown}. */
    public RowGrammar(GraphDef graph) {
        this(graph, Map.of());
    }

    /** @param addressTypes {@code entry_<hash>} to type name, from the identity sidecars */
    public RowGrammar(GraphDef graph, Map<String, String> addressTypes) {
        this.graph = graph;
        this.addressTypes = Map.copyOf(addressTypes);
        StringBuilder letters = new StringBuilder();
        for (String letter : graph.types().values()) {
            if (letter.length() == 1 && Character.isUpperCase(letter.charAt(0))) {
                letters.append(letter);
            }
            // Multi-letter prefixes (pdlc-clusters' CL/CM) are not sdlc-grammar ids.
        }
        if (letters.isEmpty()) {
            throw new IllegalArgumentException("graph " + graph.id() + " declares no single-letter types");
        }
        String cls = "[" + letters + "]";
        this.boldHead = Pattern.compile("^(\\| |- )?\\*\\*" + cls + "-[0-9]+\\*\\*");
        this.tableHead = Pattern.compile("^\\| " + cls + "-[0-9]+" + TABLE_TAG + " +\\| ");
        this.bulletHead = Pattern.compile("^- " + cls + "-[0-9]+" + DASH_TAG_SEP);
        this.paraHead = Pattern.compile("^" + cls + "-[0-9]+" + DASH_TAG_SEP);
        this.idInHead = Pattern.compile(cls + "-[0-9]+");
        this.minterHead = Pattern.compile("^(\\| |- )?(\\*\\*)?" + cls + "-[0-9]+");
    }

    @Override
    public List<Entry> parse(Corpus corpus, List<String> files) {
        List<Entry> raw = new ArrayList<>();
        for (String file : files) {
            List<String> lines = corpus.lines(file);
            for (int i = 0; i < lines.size(); i++) {
                parse(file, i + 1, lines.get(i)).ifPresent(raw::add);
            }
        }
        return raw;
    }

    @Override
    public List<NearMiss> nearMisses(Corpus corpus, List<String> files) {
        List<NearMiss> near = new ArrayList<>();
        for (String file : files) {
            List<String> lines = corpus.lines(file);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                if (parseHead(line).isEmpty()) {
                    nearMiss(file, i + 1, line).ifPresent(near::add);
                }
            }
        }
        return near;
    }

    /** A detected head: either a numbered id (letter + number) or an address, and the body. */
    record Head(String letter, int num, String address, String rest) {
        boolean isAddress() {
            return address != null;
        }
    }

    /** {@code entry_} followed by 12 lowercase hex digits. */
    static boolean isAddress(String s) {
        return s.length() == 18 && ADDR_HEAD.matcher(s).matches();
    }

    /** Detects a definition line. Empty when the line is not one. */
    Optional<Head> parseHead(String line) {
        // Unwrap "**D-NN**" at a definition position: the first two "**" are the wrapper.
        if (boldHead.matcher(line).find()) {
            line = line.replaceFirst("\\*\\*", "").replaceFirst("\\*\\*", "");
        }

        // 1) Table cell: "| D-NN | rest..." / "| D-NN (tag) | rest..."
        if (tableHead.matcher(line).find()) {
            return numbered(line.substring(2), TABLE_AFTER_ID);
        }
        // 2) Bullet: "- D-NN — rest..." / "- D-NN (tag) — rest..."
        if (bulletHead.matcher(line).find()) {
            return numbered(line.substring(2), DASH_AFTER_ID);
        }
        // 3) Paragraph: "D-NN — rest..." / "D-NN (tag) — rest..."
        if (paraHead.matcher(line).find()) {
            return numbered(line, DASH_AFTER_ID);
        }
        // 4-6) The same three forms keyed by a content-address.
        if (TABLE_ADDR.matcher(line).find()) {
            return addressed(line.substring(2), TABLE_AFTER_ID);
        }
        if (BULLET_ADDR.matcher(line).find()) {
            return addressed(line.substring(2), DASH_AFTER_ID);
        }
        if (PARA_ADDR.matcher(line).find()) {
            return addressed(line, DASH_AFTER_ID);
        }
        return Optional.empty();
    }

    private Optional<Head> numbered(String tmp, Pattern afterId) {
        Matcher id = idInHead.matcher(tmp);
        if (!id.find()) {
            return Optional.empty();
        }
        String idStr = id.group();
        String after = afterId.matcher(tmp.substring(id.end())).replaceFirst("");
        return Optional.of(new Head(idStr.substring(0, 1), Ids.parseNum(idStr.substring(2)), null, after));
    }

    private static Optional<Head> addressed(String tmp, Pattern afterId) {
        Matcher id = ADDR_HEAD.matcher(tmp);
        if (!id.find() || !isAddress(id.group())) {
            return Optional.empty();
        }
        String after = afterId.matcher(tmp.substring(id.end())).replaceFirst("");
        return Optional.of(new Head(null, 0, id.group(), after));
    }

    /** Parses one source line into an entry, or empty when the line defines nothing. */
    public Optional<Entry> parse(String file, int lineNumber, String line) {
        Optional<Head> head = parseHead(line);
        if (head.isEmpty()) {
            return Optional.empty();
        }
        Head h = head.get();
        String id;
        String type;
        if (h.isAddress()) {
            // An address with no sidecar record is a defect, so it stays "unknown" instead of guessed.
            id = h.address();
            type = addressTypes.getOrDefault(id, "unknown");
        } else {
            id = Ids.padded(h.letter(), h.num());
            type = graph.typeForLetter(h.letter()).orElse("unknown");
        }

        // Escaped pipes neutralised once, up front, so every cell-aware step agrees on the breaks.
        String protectedBody = Text.protectPipes(h.rest());

        // Status is read before cells are stripped (it lives in a later cell).
        Status status = RowStatus.fromCells(protectedBody).orElse(RowStatus.defaultFor(type));

        // Name (principles only) and the row-form flag that keys the edge-cell position.
        String name = "";
        boolean nameStripped = false;
        String working = protectedBody;
        if ("principle".equals(type)) {
            name = Text.restorePipes(PrincipleName.extract(working));
            if (!name.isEmpty()) {
                Optional<String> stripped = PrincipleName.stripNameCell(working);
                nameStripped = stripped.isPresent();
                working = stripped.orElse(working);
            }
        }

        String content = Text.restorePipes(EdgeCell.anchoredContent(working));
        List<String> refs = Ids.references(h.rest(), id);
        List<Edge> rels = EdgeCell.extract(working, nameStripped);
        String slug = Slug.derive(content, name);

        return Optional.of(Entry.parsed(id, type, status,
                name.isEmpty() ? Optional.empty() : Optional.of(name),
                slug, content, new SourceRef(file, lineNumber), refs, rels));
    }

    /**
     * The minter's rule ({@code ^(\| |- )?(\*\*)?<ID>\b}) on the original line, minus the reserved
     * sentinel number 999. Text is tab-flattened and cut at 200 bytes.
     */
    public Optional<NearMiss> nearMiss(String file, int lineNumber, String line) {
        Matcher m = minterHead.matcher(line);
        if (!m.find()) {
            return Optional.empty();
        }
        if (m.end() < line.length()) {
            char next = line.charAt(m.end());
            if (Text.isAsciiAlnum(next) || next == '_') {
                return Optional.empty();
            }
        }
        Matcher id = idInHead.matcher(line);
        if (!id.find()) {
            return Optional.empty();
        }
        String idStr = id.group();
        int num = Ids.parseNum(idStr.substring(2));
        if (num == 999) {
            return Optional.empty();
        }
        String text = line.replace('\t', ' ');
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > NEAR_MISS_TEXT_BYTES) {
            text = new String(bytes, 0, NEAR_MISS_TEXT_BYTES, StandardCharsets.UTF_8);
        }
        return Optional.of(new NearMiss(Ids.padded(idStr.substring(0, 1), num), file, lineNumber, text));
    }
}
