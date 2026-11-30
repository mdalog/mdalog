package com.mdalog.core.query.named;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mdalog.core.query.QueryDispatcher;
import com.mdalog.core.query.QueryEnv;
import com.mdalog.core.query.QueryResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * Every named query, {@code --list}, the param normalisation and the exit-2 / exit-3 failure
 * paths against the fixture root {@code fixtures/named-query}. The bytes in {@code cases.json}
 * were recorded there with jq 1.7, cwd and {@code MDALOG_REPO_ROOT} both at the fixture root,
 * which this test reproduces through {@link QueryEnv}. Each case runs through
 * {@link QueryDispatcher} with {@link NamedQueryRunner#dispatch} as its hook, as the CLI does;
 * stdout, stderr and the exit code must all match.
 */
class NamedQueryGoldenTest {

    static final Path FIXTURE = Path.of("src/test/resources/fixtures/named-query").toAbsolutePath().normalize();

    record Case(String name, List<String> argv, int exit, String stdout, String stderr) {
    }

    static List<Case> cases() throws Exception {
        JsonNode root = new ObjectMapper().readTree(Files.readAllBytes(FIXTURE.resolve("cases.json")));
        List<Case> out = new ArrayList<>();
        for (JsonNode c : root) {
            List<String> argv = new ArrayList<>();
            c.get("argv").forEach(a -> argv.add(a.asText()));
            out.add(new Case(c.get("name").asText(), argv, c.get("exit").asInt(), c.get("stdout").asText(), c.get("stderr").asText()));
        }
        return out;
    }

    static QueryResult run(List<String> argv) {
        QueryEnv env = QueryEnv.of(FIXTURE, Optional.of(FIXTURE.toString()));
        return new QueryDispatcher(env, NamedQueryCatalogue::names, NamedQueryRunner::dispatch).run(argv);
    }

    @TestFactory
    List<DynamicTest> everyRecordedCaseMatchesItsGoldenByteForByte() throws Exception {
        List<DynamicTest> tests = new ArrayList<>();
        for (Case c : cases()) {
            tests.add(DynamicTest.dynamicTest(c.name() + "  " + String.join(" ", c.argv()), () -> {
                QueryResult r = run(c.argv());
                assertEquals(c.stdout(), r.stdout(), "stdout");
                assertEquals(c.stderr(), r.stderr(), "stderr");
                assertEquals(c.exit(), r.exitCode(), "exit code");
            }));
        }
        return tests;
    }

    @Test
    void theRecordedCasesCoverEveryCatalogueEntryAndEveryExitCode() throws Exception {
        Set<String> queries = new TreeSet<>();
        Set<Integer> exits = new TreeSet<>();
        for (Case c : cases()) {
            c.argv().stream().filter(a -> a.contains(".") && !a.startsWith("--") && !a.contains("=")).findFirst().ifPresent(queries::add);
            exits.add(c.exit());
        }
        assertTrue(queries.containsAll(NamedQueryCatalogue.names()), "uncovered: " + queries);
        assertEquals(Set.of(0, 2, 3), exits);
    }

    @Test
    void catalogueIsTheThirteenInListOrder() {
        assertEquals(List.of("entries.by-status", "entries.by-tag", "entries.by-type", "entries.derives-from-chain", "entries.occurrences-of",
                "entries.open-questions", "entries.references-of", "entries.retractions", "entries.supersession-chain",
                "clusters.get", "clusters.list", "clusters.members", "clusters.of-entry"), NamedQueryCatalogue.names());
        assertEquals(13, NamedQueryCatalogue.all().size());
        for (NamedQuery q : NamedQueryCatalogue.all()) {
            assertEquals(q.params().isEmpty(), q.missingParamMessage().isEmpty(), q.name() + ": a param has a compile-error text");
        }
    }
}
