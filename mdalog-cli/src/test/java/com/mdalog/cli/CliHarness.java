package com.mdalog.cli;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mdalog.core.query.QueryEnv;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Shared plumbing for the CLI tests: the in-repo fixture roots, a budgets-file reader, and a way to
 * run the CLI in-process with cwd and {@code MDALOG_REPO_ROOT} pinned.
 *
 * <p>{@code MDALOG_BIN=<path to an mdalog binary>} swaps the in-process run for that executable,
 * run as a process under the same cwd and environment, so a native image goes through the same
 * tests as the JVM build.
 */
final class CliHarness {

    record Exec(int exit, String out, String err) {
    }

    private CliHarness() {
    }

    static final Path FIXTURES = Path.of(System.getProperty("entries.fixtures", "../mdalog/src/test/resources/fixtures"))
            .toAbsolutePath().normalize();

    /** The named-query fixture root: a registry, three built indexes, one declared-but-unbuilt graph. */
    static Path fixtureRoot() {
        return FIXTURES.resolve("named-query");
    }

    /** The query budgets the budget tests run: one argv and one byte ceiling per form. */
    static Path pinnedBudgets() {
        return Path.of("src/test/resources/fixtures/query-budgets.json").toAbsolutePath().normalize();
    }

    /** The {@code MDALOG_BIN} binary when the release check points one at the tests, else empty. */
    static Optional<Path> binary() {
        String bin = System.getenv("MDALOG_BIN");
        if (bin == null || bin.isBlank()) {
            return Optional.empty();
        }
        Path p = Path.of(bin).toAbsolutePath().normalize();
        assertTrue(Files.isExecutable(p), "MDALOG_BIN is not an executable: " + p);
        return Optional.of(p);
    }

    /**
     * {@code mdalog <argv>} as the {@code MDALOG_BIN} process with cwd = {@code root} and
     * {@code MDALOG_REPO_ROOT} = root: the process-side twin of {@link #inProcess}.
     */
    static AddCommandTest.Run entries(Path bin, Path root, List<String> argv) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(bin.toString()));
        cmd.addAll(argv);
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(root.toFile());
        pb.environment().put("MDALOG_REPO_ROOT", root.toString());
        pb.environment().put("LC_ALL", "C.UTF-8");
        Exec e = run(pb);
        return new AddCommandTest.Run(e.exit(), e.out(), e.err());
    }

    /**
     * {@code mdalog <argv>} in-process through the shipped tree ({@link MdalogCli#run}) with cwd and
     * {@code MDALOG_REPO_ROOT} pinned at {@code root} for that one call. A dynamic test has no
     * per-test lifecycle to restore {@link QueryCommands#env} from, so this does it itself. With
     * {@code MDALOG_BIN} set, that binary runs instead.
     */
    static AddCommandTest.Run inProcess(Path root, List<String> argv) throws Exception {
        Optional<Path> bin = binary();
        if (bin.isPresent()) {
            return entries(bin.get(), root, argv);
        }
        Supplier<QueryEnv> saved = QueryCommands.env;
        QueryCommands.env = () -> QueryEnv.of(root, Optional.of(root.toString()));
        try {
            return new AddCommandTest.Run(argv.toArray(new String[0]));
        } finally {
            QueryCommands.env = saved;
        }
    }

    /** One {@code forms[]} / {@code documented_exceptions[]} entry of a budgets file: argv plus ceiling. */
    record Form(String form, List<String> argv, long maxBytes, boolean exception) {
        boolean dotted() {
            return argv.get(0).contains(".");
        }
    }

    /** Every form of a budgets file, {@code forms[]} then {@code documented_exceptions[]}. */
    static List<Form> forms(Path budgets) throws IOException {
        JsonNode doc = new ObjectMapper().readTree(Files.readAllBytes(budgets));
        List<Form> forms = new ArrayList<>();
        for (String array : List.of("forms", "documented_exceptions")) {
            JsonNode rows = doc.get(array);
            if (rows == null) {
                continue;
            }
            for (JsonNode f : rows) {
                List<String> argv = new ArrayList<>();
                f.get("argv").forEach(a -> argv.add(a.asText()));
                forms.add(new Form(f.get("form").asText(), argv, f.get("max_bytes").asLong(), !"forms".equals(array)));
            }
        }
        return forms;
    }

    private static Exec run(ProcessBuilder pb) throws Exception {
        return run(pb, new byte[0]);
    }

    /** Same, with bytes written to the child's stdin first. */
    static Exec run(ProcessBuilder pb, byte[] stdin) throws Exception {
        Process p = pb.start();
        try (var in = p.getOutputStream()) {
            in.write(stdin);
        }
        byte[][] err = new byte[1][];
        Thread drain = new Thread(() -> {
            try (var e = p.getErrorStream()) {
                err[0] = e.readAllBytes();
            } catch (IOException ex) {
                err[0] = new byte[0];
            }
        });
        drain.start();
        byte[] out;
        try (var o = p.getInputStream()) {
            out = o.readAllBytes();
        }
        assertTrue(p.waitFor(120, TimeUnit.SECONDS), "process timed out: " + pb.command());
        drain.join(10_000);
        return new Exec(p.exitValue(), new String(out, StandardCharsets.UTF_8), new String(err[0], StandardCharsets.UTF_8));
    }
}
