package com.mdalog.mcp;

import com.mdalog.core.query.IndexStore;
import com.mdalog.core.store.GraphStore;
import com.mdalog.mcp.contract.EntriesContract;
import com.mdalog.mcp.ops.EntriesOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * The {@code entries-corpus} fixture copied into a temp dir and made a git checkout, so the
 * git-grep ops have something to read and the write path finds a common dir for its mutex.
 */
public final class Fixture {

    public static final String WORKFLOW = "mcp-test-ABCDEF";

    private Fixture() {
    }

    /** The corpus, copied and git-initialised. */
    public static Path repo(Path tmp) throws Exception {
        Path src = Path.of(System.getProperty("entries.fixtures", "../mdalog/src/test/resources/fixtures"))
                .resolve("entries-corpus").toAbsolutePath().normalize();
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

    /** The op surface over a fixture repo, with the watcher and the dump timer left to the caller. */
    public static Wiring wiring(Path repo) {
        IndexStore.reset();
        McpProperties properties = new McpProperties();
        properties.setRepoRoot(repo);
        properties.setAskTimeoutMs(2_000);
        GraphStore store = new GraphStore(repo, Optional.empty());
        List<Map<String, Object>> published = new ArrayList<>();
        List<Map<String, Object>> asked = new ArrayList<>();
        AskRequestSender sender = new AskRequestSender(asked::add);
        EntriesOps ops = new EntriesOps(store, EntriesContract.pinned(), new WriteQueue(), new IdempotencyCache(),
                sender, properties, published::add);
        return new Wiring(repo, properties, store, ops, sender, published, asked);
    }

    public record Wiring(Path repo, McpProperties properties, GraphStore store, EntriesOps ops,
                         AskRequestSender askSender, List<Map<String, Object>> published,
                         List<Map<String, Object>> asked) {
    }

    static void git(Path dir, String... args) throws IOException, InterruptedException {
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
