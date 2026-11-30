package com.mdalog.core.mint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.io.GitFacade;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The number allocator for a graph that mints numbered ids (pdlc), on {@code git init} corpora: the
 * scan, the floor from the base ref, the shallow refusal and the
 * {@code MDALOG_ALLOW_STALE} / {@code MDALOG_BASE_REF} environment.
 */
class LegacyNumberMinterTest {

    static final GraphDef PDLC = new GraphDef("pdlc", "PD-", Map.of("decision", "D", "question", "Q"),
            List.of("docs/product/pdlc.md"), "docs/product/log", "index/entries.pdlc.json", Optional.empty());

    @Test
    void definedNumbersAreScannedFromSourcesAndShards() {
        String text = String.join("\n",
                "| PD-D-01 | table row |",
                "- PD-D-02 bullet",
                "**PD-D-03** bold",
                "| **PD-D-04** | bold in a row |",
                "Prose citing PD-D-90 mid-line is a reference, not a definition.",
                "| PD-D-999 | the sentinel |",
                "```",
                "| PD-D-77 | fenced example |",
                "```",
                "| PD-D-100 | wide number |",
                "| PD-D-5x | not a number boundary |",
                "| PD-Q-50 | another type |");
        assertEquals(List.of(1, 2, 3, 4, 100), LegacyNumberMinter.definedNumbers(text, "PD-D"));
        assertEquals(List.of(50), LegacyNumberMinter.definedNumbers(text, "PD-Q"));
        assertEquals(List.of(), LegacyNumberMinter.definedNumbers(text, "D"));
    }

    @Test
    void nextIdIsMaxOfScanAndFloorPlusOne(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp, "| PD-D-03 | a |\n", "| PD-D-05 | shard |\n");
        List<String> warnings = new ArrayList<>();
        LegacyNumberMinter minter = minter(repo, Map.of(), warnings);
        assertEquals(0, minter.floorFor(PDLC, "D"));      // no origin/main yet
        assertEquals("PD-D-06", minter.nextId(PDLC, "D"));
        assertEquals("PD-Q-01", minter.nextId(PDLC, "Q"));
        assertTrue(warnings.isEmpty());
    }

    @Test
    void floorRisesPastTheBaseRefWhenTheCheckoutIsBehind(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp, "| PD-D-03 | a |\n", "");
        String behind = git(repo, "rev-parse", "HEAD").strip();
        Files.writeString(repo.resolve("docs/product/log/other.md"), "| PD-D-09 | landed on main |\n");
        git(repo, "add", ".");
        git(repo, "commit", "-qm", "main moved on");
        git(repo, "update-ref", "refs/remotes/origin/main", "HEAD");
        git(repo, "checkout", "-q", behind);
        List<String> warnings = new ArrayList<>();
        LegacyNumberMinter minter = minter(repo, Map.of(), warnings);
        assertEquals(9, minter.floorFor(PDLC, "D"));
        assertEquals("PD-D-10", minter.nextId(PDLC, "D"));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("origin/main defines PD-D-9")), warnings.toString());

        // MDALOG_ALLOW_STALE=1 keeps the local floor and says so.
        warnings.clear();
        LegacyNumberMinter stale = minter(repo, Map.of("MDALOG_ALLOW_STALE", "1"), warnings);
        assertEquals(0, stale.floorFor(PDLC, "D"));
        assertEquals("PD-D-04", stale.nextId(PDLC, "D"));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("NOT raising the floor past PD-D-9")), warnings.toString());

        // MDALOG_BASE_REF names another register.
        git(repo, "checkout", "-q", "-b", "release", behind);
        Files.createDirectories(repo.resolve("docs/product/log")); // checkout dropped the emptied shard dir
        Files.writeString(repo.resolve("docs/product/log/rel.md"), "| PD-D-020 | padded on the release ref |\n");
        git(repo, "add", ".");
        git(repo, "commit", "-qm", "release");
        git(repo, "checkout", "-q", behind);
        warnings.clear();
        LegacyNumberMinter release = minter(repo, Map.of("MDALOG_BASE_REF", "release"), warnings);
        assertEquals(20, release.floorFor(PDLC, "D"));
        assertEquals("PD-D-21", release.nextId(PDLC, "D"));
    }

    @Test
    void noWarningWhenTheRemoteTopIdIsPresentLocallyEvenUncommitted(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp, "| PD-D-03 | a |\n", "");
        git(repo, "update-ref", "refs/remotes/origin/main", "HEAD");
        Files.writeString(repo.resolve("docs/product/log/new.md"), "| PD-D-04 | just written, untracked |\n");
        List<String> warnings = new ArrayList<>();
        LegacyNumberMinter minter = minter(repo, Map.of(), warnings);
        assertEquals("PD-D-05", minter.nextId(PDLC, "D"));
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void highWaterMarkIsReadFromTheCommonDirAndAdvancedByReserve(@TempDir Path tmp) throws Exception {
        Path repo = repo(tmp, "| PD-D-03 | a |\n", "");
        Path hwm = repo.resolve(".git/mdalog/hwm/PD_D");
        Files.createDirectories(hwm.getParent());
        Files.writeString(hwm, "15\n");
        LegacyNumberMinter minter = minter(repo, Map.of(), new ArrayList<>());
        assertEquals(15, minter.floorFor(PDLC, "D"));
        assertEquals("PD-D-16", minter.nextId(PDLC, "D"));
        minter.reserve(PDLC, "D", 16);
        assertEquals("16\n", Files.readString(hwm));
        assertEquals("PD-D-17", minter.nextId(PDLC, "D"));
        Files.writeString(hwm, "garbage\n");
        assertEquals(0, minter.floorFor(PDLC, "D"));
    }

    @Test
    void refusesOnAShallowCloneUnlessStaleIsAllowed(@TempDir Path tmp) throws Exception {
        Path origin = repo(tmp, "| PD-D-03 | a |\n", "");
        git(origin, "commit", "-q", "--allow-empty", "-m", "two");
        Path shallow = tmp.resolve("shallow");
        git(tmp, "clone", "-q", "--depth", "1", "file://" + origin, shallow.toString());
        assertTrue(new GitFacade(shallow).isShallow());
        assertFalse(new GitFacade(origin).isShallow());

        List<String> warnings = new ArrayList<>();
        LegacyNumberMinter strict = minter(shallow, Map.of(), warnings);
        MintException e = assertThrows(MintException.class, strict::refuseIfShallow);
        assertEquals("{\"error\":\"refusing to mint from a shallow clone\",\"details\":{\"why\":\"the local shard scan cannot see "
                + "origin/main, so both the next free ID and whether this decision already exists are unknowable\","
                + "\"fix\":\"git fetch --unshallow\",\"override\":\"MDALOG_ALLOW_STALE=1\"}}", e.stderrLine());
        assertEquals("PD-D-04", strict.nextId(PDLC, "D"), "the mint itself is a separate step; the guard runs first in the writer");

        LegacyNumberMinter lenient = minter(shallow, Map.of("MDALOG_ALLOW_STALE", "1"), warnings);
        lenient.refuseIfShallow();
        assertEquals("PD-D-04", lenient.nextId(PDLC, "D"));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("SHALLOW clone anyway")), warnings.toString());
        assertFalse(new GitFacade(origin).isShallow());
        minter(origin, Map.of(), warnings).refuseIfShallow(); // a full clone passes silently
    }

    @Test
    void outsideAnyCheckoutTheFloorAndTheHighWaterMarkLiveUnderDocs(@TempDir Path tmp) throws Exception {
        Files.createDirectories(tmp.resolve("docs/product/log"));
        Files.writeString(tmp.resolve("docs/product/pdlc.md"), "| PD-D-07 | a |\n");
        LegacyNumberMinter minter = new LegacyNumberMinter(new FileCorpus(tmp), noGit(tmp), Map.of(), s -> { });
        assertEquals(tmp.resolve("docs/hwm/PD_D"), minter.highWaterFile("PD-D"), "the high-water file lives under <docs>/hwm/<prefix>");
        assertEquals(0, minter.floorFor(PDLC, "D"));
        assertEquals("PD-D-08", minter.nextId(PDLC, "D"));
        minter.reserve(PDLC, "D", 8);
        assertEquals("8\n", Files.readString(tmp.resolve("docs/hwm/PD_D")));
        assertEquals(8, minter.floorFor(PDLC, "D"), "the mark is read back from the same place the mutex lives");
        Files.writeString(tmp.resolve("docs/product/pdlc.md"), "| PD-D-01 | a |\n");
        assertEquals("PD-D-09", minter.nextId(PDLC, "D"), "the floor outlives the scan");
    }

    @Test
    void reserveIsBestEffortOnAnUnwritableHighWaterDir(@TempDir Path tmp) throws Exception {
        Files.createDirectories(tmp.resolve("docs/hwm"));
        Files.setPosixFilePermissions(tmp.resolve("docs/hwm"), PosixFilePermissions.fromString("r-xr-xr-x"));
        assumeFalse(Files.isWritable(tmp.resolve("docs/hwm")), "chmod is ineffective here (root)");
        try {
            List<String> warnings = new ArrayList<>();
            LegacyNumberMinter minter = new LegacyNumberMinter(new FileCorpus(tmp), noGit(tmp), Map.of(), warnings::add);
            minter.reserve(PDLC, "D", 8); // best effort: a failed write of the high-water file is a warning, not an error
            assertFalse(Files.exists(tmp.resolve("docs/hwm/PD_D")));
            assertEquals(1, warnings.size(), warnings.toString());
            assertTrue(warnings.get(0).startsWith("mdalog add: could not record the high-water mark at " + tmp.resolve("docs/hwm/PD_D")), warnings.get(0));
        } finally {
            Files.setPosixFilePermissions(tmp.resolve("docs/hwm"), PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    @Test
    void anExplicitCoordDirIsWhereTheMarkGoes(@TempDir Path tmp) throws Exception {
        Files.createDirectories(tmp.resolve("docs/product/log"));
        Files.writeString(tmp.resolve("docs/product/pdlc.md"), "| PD-D-07 | a |\n");
        LegacyNumberMinter minter = new LegacyNumberMinter(new FileCorpus(tmp), noGit(tmp), Map.of(), s -> { }, tmp.resolve("coord"));
        minter.reserve(PDLC, "D", 8);
        assertEquals("8\n", Files.readString(tmp.resolve("coord/hwm/PD_D")));
        assertEquals(8, minter.floorFor(PDLC, "D"));
    }

    /** A scope that is not a git checkout: every git question goes unanswered. */
    private static GitFacade noGit(Path root) {
        return new GitFacade(root) {
            @Override
            protected Optional<String> run(String... args) {
                return Optional.empty();
            }
        };
    }

    private static LegacyNumberMinter minter(Path repo, Map<String, String> env, List<String> warnings) {
        return new LegacyNumberMinter(new FileCorpus(repo), new GitFacade(repo), env, warnings::add);
    }

    /** A committed corpus with one declared source and (optionally) one shard. */
    private static Path repo(Path tmp, String sourceText, String shardText) throws Exception {
        Path repo = tmp.resolve("repo");
        Files.createDirectories(repo.resolve("docs/product/log"));
        Files.writeString(repo.resolve("docs/product/pdlc.md"), sourceText);
        if (!shardText.isEmpty()) {
            Files.writeString(repo.resolve("docs/product/log/wf-1.md"), shardText);
        }
        git(repo, "init", "-q");
        git(repo, "config", "user.email", "test@example.invalid");
        git(repo, "config", "user.name", "test");
        git(repo, "add", ".");
        git(repo, "commit", "-qm", "corpus");
        return repo;
    }

    private static String git(Path dir, String... args) throws Exception {
        String[] cmd = new String[args.length + 1];
        cmd[0] = "git";
        System.arraycopy(args, 0, cmd, 1, args.length);
        Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes());
        if (p.waitFor() != 0) {
            throw new IllegalStateException("git " + String.join(" ", args) + " failed: " + out);
        }
        return out;
    }
}
