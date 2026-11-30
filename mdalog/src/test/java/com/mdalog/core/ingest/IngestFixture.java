package com.mdalog.core.ingest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * A fixture repo for {@link IngestOp} tests: the entries corpus fixture copied into a temp dir and
 * turned into a git checkout, so the write path finds a common dir for its mutex.
 */
final class IngestFixture {

    private IngestFixture() {
    }

    /** The corpus, copied and git-initialised. */
    static Path repo(Path tmp) throws Exception {
        Path src = Path.of("src/test/resources/fixtures/entries-corpus").toAbsolutePath().normalize();
        Files.createDirectories(tmp.resolve("docs"));
        for (String f : List.of("log.md", "sdlc-design.md", "tech-spec.md")) {
            Files.copy(src.resolve("docs").resolve(f), tmp.resolve("docs").resolve(f));
        }
        git(tmp, "init", "-q");
        git(tmp, "config", "user.email", "fixture@example.invalid");
        git(tmp, "config", "user.name", "fixture");
        git(tmp, "add", "-A");
        git(tmp, "commit", "-q", "-m", "fixture");
        return tmp;
    }

    private static void git(Path dir, String... args) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).directory(dir.toFile())
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        if (!p.waitFor(60, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IllegalStateException("git " + String.join(" ", args) + " timed out");
        }
        if (p.exitValue() != 0) {
            throw new IllegalStateException("git " + String.join(" ", args) + " exited " + p.exitValue());
        }
    }
}
