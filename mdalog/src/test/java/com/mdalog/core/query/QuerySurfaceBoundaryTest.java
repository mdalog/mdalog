package com.mdalog.core.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.query.named.IndexLoader;
import com.mdalog.core.query.named.NamedQueryCatalogue;
import com.mdalog.core.query.named.NamedQueryRunner;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The read boundary of the query surface: a sub-command or a named query opens
 * {@code mdalog.config.json} and index files only (the registry's declared {@code index} paths
 * and the {@code --entries} file). Every open goes through {@link IndexFiles}, so a recording
 * implementation sees all of them, existence checks included. Runs over the named-query fixture
 * root (three built indexes, one declared but unbuilt graph).
 */
class QuerySurfaceBoundaryTest {

    static final Path FIXTURE = Path.of("src/test/resources/fixtures/named-query").toAbsolutePath().normalize();

    /** Records every path stat'ed or read. */
    static final class Spy implements IndexFiles {
        final List<Path> touched = new ArrayList<>();

        @Override
        public Optional<Stat> stat(Path file) {
            touched.add(file);
            return FILESYSTEM.stat(file);
        }

        @Override
        public byte[] read(Path file) throws IOException {
            touched.add(file);
            return FILESYSTEM.read(file);
        }
    }

    private Spy spy;

    @BeforeEach
    void install() {
        spy = new Spy();
        IndexFiles.install(spy);
        IndexStore.reset();
        IndexLoader.reset();
    }

    @AfterEach
    void restore() {
        IndexFiles.install(IndexFiles.FILESYSTEM);
        IndexStore.reset();
        IndexLoader.reset();
    }

    static QueryResult run(String... argv) {
        QueryEnv env = QueryEnv.of(FIXTURE, Optional.of(FIXTURE.toString()));
        return new QueryDispatcher(env, NamedQueryCatalogue::names, NamedQueryRunner::dispatch).run(List.of(argv));
    }

    /** The registry file plus every declared index path (built or not) and the default index. */
    static Set<Path> allowed() {
        Set<Path> ok = new TreeSet<>();
        ok.add(FIXTURE.resolve(GraphRegistry.CONFIG_FILE));
        ok.add(FIXTURE.resolve(QueryDispatcher.DEFAULT_MDALOG_FILE));
        QueryRegistry reg = QueryRegistry.load(QueryEnv.of(FIXTURE, Optional.of(FIXTURE.toString())));
        for (String gid : reg.ids()) {
            reg.indexAbs(gid).ifPresent(ok::add);
        }
        return ok;
    }

    private void assertInside(Set<Path> allowed) {
        for (Path p : spy.touched) {
            assertTrue(allowed.contains(p.toAbsolutePath().normalize()), "opened outside the boundary: " + p);
        }
    }

    @Test
    void byIdMissWithCrossGraphFallbackReadsTheRegistryAndTwoIndexes() {
        QueryResult r = run("by-id", "PD-D-01", "--no-links");
        assertEquals(0, r.exitCode(), r.stderr());
        assertTrue(r.stdout().startsWith("{\n  \"id\": \"PD-D-01\""), r.stdout());
        assertInside(allowed());
        assertTrue(spy.touched.contains(FIXTURE.resolve(GraphRegistry.CONFIG_FILE)), "the registry, for the owning graph");
        assertTrue(spy.touched.contains(FIXTURE.resolve("index/entries.json")), "the default index, the miss");
        assertTrue(spy.touched.contains(FIXTURE.resolve("index/entries.pdlc.json")), "the owning graph's index");
    }

    @Test
    void referencingUnionReadsEveryDeclaredIndexThatExistsAndNothingElse() {
        QueryResult r = run("referencing", "D-01", "--ids");
        assertEquals(0, r.exitCode(), r.stderr());
        assertInside(allowed());
        assertTrue(spy.touched.contains(FIXTURE.resolve("index/clusters.pdlc.json")), "the union widens over every built graph");
        assertTrue(spy.touched.contains(FIXTURE.resolve("index/entries.ru.json")), "an unbuilt index is stat'ed, never read");
    }

    @Test
    void aNamedQueryReadsTheEntriesFileOnlyAndACrossGraphOneTheRegistryToo() {
        QueryResult r = run("entries.by-type", "type=decision", "--entries", "index/entries.pdlc.json");
        assertEquals(0, r.exitCode(), r.stderr());
        assertEquals(Set.of(FIXTURE.resolve("index/entries.pdlc.json")), new TreeSet<>(spy.touched), "no registry, no other index");
        spy.touched.clear();
        QueryResult union = run("entries.retractions");
        assertEquals(0, union.exitCode(), union.stderr());
        assertInside(allowed());
        assertTrue(spy.touched.contains(FIXTURE.resolve(GraphRegistry.CONFIG_FILE)));
    }
}
