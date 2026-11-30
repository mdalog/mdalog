package com.mdalog.core.mint;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.io.GitFacade;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mints numbered ids for graphs not keyed by content address:
 * {@code max(highestDefined(sources + shardDir/*.md), floor) + 1}, zero-padded to two digits.
 * Only definitions count (a line-start id, optionally after {@code "| "}, {@code "- "} or
 * {@code "**"}), outside fenced code blocks, and the sentinel 999 is ignored.
 *
 * <p>The floor is this machine's high-water mark for the prefix ({@code <coordDir>/hwm/<prefix>},
 * next to the lock), raised to the highest table-row id on the base ref ({@code MDALOG_BASE_REF},
 * default {@code origin/main}) unless {@code MDALOG_ALLOW_STALE=1}. A missing base ref adds nothing.
 *
 * <p>{@link #refuseIfShallow} is separate from {@link #nextId} because the writer runs it right
 * after the flag checks, before anything else.
 */
public final class LegacyNumberMinter implements NumberMinter, MintFloor {

    public static final int SENTINEL_NUMBER = 999;
    public static final String DEFAULT_BASE_REF = "origin/main";
    public static final String ENV_ALLOW_STALE = "MDALOG_ALLOW_STALE";
    public static final String ENV_BASE_REF = "MDALOG_BASE_REF";
    /** The base ref is searched under the literal {@code docs} pathspec, whatever the graph declares. */
    static final String BASE_REF_PATHSPEC = "docs";

    private static final Pattern FENCE = Pattern.compile("^\\s*```");

    private final Corpus corpus;
    private final GitFacade git;
    private final Map<String, String> env;
    private final Consumer<String> warnings;
    private final Path coordDir;

    public LegacyNumberMinter(Corpus corpus, GitFacade git) {
        this(corpus, git, System.getenv(), s -> { });
    }

    /** The coord dir derived by {@link #coordDirFor}: the git common dir's {@code mdalog}, else {@code <root>/docs}. */
    public LegacyNumberMinter(Corpus corpus, GitFacade git, Map<String, String> env, Consumer<String> warnings) {
        this(corpus, git, env, warnings, coordDirFor(git));
    }

    /** @param coordDir where the high-water marks live ({@code <coordDir>/hwm/<prefix>}), the lock's dir */
    public LegacyNumberMinter(Corpus corpus, GitFacade git, Map<String, String> env, Consumer<String> warnings,
                              Path coordDir) {
        this.corpus = corpus;
        this.git = git;
        this.env = env;
        this.warnings = warnings;
        this.coordDir = coordDir;
    }

    /** The coordination dir: {@code <git common dir>/mdalog}, or {@code <root>/docs} outside a checkout. */
    public static Path coordDirFor(GitFacade git) {
        return git.commonDir().map(c -> c.resolve("mdalog")).orElse(git.root().resolve("docs"));
    }

    /** The full id prefix the row grammar expects before {@code -NN}: {@code "D"}, {@code "PD-D"}. */
    public static String prefix(GraphDef graph, String typeLetter) {
        return graph.idPrefix() + typeLetter;
    }

    private String baseRef() {
        String ref = env.get(ENV_BASE_REF);
        return ref == null || ref.isEmpty() ? DEFAULT_BASE_REF : ref;
    }

    private boolean allowStale() {
        return "1".equals(env.get(ENV_ALLOW_STALE));
    }

    /**
     * A shallow clone cannot see the register, so the next free number is unknown. Refuses unless
     * {@code MDALOG_ALLOW_STALE=1}, which turns it into a warning. The error text always names
     * {@code origin/main}, whatever the base ref is.
     *
     * @throws MintException exit 3, {@code refusing to mint from a shallow clone}
     */
    public void refuseIfShallow() {
        if (!git.isShallow()) {
            return;
        }
        if (allowStale()) {
            warnings.accept("mdalog add: MDALOG_ALLOW_STALE=1 — minting from a SHALLOW clone anyway. The register "
                    + "is not visible from here, so this ID may already be taken and this decision may already exist.");
            return;
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("why", "the local shard scan cannot see origin/main, so both the next free ID and whether "
                + "this decision already exists are unknowable");
        details.put("fix", "git fetch --unshallow");
        details.put("override", "MDALOG_ALLOW_STALE=1");
        throw new MintException("refusing to mint from a shallow clone", details);
    }

    @Override
    public int floorFor(GraphDef graph, String typeLetter) {
        String prefix = prefix(graph, typeLetter);
        int floor = highWaterMark(prefix).orElse(0);
        String ref = baseRef();
        if (!git.refExists(ref)) {
            return floor;
        }
        // A line-start `| <PREFIX>-NN |`, zero padding stripped.
        Pattern row = Pattern.compile("^\\| " + prefix + "-0*([0-9]+) \\|.*");
        int remoteMax = -1;
        for (String line : git.grepAtRef(ref, "^\\| " + prefix + "-[0-9]+ \\|", BASE_REF_PATHSPEC)) {
            Matcher m = row.matcher(line);
            if (m.matches()) {
                remoteMax = Math.max(remoteMax, Integer.parseInt(m.group(1)));
            }
        }
        if (remoteMax <= floor) {
            return floor;
        }
        if (allowStale()) {
            warnings.accept("mdalog add: MDALOG_ALLOW_STALE=1 — NOT raising the floor past " + prefix + "-" + remoteMax
                    + " on " + ref + "; the ID minted here may collide with it.");
            return floor;
        }
        // Includes untracked files, so a shard written but not yet committed counts.
        if (!git.grepWorkTree("^\\| " + prefix + "-0*" + remoteMax + " \\|", BASE_REF_PATHSPEC)) {
            warnings.accept("mdalog add: " + ref + " defines " + prefix + "-" + remoteMax + ", which this checkout "
                    + "does not have — raising the mint floor past it so the ID is not handed out twice. "
                    + "This checkout is behind; consider rebasing.");
        }
        return remoteMax;
    }

    /** The mint alone; the writer calls {@link #refuseIfShallow} earlier. */
    @Override
    public String nextId(GraphDef graph, String typeLetter) {
        String prefix = prefix(graph, typeLetter);
        int n = Math.max(highestDefined(graph, prefix), floorFor(graph, typeLetter)) + 1;
        return prefix + "-" + (n < 10 ? "0" : "") + n;
    }

    /**
     * Writes a minted number as this machine's high-water mark for the prefix. Best effort: a
     * failure only warns.
     */
    public void reserve(GraphDef graph, String typeLetter, int number) {
        Path file = highWaterFile(prefix(graph, typeLetter));
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, number + "\n", StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            warnings.accept("mdalog add: could not record the high-water mark at " + file + " (" + e
                    + "); the id was minted, but this checkout's floor will not remember it.");
        }
    }

    /** {@code <coordDir>/hwm/<prefix with non-alphanumerics as _>}. */
    public Path highWaterFile(String prefix) {
        return coordDir.resolve("hwm").resolve(prefix.replaceAll("[^A-Za-z0-9]", "_"));
    }

    private Optional<Integer> highWaterMark(String prefix) {
        Path file = highWaterFile(prefix);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            String first = Files.readAllLines(file, StandardCharsets.UTF_8).stream().findFirst().orElse("");
            return first.matches("[0-9]+") ? Optional.of(Integer.parseInt(first)) : Optional.empty();
        } catch (IOException | NumberFormatException e) {
            return Optional.empty();
        }
    }

    /** The highest defined number over the graph's declared sources plus every shard; 0 when none. */
    int highestDefined(GraphDef graph, String prefix) {
        List<String> files = new ArrayList<>(graph.sources());
        files.addAll(corpus.markdownIn(graph.shardDir()));
        int max = 0;
        for (String file : files) {
            if (!corpus.isFile(file)) {
                continue; // a declared source may be absent
            }
            for (int n : definedNumbers(String.join("\n", corpus.lines(file)), prefix)) {
                max = Math.max(max, n);
            }
        }
        return max;
    }

    /** The numbers defined for a prefix: line-start definitions outside fences, sentinel excluded. */
    static List<Integer> definedNumbers(String text, String prefix) {
        Pattern re = Pattern.compile("^(?:\\| |- )?(?:\\*\\*)?" + Pattern.quote(prefix) + "-(\\d+)\\b", Pattern.MULTILINE);
        List<Integer> nums = new ArrayList<>();
        Matcher m = re.matcher(stripFencedBlocks(text));
        while (m.find()) {
            int n = Integer.parseInt(m.group(1));
            if (n != SENTINEL_NUMBER) {
                nums.add(n);
            }
        }
        return nums;
    }

    /** Removes fenced code blocks: a line whose first non-space content is a fence toggles it. */
    static String stripFencedBlocks(String text) {
        StringBuilder out = new StringBuilder(text.length());
        boolean inFence = false;
        boolean first = true;
        for (String line : text.split("\n", -1)) {
            if (FENCE.matcher(line).find()) {
                inFence = !inFence;
                continue;
            }
            if (!inFence) {
                if (!first) {
                    out.append('\n');
                }
                out.append(line);
                first = false;
            }
        }
        return out.toString();
    }
}
