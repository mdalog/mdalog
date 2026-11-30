package com.mdalog.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.mdalog.core.TreeDiff;
import com.mdalog.core.io.Json;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * The conformance corpus under {@code conformance/}, replayed through the real command tree and
 * strict-diffed against each case's recorded golden. It is {@code scripts/conformance.sh} as a
 * JUnit test; the script remains the way to run the corpus through a native binary
 * ({@code MDALOG_ENGINE_BIN}).
 *
 * <p>The corpus keeps retired and malformed row shapes that a real log sheds as it matures. A
 * golden is never refreshed from a failing build to make it pass.
 */
class ConformanceCorpusTest {

    /**
     * The corpus root, found by walking up from the working directory: surefire runs with the
     * module dir as cwd, a plain {@code mvn} at the reactor root with the repo root.
     */
    private static Path corpusRoot() {
        Path p = Path.of("").toAbsolutePath();
        for (int i = 0; i < 4 && p != null; i++, p = p.getParent()) {
            Path c = p.resolve("conformance");
            if (Files.isDirectory(c)) {
                return c;
            }
        }
        throw new IllegalStateException("conformance corpus not found above " + Path.of("").toAbsolutePath());
    }

    private static List<Path> cases() throws IOException {
        try (Stream<Path> s = Files.list(corpusRoot())) {
            return s.filter(Files::isDirectory).sorted().toList();
        }
    }

    /**
     * Copies the corpus out of this repository before building it. The event-log scan asks
     * {@code git ls-files} first, so a corpus read in place would be enumerated relative to the repo
     * root and would not reproduce the golden; a temp dir takes the glob fallback the goldens were
     * generated on.
     */
    private static void copyCorpus(Path from, Path to) throws IOException {
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) throws IOException {
                if (dir.getFileName().toString().equals("expected")) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                Files.createDirectories(to.resolve(from.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes a) throws IOException {
                if (!file.getFileName().toString().equals("case.json")) {
                    Files.copy(file, to.resolve(from.relativize(file).toString()));
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    @TestFactory
    Stream<DynamicTest> everyCaseReproducesItsGolden() throws IOException {
        return cases().stream().map(dir -> DynamicTest.dynamicTest(dir.getFileName().toString(), () -> runCase(dir)));
    }

    private void runCase(Path caseDir) throws Exception {
        Map<String, Object> spec = Json.asObject(Json.parse(caseDir.resolve("case.json")), "case.json");
        String graph = (String) spec.get("graph");
        int expectExit = (Integer) spec.get("expect_exit");
        Path golden = caseDir.resolve((String) spec.get("golden"));
        assertTrue(Files.isRegularFile(golden),
                () -> "golden missing: " + golden + " — every case needs its recorded golden");

        Path work = Files.createTempDirectory("entries-conformance-");
        try {
            copyCorpus(caseDir, work);
            Path out = work.resolve("out.json");
            List<String> args = new ArrayList<>(List.of("build"));
            if (graph != null) {
                args.addAll(List.of("--graph", graph));
            }
            args.addAll(List.of("--scope", work.toString(), "--out", out.toString()));
            AddCommandTest.Run run = new AddCommandTest.Run(args.toArray(String[]::new));

            assertEquals(expectExit, run.exit, () -> "exit code; stderr was:\n" + run.err);
            if (expectExit != 0) {
                assertErrorEnvelope(golden, run, work);
                return;
            }

            Map<String, Object> expected = Json.asObject(Json.parse(golden), "golden");
            Map<String, Object> actual = Json.asObject(Json.parse(out), "actual");
            actual.remove("generated_at"); // a timestamp, not behaviour; scripts/conformance.sh strips it too

            // Per id first, because "the envelope differs" is not a usable failure message.
            List<String> orderExpected = ids(expected);
            List<String> orderActual = ids(actual);
            Map<String, Object> byIdExpected = byId(expected);
            Map<String, Object> byIdActual = byId(actual);
            List<String> problems = new ArrayList<>();
            // A keyed map keeps the last of a repeated id, so repeats are reported on their own.
            problems.addAll(duplicates("expected", orderExpected));
            problems.addAll(duplicates("port", orderActual));
            Set<String> ids = new LinkedHashSet<>(byIdExpected.keySet());
            ids.addAll(byIdActual.keySet());
            for (String id : ids) {
                Object e = byIdExpected.get(id);
                Object a = byIdActual.get(id);
                if (e == null) {
                    problems.add(id + ": the build produced an entry the golden does not have: " + Json.compact(a));
                } else if (a == null) {
                    problems.add(id + ": the build dropped an entry the golden has: " + Json.compact(e));
                } else {
                    String diff = TreeDiff.firstDiff(e, a, "entries[" + id + "]");
                    if (diff != null) {
                        problems.add(diff + "\n    expected: " + Json.compact(e) + "\n    actual:   " + Json.compact(a));
                    }
                }
            }
            if (!problems.isEmpty()) {
                fail("UNEXPECTED=" + problems.size() + " against " + golden.getFileName() + "\n  "
                        + String.join("\n  ", problems));
            }

            // Every entry matches by id, so only the emission order is left to check. It is part of
            // the output, and the keyed comparison above cannot see it.
            if (!orderExpected.equals(orderActual)) {
                fail(firstOrderDifference(orderExpected, orderActual));
            }

            // Then the envelope outside .entries: counts, source_files, forward_references and
            // near_miss_definitions all move independently of any single entry.
            expected.remove("entries");
            actual.remove("entries");
            String envelopeDiff = TreeDiff.firstDiff(expected, actual, "");
            if (envelopeDiff != null) {
                fail("envelope differs outside .entries at " + envelopeDiff
                        + "\n  expected: " + Json.compact(expected) + "\n  actual:   " + Json.compact(actual));
            }
        } finally {
            deleteRecursively(work);
        }
    }

    /**
     * A failing case is pinned on its error envelope, which is the whole observable result. The
     * scope path is a temp dir, so the golden carries {@code "<scope>"} in its place.
     */
    private static void assertErrorEnvelope(Path golden, AddCommandTest.Run run, Path work) throws Exception {
        String envelopeLine = null;
        for (String line : run.err.split("\n")) {
            String t = line.trim();
            if (t.startsWith("{")) {
                envelopeLine = t;
            }
        }
        assertNotNull(envelopeLine, () -> "no JSON error envelope on stderr:\n" + run.err);
        Map<String, Object> actual = Json.asObject(Json.parse(envelopeLine.replace(work.toString(), "<scope>")),
                "error envelope");
        Map<String, Object> expected = Json.asObject(Json.parse(golden), "golden");
        String diff = TreeDiff.firstDiff(expected, actual, "");
        if (diff != null) {
            fail("error envelope differs at " + diff
                    + "\n  expected: " + Json.compact(expected) + "\n  actual:   " + Json.compact(actual));
        }
    }

    private static Set<String> typesIn(Map<String, Object> declared, String bucket) {
        Set<String> types = new LinkedHashSet<>();
        for (Object e : Json.asArray(declared.get(bucket), bucket)) {
            types.add((String) Json.asObject(e, "entry").get("type"));
        }
        return types;
    }

    private static Map<String, Object> byId(Map<String, Object> envelope) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Object b : Json.asArray(envelope.getOrDefault("entries", List.of()), "entries")) {
            out.put((String) Json.asObject(b, "entry").get("id"), b);
        }
        return out;
    }

    private static List<String> ids(Map<String, Object> envelope) {
        List<String> out = new ArrayList<>();
        for (Object b : Json.asArray(envelope.getOrDefault("entries", List.of()), "entries")) {
            out.add((String) Json.asObject(b, "entry").get("id"));
        }
        return out;
    }

    private static List<String> duplicates(String side, List<String> ids) {
        Set<String> seen = new LinkedHashSet<>();
        Set<String> repeated = new LinkedHashSet<>();
        for (String id : ids) {
            if (!seen.add(id)) {
                repeated.add(id);
            }
        }
        return repeated.stream().map(id -> id + ": the " + side + " emits this id more than once").toList();
    }

    private static String firstOrderDifference(List<String> expected, List<String> actual) {
        int n = Math.max(expected.size(), actual.size());
        for (int i = 0; i < n; i++) {
            String o = i < expected.size() ? expected.get(i) : "END";
            String p = i < actual.size() ? actual.get(i) : "END";
            if (!o.equals(p)) {
                return "entry order differs at index " + i + ": expected " + o + ", actual " + p;
            }
        }
        throw new IllegalArgumentException("the two id sequences are equal");
    }

    private static void deleteRecursively(Path root) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                Files.delete(f);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException {
                Files.delete(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /**
     * Every edge type declared in {@code conformance/edge-types.json} appears as a source token
     * somewhere in the corpus and survives into a golden as a relationship.
     *
     * <p>{@code ratified} and {@code held_for_scrutiny} are counted separately (13 and 4), so a type
     * dropped from one bucket cannot pass unnoticed; moving a type between buckets is fine as long as
     * both counts are updated.
     */
    @Test
    void everyDeclaredEdgeTypeReachesAGolden() throws Exception {
        Map<String, Object> declared = Json.asObject(
                Json.parse(corpusRoot().resolve("edge-types.json")), "edge-types.json");
        Set<String> ratified = typesIn(declared, "ratified");
        Set<String> heldForScrutiny = typesIn(declared, "held_for_scrutiny");
        assertEquals(13, ratified.size(), "ratified");
        assertEquals(4, heldForScrutiny.size(), "held_for_scrutiny");
        Set<String> want = new LinkedHashSet<>(ratified);
        want.addAll(heldForScrutiny);

        Set<String> seen = new LinkedHashSet<>();
        for (Path caseDir : cases()) {
            Path expected = caseDir.resolve("expected");
            if (!Files.isDirectory(expected)) {
                continue;
            }
            try (Stream<Path> s = Files.list(expected)) {
                for (Path g : s.filter(p -> p.getFileName().toString().startsWith("entries")).toList()) {
                    Map<String, Object> env = Json.asObject(Json.parse(g), "golden");
                    for (Object b : Json.asArray(env.getOrDefault("entries", List.of()), "entries")) {
                        Map<String, Object> entry = Json.asObject(b, "entry");
                        for (Object r : Json.asArray(entry.getOrDefault("relationships", List.of()), "relationships")) {
                            seen.add((String) Json.asObject(r, "edge").get("type"));
                        }
                    }
                }
            }
        }
        Set<String> missing = new LinkedHashSet<>(want);
        missing.removeAll(seen);
        assertTrue(missing.isEmpty(), () -> "declared edge types with no source token in the corpus: " + missing);
        assertTrue(seen.contains("invented-type"),
                "and one type outside the declared vocabulary, since the grammar admits any [a-z][a-z-]* token");
    }

    /**
     * {@code @retracts(entry,type,target)} is the only three-argument form in the grammar, with an
     * excision pass and a documented drop-on-malformed behaviour. Both shapes are pinned here,
     * parsed from source tokens.
     */
    @Test
    void retractsIsExercisedWellFormedAndMalformed() throws Exception {
        String source = Files.readString(corpusRoot().resolve("sdlc/docs/log.md"));
        assertTrue(source.contains("@retracts(D-30,supersedes,D-29)"), "a well-formed triple");
        assertTrue(source.contains("@retracts(D-30,supersedes)"), "two arguments");
        assertTrue(source.contains("@retracts(D-30,supersedes,D-29,extra)"), "four arguments");
        assertTrue(source.contains("@retracts(nope,supersedes,D-29)"), "a non-id first argument");
        assertTrue(source.contains("@retracts(D-30,superseded_by,D-29)"), "an underscore-spelled type");

        Map<String, Object> env = Json.asObject(
                Json.parse(corpusRoot().resolve("sdlc/expected/entries.json")), "golden");
        Map<String, Object> entries = byId(env);
        List<Object> wellFormed = Json.asArray(
                Json.asObject(entries.get("D-31"), "entry").get("relationships"), "relationships");
        assertEquals(1, wellFormed.size());
        Map<String, Object> edge = Json.asObject(wellFormed.get(0), "edge");
        assertEquals("retracts", edge.get("type"));
        assertEquals("D-30", edge.get("entry"));
        assertEquals("supersedes", edge.get("edge_type"));
        assertEquals("D-29", edge.get("target"));

        for (String id : List.of("D-32", "D-33", "D-34", "D-35", "D-36")) {
            assertFalse(Json.asObject(entries.get(id), "entry").containsKey("relationships"),
                    id + ": a malformed triple must be dropped silently");
        }
        // The retraction tombstones D-30's supersession, so D-29 keeps its own status.
        assertEquals("settled", Json.asObject(entries.get("D-29"), "entry").get("status"));
        assertFalse(Json.asObject(entries.get("D-29"), "entry").containsKey("superseded_by"));
    }

    /** The retired underscore spelling is prose on every row shape and every reader. */
    @Test
    void theRetiredUnderscoreSpellingIsProseOnBothRowShapes() throws Exception {
        Map<String, Object> entries = byId(Json.asObject(
                Json.parse(corpusRoot().resolve("sdlc/expected/entries.json")), "golden"));

        // Canonical row: the gate never hands the cell to the scanner.
        assertFalse(Json.asObject(entries.get("D-19"), "entry").containsKey("relationships"),
                "D-19 carries only @derived_from(D-01)");
        // Name-stripped principle row: the scanner sees the cell unconditionally, so the scanner
        // itself has to treat the spelling as prose, not only the gate.
        assertFalse(Json.asObject(entries.get("P-04"), "entry").containsKey("relationships"),
                "P-04 carries only @derived_from(D-01) in its own cell");
        // And it drops only itself.
        List<Object> rel = Json.asArray(
                Json.asObject(entries.get("D-20"), "entry").get("relationships"), "relationships");
        assertEquals(1, rel.size());
        assertEquals("supports", Json.asObject(rel.get(0), "edge").get("type"));
    }
}
