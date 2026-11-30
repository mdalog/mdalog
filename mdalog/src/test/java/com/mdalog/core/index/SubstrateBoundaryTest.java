package com.mdalog.core.index;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.Fixtures;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.identity.SidecarSequence;
import com.mdalog.core.inputs.AliasRegister;
import com.mdalog.core.inputs.AliasRegisterAudit;
import com.mdalog.core.inputs.IdentitySidecar;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.io.GitFacade;
import com.mdalog.core.io.MemorySink;
import com.mdalog.core.mint.LegacyNumberMinter;
import com.mdalog.core.write.AddRequest;
import com.mdalog.core.write.EntryWriter;
import com.mdalog.core.write.Ulids;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Random;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The read boundary: {@code mdalog} opens nothing outside the graph's declared
 * {@code sources}, its {@code shardDir}, the identity sidecars, the workflow substrate, the
 * registry file and the annotations file it is handed. Every open goes through {@link Corpus},
 * so a recording wrapper sees all of them.
 */
class SubstrateBoundaryTest {

    /** Records every path a build reads or lists. */
    static final class Spy implements Corpus {
        final Corpus inner;
        final List<String> reads = new ArrayList<>();
        final List<String> listings = new ArrayList<>();

        Spy(Corpus inner) {
            this.inner = inner;
        }

        @Override
        public boolean isFile(String relPath) {
            reads.add(relPath);
            return inner.isFile(relPath);
        }

        @Override
        public List<String> lines(String relPath) {
            reads.add(relPath);
            return inner.lines(relPath);
        }

        @Override
        public Optional<List<String>> linesAt(Path absolute) {
            reads.add(absolute.toString());
            return inner.linesAt(absolute);
        }

        @Override
        public List<String> filesIn(String relDir, String suffix) {
            listings.add(relDir);
            return inner.filesIn(relDir, suffix);
        }

        @Override
        public List<String> dirsIn(String relDir) {
            listings.add(relDir);
            return inner.dirsIn(relDir);
        }

        @Override
        public Optional<List<String>> gitTracked(String pathspec) {
            listings.add("git:" + pathspec);
            return inner.gitTracked(pathspec);
        }

        @Override
        public List<String> findNamed(String fileName) {
            listings.add("walk:" + fileName);
            return inner.findNamed(fileName);
        }
    }

    @Test
    void sdlcBuildOpensOnlyTheDeclaredSurfaces(@TempDir Path tmp) throws Exception {
        Path annotations = tmp.resolve("annotations.json");
        Files.writeString(annotations, "{\"annotations\":[]}");
        Spy spy = new Spy(new FileCorpus(Fixtures.dir("entries-corpus")));
        var graph = GraphRegistry.load(spy).resolve(Optional.empty());
        IndexBuilder.build(graph, spy, Instant.EPOCH, Optional.of(annotations));

        List<String> allowedPrefixes = new ArrayList<>(graph.sources());
        allowedPrefixes.add(graph.shardDir() + "/");
        allowedPrefixes.add(IdentitySidecar.dir() + "/");
        allowedPrefixes.add(".workflow/");
        allowedPrefixes.add(GraphRegistry.CONFIG_FILE);
        allowedPrefixes.add(annotations.toString());

        assertTrue(spy.reads.contains(GraphRegistry.CONFIG_FILE), "registry read through the corpus");
        assertTrue(spy.reads.contains(annotations.toString()), "annotations read through the corpus");
        assertTrue(spy.reads.containsAll(graph.sources()));
        for (String read : spy.reads) {
            assertTrue(allowedPrefixes.stream().anyMatch(read::startsWith), "opened outside the boundary: " + read);
        }
        for (String listed : spy.listings) {
            assertTrue(listed.equals(graph.shardDir()) || listed.equals(IdentitySidecar.dir())
                    || listed.equals(".workflow") || listed.startsWith("git:") || listed.startsWith("walk:workflow-events"),
                    "listed outside the boundary: " + listed);
        }
    }

    /**
     * The write path's reads stay inside the same fence: the legacy minter scans the declared
     * sources and the shard dir, the sequence source reads one sidecar, the alias register reads its
     * own file. Git is consulted only through {@link GitFacade}, the one permitted read outside the
     * corpus.
     */
    @Test
    void writePathReadsOnlySourcesShardsSidecarsRegisterAndGit() {
        Spy spy = new Spy(new FileCorpus(Fixtures.dir("entries-corpus")));
        var graph = GraphRegistry.load(spy).resolve(Optional.empty());
        List<String> gitCalls = new ArrayList<>();
        GitFacade git = new GitFacade(Fixtures.dir("entries-corpus")) {
            @Override
            protected Optional<String> run(String... args) {
                gitCalls.add(String.join(" ", args));
                return Optional.empty(); // not shallow, no base ref, no common dir
            }
        };
        new LegacyNumberMinter(spy, git, Map.of(), s -> { }).nextId(graph, "D");
        new SidecarSequence(spy).nextSeq("some-workflow-01ABCD");
        AliasRegister.load(spy, graph);

        List<String> allowedPrefixes = new ArrayList<>(graph.sources());
        allowedPrefixes.add(graph.shardDir() + "/");
        allowedPrefixes.add(IdentitySidecar.dir() + "/");
        allowedPrefixes.add(AliasRegister.pathFor(graph));
        allowedPrefixes.add(GraphRegistry.CONFIG_FILE);
        assertTrue(spy.reads.contains(AliasRegister.pathFor(graph)));
        assertTrue(spy.reads.contains(IdentitySidecar.dir() + "/some-workflow-01ABCD.jsonl"));
        for (String read : spy.reads) {
            assertTrue(allowedPrefixes.stream().anyMatch(read::startsWith), "opened outside the boundary: " + read);
        }
        for (String listed : spy.listings) {
            assertTrue(listed.equals(graph.shardDir()), "listed outside the boundary: " + listed);
        }
        for (String call : gitCalls) {
            assertTrue(call.startsWith("rev-parse ") || call.startsWith("grep "), "git call outside the read set: " + call);
        }
    }

    /**
     * The read boundary on the whole write: a {@code --supersede} run through {@link EntryWriter},
     * whose preflight snapshot folds the graph, reads sources, the shard dir, the identity sidecars
     * and its own workflow dir and nothing else (no {@code .workflow/*}/{@code meta.json} walk, no
     * {@code workflow-events.jsonl} glob, no {@code git ls-files}, no annotations). Git only through
     * {@link GitFacade}.
     */
    @Test
    void supersedeWriteReadsOnlySourcesShardsSidecarsAndItsOwnWorkflow() {
        String wf = "boundary-wf-ABCDEF";
        Spy spy = new Spy(new FileCorpus(Fixtures.dir("entries-corpus")));
        var graph = GraphRegistry.load(spy).resolve(Optional.empty());
        List<String> gitCalls = new ArrayList<>();
        GitFacade git = new GitFacade(Fixtures.dir("entries-corpus")) {
            @Override
            protected Optional<String> run(String... args) {
                gitCalls.add(String.join(" ", args));
                return Optional.empty();
            }
        };
        MemorySink sink = new MemorySink();
        Clock clock = Clock.fixed(Instant.parse("2026-09-10T12:00:00Z"), ZoneOffset.UTC);
        EntryWriter writer = new EntryWriter(spy, sink, (w, seq, content) -> "entry_0123456789ab", new SidecarSequence(spy),
                new LegacyNumberMinter(spy, git, Map.of(), s -> { }), new Ulids(clock, new Random(1)), clock, Optional.empty());
        // D-3 resolves to the fold's D-03: the snapshot keeps the superset id normalisation.
        EntryWriter.Result r = writer.write(graph, false, AddRequest.of("decision", "x", wf).withSupersede("D-3", "why"));
        assertTrue(sink.files.get(graph.shardDir() + "/" + wf + ".md").contains("| " + r.id() + " | supersedes D-3: why. x | — | @supersedes(D-3) |"));

        List<String> allowedPrefixes = new ArrayList<>(graph.sources());
        allowedPrefixes.add(graph.shardDir() + "/");
        allowedPrefixes.add(IdentitySidecar.dir() + "/");
        allowedPrefixes.add(".workflow/" + wf + "/");
        allowedPrefixes.add(GraphRegistry.CONFIG_FILE);
        assertTrue(spy.reads.containsAll(graph.sources()), "the snapshot folded the sources");
        for (String read : spy.reads) {
            assertTrue(allowedPrefixes.stream().anyMatch(read::startsWith), "opened outside the boundary: " + read);
        }
        for (String listed : spy.listings) {
            assertTrue(listed.equals(graph.shardDir()) || listed.equals(IdentitySidecar.dir()),
                    "listed outside the boundary: " + listed);
        }
        for (String call : gitCalls) {
            assertTrue(call.startsWith("rev-parse ") || call.startsWith("grep "), "git call outside the read set: " + call);
        }
    }

    /**
     * The {@code mdalog alias-register check} surface: the audit reads the register and the graph's
     * identity sidecars, and nothing else (no shard, no source, no git).
     */
    @Test
    void aliasRegisterAuditReadsOnlyTheRegisterAndTheSidecars() {
        Spy spy = new Spy(new FileCorpus(Fixtures.dir("entries-corpus")));
        var graph = GraphRegistry.load(spy).resolve(Optional.empty());
        String identityDir = AliasRegisterAudit.identityDirFor(graph);
        AliasRegister register = AliasRegister.load(spy, AliasRegister.pathFor(graph));
        var identities = AliasRegisterAudit.identities(spy, identityDir, graph);
        AliasRegisterAudit.problems(register.records(), identities);
        AliasRegisterAudit.unassigned(register.records(), identities);

        assertEquals(IdentitySidecar.DEFAULT_DIR, identityDir, "dirname(shardDir)/entry-identity, as build-entries.sh derives it");
        for (String read : spy.reads) {
            assertTrue(read.equals(GraphRegistry.CONFIG_FILE) || read.equals(AliasRegister.pathFor(graph))
                            || read.startsWith(identityDir + "/"),
                    "opened outside the boundary: " + read);
        }
        for (String listed : spy.listings) {
            assertTrue(listed.equals(identityDir), "listed outside the boundary: " + listed);
        }
    }
}
