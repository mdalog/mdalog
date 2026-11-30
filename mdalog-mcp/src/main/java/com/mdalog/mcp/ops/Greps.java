package com.mdalog.mcp.ops;

import com.mdalog.core.io.GitFacade;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The git-grep reads behind {@code entries.occurrences} and {@code entries.referenced_in}, run
 * through {@link GitFacade} (argument arrays, no shell).
 *
 * <p>The ERE that selects candidate lines is looser than the scanner that extracts ids from them,
 * since a line the grep misses cannot be recovered later.
 */
public final class Greps {

    /** What goes to {@code git grep -E}: POSIX ERE, no word boundaries. */
    public static final String ENTRY_ID_ERE = "[DPQFTO]-[0-9]+|entry_[0-9a-f]{12}";

    /** The scanner that extracts ids from a matched line. */
    public static final Pattern ENTRY_ID_SCANNER = Pattern.compile("\\b(?:[DPQFTO]-\\d+|entry_[0-9a-f]{12})\\b");

    /** The surfaces, in the order occurrences sort by. */
    public static final List<String> SURFACE_ORDER = List.of("doc", "code", "test", "conv", "obs", "other");

    private static final Pattern TEST_PATH = Pattern.compile("(^|/)tests?/");
    private static final Pattern TEST_FILE = Pattern.compile("\\.(?:spec|test)\\.[a-z]+$", Pattern.CASE_INSENSITIVE);
    private static final Pattern CONV_FILE = Pattern.compile("\\.workflow/[^/]+/conversation\\.jsonl$");
    private static final Pattern OBS_FILE = Pattern.compile("\\.workflow/[^/]+/workflow-events\\.jsonl$");
    private static final Pattern CODE_EXT = Pattern.compile("\\.(?:ts|tsx|js|jsx|sh|py|mjs|cjs)$");

    private Greps() {
    }

    /** The surface a repo-relative path belongs to. */
    public static String classifyPath(String relPath) {
        if (CONV_FILE.matcher(relPath).find()) {
            return "conv";
        }
        if (OBS_FILE.matcher(relPath).find()) {
            return "obs";
        }
        if (TEST_PATH.matcher(relPath).find() || TEST_FILE.matcher(relPath).find()) {
            return "test";
        }
        if (CODE_EXT.matcher(relPath).find()) {
            return "code";
        }
        if (relPath.endsWith(".md")) {
            return "doc";
        }
        return "other";
    }

    /** Parses {@code path:line:text}, anchored on the first two colons. */
    public static Optional<Hit> parseGitGrepLine(String line) {
        int first = line.indexOf(':');
        if (first < 0) {
            return Optional.empty();
        }
        int second = line.indexOf(':', first + 1);
        if (second < 0) {
            return Optional.empty();
        }
        int n;
        try {
            n = Integer.parseInt(line.substring(first + 1, second));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
        if (n <= 0) {
            return Optional.empty();
        }
        return Optional.of(new Hit(line.substring(0, first), n, line.substring(second + 1)));
    }

    public record Hit(String path, int line, String text) {
    }

    /**
     * Every literal occurrence of {@code id} in the repository, each hit classified by
     * surface and stamped with the file's mtime, sorted by (surface order, path, line).
     */
    public static Map<String, Object> occurrences(GitFacade git, Path repoRoot, String id) {
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, Optional<String>> mtimes = new HashMap<>();
        for (String raw : git.grepLinesFixed(id)) {
            parseGitGrepLine(raw).ifPresent(hit -> {
                Map<String, Object> occ = new LinkedHashMap<>();
                occ.put("surface", classifyPath(hit.path()));
                occ.put("path", hit.path());
                occ.put("line", hit.line());
                occ.put("text", hit.text());
                mtimeIso(repoRoot, hit.path(), mtimes).ifPresent(ts -> occ.put("ts", ts));
                out.add(occ);
            });
        }
        out.sort(Comparator.comparing(Greps::sortKey));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("occurrences", List.copyOf(out));
        return result;
    }

    private static String sortKey(Map<String, Object> occ) {
        int idx = SURFACE_ORDER.indexOf(String.valueOf(occ.get("surface")));
        return "%02d\u0000%s\u0000%08d".formatted(idx, occ.get("path"), (Integer) occ.get("line"));
    }

    /**
     * Every entry id literally mentioned in {@code paths}, optionally as of a tree-ish. The caller
     * adds the {@code resolves} tag. An empty path list returns an empty result.
     */
    public static Refs referencedIn(GitFacade git, Path repoRoot, List<String> paths, Optional<String> ref) {
        List<Map<String, Object>> refs = new ArrayList<>();
        Map<String, List<Map<String, Object>>> byPath = new LinkedHashMap<>();
        if (paths.isEmpty()) {
            return new Refs(refs, byPath);
        }
        Map<String, Optional<String>> mtimes = new HashMap<>();
        String prefix = ref.map(r -> r + ":").orElse("");
        for (String raw : grepOrFail(git, ref, paths)) {
            String line = !prefix.isEmpty() && raw.startsWith(prefix) ? raw.substring(prefix.length()) : raw;
            Optional<Hit> parsed = parseGitGrepLine(line);
            if (parsed.isEmpty()) {
                continue;
            }
            Hit hit = parsed.get();
            String surface = classifyPath(hit.path());
            // mtime only means something for the work tree, not for a read at <ref>.
            Optional<String> ts = ref.isPresent() ? Optional.empty() : mtimeIso(repoRoot, hit.path(), mtimes);
            Matcher m = ENTRY_ID_SCANNER.matcher(hit.text());
            while (m.find()) {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("entry_id", m.group());
                r.put("path", hit.path());
                r.put("line", hit.line());
                r.put("text", hit.text());
                r.put("surface", surface);
                ts.ifPresent(v -> r.put("ts", v));
                refs.add(r);
                byPath.computeIfAbsent(hit.path(), k -> new ArrayList<>()).add(r);
            }
        }
        return new Refs(refs, byPath);
    }

    /**
     * Runs the grep and turns a git failure into invalid-args, naming an unknown ref when that is
     * the cause. An empty result would wrongly tell the caller nothing references the entry.
     */
    private static List<String> grepOrFail(GitFacade git, Optional<String> ref, List<String> paths) {
        try {
            return git.grepLinesExtended(ref, ENTRY_ID_ERE, paths);
        } catch (GitFacade.GitReadException e) {
            if (ref.isPresent() && !git.refExists(ref.get())) {
                throw new EntriesOpException("invalid_args", "unknown ref: " + ref.get(),
                        Map.of("ref", ref.get(), "exit_code", e.exitCode()));
            }
            throw new EntriesOpException("invalid_args", "git grep failed: " + e.getMessage(),
                    Map.of("exit_code", e.exitCode()));
        }
    }

    /**
     * The flat hits and the same hits grouped by path, in git grep order (paths sorted, lines
     * ascending).
     */
    public record Refs(List<Map<String, Object>> refs, Map<String, List<Map<String, Object>>> byPath) {
    }

    private static Optional<String> mtimeIso(Path repoRoot, String relPath, Map<String, Optional<String>> cache) {
        return cache.computeIfAbsent(relPath, p -> {
            try {
                BasicFileAttributes a = Files.readAttributes(repoRoot.resolve(p), BasicFileAttributes.class);
                return Optional.of(Instant.ofEpochMilli(a.lastModifiedTime().toMillis()).toString());
            } catch (IOException e) {
                return Optional.empty();
            }
        });
    }
}
