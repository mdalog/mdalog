package com.mdalog.core.grammar;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.grammar.programme.FencedBlocks;
import com.mdalog.core.grammar.programme.LenientSlug;
import com.mdalog.core.grammar.programme.LenientText;
import com.mdalog.core.grammar.programme.ProgrammeRetractions;
import com.mdalog.core.grammar.programme.LenientIds;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.model.Entry;
import com.mdalog.core.model.Provenance;
import com.mdalog.core.model.SourceRef;
import com.mdalog.core.model.Status;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The lenient grammar for the hand-authored research-programme registers
 * ({@code extractor: "programme"}). Two passes over every declared source:
 *
 * <ol>
 *   <li>Pass 1 tries four head forms per line, in order: table ({@code | `SAC-D-01` | text | §1 |}),
 *       heading ({@code #### `PMM-D-01` — title}), bullet ({@code - **CE-D-01 — Title.** body}),
 *       paragraph ({@code FX-Q-01 — text}), each with bare, bold or backtick id wrapping. Content
 *       is the remainder plus up to three continuation lines, whitespace-collapsed, capped at 600
 *       chars; first hit per id wins. {@code provenance: defined}.</li>
 *   <li>Pass 2: any id in this graph's namespace that Pass 1 never captured becomes a stub whose
 *       content is the first citing line (capped at 300). {@code provenance: cited}, no
 *       references.</li>
 * </ol>
 *
 * <p>Then the curated {@link ProgrammeRetractions} overlay. No typed edges are read and there is
 * no near-miss scan. {@code references[]} covers this graph's ids, bare sdlc ids and {@code PD-}
 * (see {@link LenientIds}); a sibling programme's {@code CE-D-09} yields the bare {@code D-09}.
 * Whitespace in every regex is the ECMAScript set ({@link LenientText#S}).
 */
public final class ProgrammeGrammar implements Grammar {

    static final int MAX_CONTINUATION_LINES = 3;
    static final int MAX_CONTENT_LENGTH = 600;
    static final int MAX_CITED_LENGTH = 300;
    private static final String ELLIPSIS = "…";

    private static final String S = LenientText.S;
    /** Em dash or a plain hyphen used as one. */
    private static final String SEP = "(?:\\u2014|-)";
    private static final String NOT_WORD = "(?![A-Za-z0-9_])";

    private static final Pattern WS_RUN = Pattern.compile(S + "+");
    private static final Pattern HEADING_LINE = Pattern.compile("^#{1,6}" + S);
    private static final Pattern TABLE_LINE = Pattern.compile("^\\|");
    private static final Pattern BULLET_LINE = Pattern.compile("^-" + S);
    private static final Pattern HEADING_SEP = Pattern.compile("^" + S + "*" + SEP + S + "+");
    private static final Pattern LEADING_WS = Pattern.compile("^" + S + "+");
    private static final Pattern BULLET_SEP = Pattern.compile(
            "^[" + LenientText.WS_CHARS + "*]*(?:\\([^()\"]*\\)" + S + "*)?" + SEP + S + "+");
    private static final Pattern BULLET_LEAD = Pattern.compile("^[" + LenientText.WS_CHARS + "*]+");

    private final GraphDef graph;
    private final Pattern table;
    private final Pattern heading;
    private final Pattern bullet;
    private final Pattern paragraph;
    private final Pattern newBlockId;
    private final Pattern mention;
    private final Pattern refs;

    public ProgrammeGrammar(GraphDef graph) {
        this.graph = graph;
        String idAlt = LenientIds.idAlternation(graph);
        this.table = Pattern.compile(
                "^\\|" + S + "*\\*{0,2}`?(" + idAlt + ")`?\\*{0,2}(?:" + S + "*\\([^()\"|]+\\))?" + S + "*\\|" + S + "*");
        this.heading = Pattern.compile("^#{1,6}" + S + "+\\*{0,2}`?(" + idAlt + ")`?\\*{0,2}");
        this.bullet = Pattern.compile("^-" + S + "+\\*{0,2}(" + idAlt + ")" + NOT_WORD);
        this.paragraph = Pattern.compile("^(" + idAlt + ")" + S + "*(?:\\([^()\"]*\\)" + S + "*)?" + SEP + S + "+");
        this.newBlockId = Pattern.compile("^(" + idAlt + ")" + NOT_WORD);
        this.mention = Pattern.compile("(?<![A-Za-z0-9])(" + idAlt + ")(?![A-Za-z0-9])");
        this.refs = Pattern.compile(
                "(?<![A-Za-z0-9])(?:" + LenientIds.PD + "|" + LenientIds.SDLC_BARE + "|" + idAlt + ")(?![A-Za-z0-9])");
    }

    /** One head-form hit: the id as written and the remainder of the matched line. */
    record FormMatch(String id, String rest) {
    }

    Optional<FormMatch> matchTable(String line) {
        Matcher m = table.matcher(line);
        if (!m.find()) {
            return Optional.empty();
        }
        String after = line.substring(m.end());
        int bar = after.indexOf('|');
        return Optional.of(new FormMatch(m.group(1), bar < 0 ? after : after.substring(0, bar)));
    }

    Optional<FormMatch> matchBullet(String line) {
        Matcher m = bullet.matcher(line);
        if (!m.find()) {
            return Optional.empty();
        }
        String tail = line.substring(m.end());
        Matcher sep = BULLET_SEP.matcher(tail);
        String rest = sep.find() ? tail.substring(sep.end()) : BULLET_LEAD.matcher(tail).replaceFirst("");
        return Optional.of(new FormMatch(m.group(1), rest));
    }

    Optional<FormMatch> matchHeading(String line) {
        Matcher m = heading.matcher(line);
        if (!m.find()) {
            return Optional.empty();
        }
        String tail = line.substring(m.end());
        Matcher sep = HEADING_SEP.matcher(tail);
        String rest = sep.find() ? tail.substring(sep.end()) : LEADING_WS.matcher(tail).replaceFirst("");
        return Optional.of(new FormMatch(m.group(1), rest));
    }

    Optional<FormMatch> matchParagraph(String line) {
        Matcher m = paragraph.matcher(line);
        if (!m.find()) {
            return Optional.empty();
        }
        return Optional.of(new FormMatch(m.group(1), line.substring(m.end())));
    }

    /** The four forms in priority order: table, heading, bullet, paragraph. */
    Optional<FormMatch> matchAny(String line) {
        Optional<FormMatch> hit = matchTable(line);
        if (hit.isEmpty()) {
            hit = matchHeading(line);
        }
        if (hit.isEmpty()) {
            hit = matchBullet(line);
        }
        if (hit.isEmpty()) {
            hit = matchParagraph(line);
        }
        return hit;
    }

    /** A boundary the continuation gather must not read across. */
    boolean looksLikeNewBlock(String line) {
        String trimmed = LenientText.trim(line);
        return trimmed.isEmpty()
                || HEADING_LINE.matcher(line).find()
                || TABLE_LINE.matcher(line).find()
                || BULLET_LINE.matcher(line).find()
                || newBlockId.matcher(trimmed).find();
    }

    String collectContent(List<String> lines, int startIdx, String firstRest) {
        StringBuilder b = new StringBuilder(LenientText.trim(firstRest));
        int i = startIdx + 1;
        int extra = 0;
        while (i < lines.size() && extra < MAX_CONTINUATION_LINES) {
            String line = lines.get(i);
            if (looksLikeNewBlock(line)) {
                break;
            }
            b.append(' ').append(LenientText.trim(line));
            extra++;
            i++;
        }
        String content = LenientText.trim(WS_RUN.matcher(b).replaceAll(" "));
        if (content.length() > MAX_CONTENT_LENGTH) {
            content = LenientText.trimEnd(content.substring(0, MAX_CONTENT_LENGTH)) + ELLIPSIS;
        }
        return content;
    }

    List<String> references(String text, String selfId) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = refs.matcher(text);
        while (m.find()) {
            String norm = LenientIds.normalize(m.group());
            if (!norm.equals(selfId)) {
                out.add(norm);
            }
        }
        return new ArrayList<>(out);
    }

    /** Questions open; every other type settles on capture. */
    static Status statusFor(String type) {
        return "question".equals(type) ? Status.OPEN : Status.SETTLED;
    }

    @Override
    public List<Entry> parse(Corpus corpus, List<String> files) {
        Map<String, Entry> byId = new LinkedHashMap<>();
        Map<String, List<String>> linesByFile = new LinkedHashMap<>();

        // Pass 1: structured forms, every file, first hit per id wins.
        for (String file : files) {
            List<String> lines = FencedBlocks.strip(corpus.lines(file));
            linesByFile.put(file, lines);
            for (int i = 0; i < lines.size(); i++) {
                Optional<FormMatch> hit = matchAny(lines.get(i));
                if (hit.isEmpty() || byId.containsKey(hit.get().id())) {
                    continue;
                }
                String id = hit.get().id();
                String type = LenientIds.typeOf(id, graph);
                String content = collectContent(lines, i, hit.get().rest());
                Entry entry = Entry.parsed(id, type, statusFor(type), Optional.empty(), LenientSlug.derive(content), content,
                        new SourceRef(file, i + 1), references(content, id), List.of())
                        .withProvenance(Provenance.DEFINED);
                byId.put(id, entry);
            }
        }

        // Pass 2: cited fallback, keyed to the first mention in file order then line order.
        for (String file : files) {
            List<String> lines = linesByFile.getOrDefault(file, List.of());
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                Matcher m = mention.matcher(line);
                while (m.find()) {
                    String id = m.group(1);
                    if (byId.containsKey(id)) {
                        continue;
                    }
                    String type = LenientIds.typeOf(id, graph);
                    String content = LenientText.trim(line);
                    if (content.length() > MAX_CITED_LENGTH) {
                        content = LenientText.trimEnd(content.substring(0, MAX_CITED_LENGTH)) + ELLIPSIS;
                    }
                    Entry entry = Entry.parsed(id, type, statusFor(type), Optional.empty(), LenientSlug.derive(content), content,
                            new SourceRef(file, i + 1), List.of(), List.of())
                            .withProvenance(Provenance.CITED);
                    byId.put(id, entry);
                }
            }
        }

        // Scan order; the fold sorts. Programme entries carry no edges, so applying the retraction
        // overlay before the fold gives the same result as after.
        return ProgrammeRetractions.apply(new ArrayList<>(byId.values()));
    }
}
