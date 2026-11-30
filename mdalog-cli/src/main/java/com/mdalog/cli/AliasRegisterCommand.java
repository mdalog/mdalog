package com.mdalog.cli;

import com.mdalog.core.config.ConfigException;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.inputs.AliasRegister;
import com.mdalog.core.inputs.AliasRegisterAudit;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.io.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Unmatched;

/**
 * {@code mdalog alias-register <check|resolve|path|paths>}: the read verbs of the alias register,
 * with JSON envelopes and exit codes (0 ok, 1 check failed or resolve miss, 2 invocation, 3 infra).
 *
 * <pre>
 * mdalog alias-register check   [--graph &lt;id&gt; | --all] [--coverage]
 * mdalog alias-register resolve &lt;entry_hash|ALIAS&gt; [--graph &lt;id&gt;]
 * mdalog alias-register path    [--graph &lt;id&gt;]
 * mdalog alias-register paths
 * </pre>
 *
 * <p>Isolation flags: {@code --config &lt;mdalog.config.json&gt;}, {@code --identity-dir &lt;dir&gt;},
 * {@code --register &lt;file&gt;}; {@code MDALOG_IDENTITY_DIR} is honoured as everywhere else.
 *
 * <p>There is no {@code assign}: CI assigns the alias in merge order at landing, and invoking it
 * is an invocation error that says so. {@code --all} runs every declared graph in id order and
 * ranks the exit codes, so a failure in one graph is not masked by a clean later one.
 */
@Command(name = "alias-register",
        description = "Read the alias register: check it against the sidecars, resolve an id, print its path.")
public final class AliasRegisterCommand implements Callable<Integer> {

    @Unmatched
    List<String> argv = new ArrayList<>();

    @Override
    public Integer call() {
        List<String> args = new ArrayList<>(argv);
        String command = args.isEmpty() ? "" : args.remove(0);

        String graph = "";
        String configFlag = null;
        String identityDirFlag = Optional.ofNullable(System.getenv("MDALOG_IDENTITY_DIR")).orElse("");
        String registerFlag = "";
        Path scope = null;
        boolean all = false;
        boolean coverage = false;
        List<String> positional = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            String arg = args.get(i);
            String value = i + 1 < args.size() ? args.get(i + 1) : "";
            switch (arg) {
                case "--graph" -> {
                    graph = value;
                    i++;
                }
                case "--config" -> {
                    configFlag = value;
                    i++;
                }
                case "--identity-dir" -> {
                    identityDirFlag = value;
                    i++;
                }
                case "--register" -> {
                    registerFlag = value;
                    i++;
                }
                case "--scope" -> {
                    scope = Path.of(value);
                    i++;
                }
                case "--all" -> all = true;
                case "--dry-run" -> {
                    // Parsed so the flag is not an "unknown argument"; it only ever meant anything
                    // to `assign`, which this command does not have.
                }
                case "--coverage" -> coverage = true;
                default -> {
                    if (arg.startsWith("-")) {
                        return fail(2, "unknown argument '" + arg + "'", null);
                    }
                    positional.add(arg);
                }
            }
        }

        // --register names one file, so pairing it with --all would point every graph at it and
        // merge namespaces that must stay apart. Checked before the verb is dispatched, so it
        // answers whatever the verb is.
        if (all && !registerFlag.isEmpty()) {
            return fail(2, "--all and --register are mutually exclusive (one file cannot hold every graph)", null);
        }

        Path configPath = configFlag != null
                ? Path.of(configFlag).toAbsolutePath().normalize()
                : (scope == null ? Path.of("") : scope).toAbsolutePath().normalize().resolve(GraphRegistry.CONFIG_FILE);
        if (configFlag != null && !Files.isReadable(configPath)) {
            return fail(3, "config not readable", details("path", configFlag));
        }
        Path root = configPath.getParent();
        FileCorpus corpus = new FileCorpus(root);
        GraphRegistry registry;
        try {
            // Without a config the built-in registry stands in.
            registry = GraphRegistry.load(corpus);
        } catch (ConfigException e) {
            return fail(2, e.getMessage(), null);
        }

        try {
            switch (command) {
                case "check" -> {
                    if (all) {
                        int worst = 0;
                        for (String id : sorted(registry.graphIds())) {
                            worst = Math.max(worst, check(corpus, root, registry, id, identityDirFlag, registerFlag, coverage));
                        }
                        return worst;
                    }
                    return check(corpus, root, registry, graph, identityDirFlag, registerFlag, coverage);
                }
                case "resolve" -> {
                    return resolve(corpus, root, registry, graph, registerFlag, positional);
                }
                case "path" -> {
                    GraphDef def = graphOf(registry, graph);
                    System.out.println(registerPath(root, def, registerFlag));
                    return 0;
                }
                case "paths" -> {
                    TreeSet<String> paths = new TreeSet<>(FileCorpus.C_ORDER);
                    for (String id : registry.graphIds()) {
                        paths.add(AliasRegister.pathFor(registry.graph(id).orElseThrow()));
                    }
                    paths.forEach(System.out::println);
                    return 0;
                }
                case "assign" -> {
                    return fail(2, "assign is CI's, not the CLI's: the alias register is append-only and "
                            + "assigned at landing. This command reads it.", null);
                }
                case "", "-h", "--help" -> {
                    System.out.print(HELP);
                    return command.isEmpty() ? 2 : 0;
                }
                default -> {
                    return fail(2, "unknown command '" + command + "'", null);
                }
            }
        } catch (Refusal e) {
            return fail(e.code, e.getMessage(), e.details);
        }
    }

    /** {@code check}: the envelope on stdout, exit 1 when it found anything. */
    private int check(FileCorpus corpus, Path root, GraphRegistry registry, String graph, String identityDir,
                      String register, boolean coverage) {
        GraphDef def = graphOf(registry, graph);
        String registerPath = registerPath(root, def, register);
        AliasRegister reg;
        try {
            reg = AliasRegister.load(corpus, registerPath);
        } catch (IllegalArgumentException e) {
            throw new Refusal(3, "register is not valid JSONL", details("path", registerPath));
        }
        List<Map<String, Object>> identities =
                AliasRegisterAudit.identities(corpus, identityDir(root, def, identityDir), def);
        List<Map<String, Object>> problems = AliasRegisterAudit.problems(reg.records(), identities);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schema_version", 1);
        out.put("ok", problems.isEmpty());
        out.put("graph", def.id());
        out.put("register", registerPath);
        out.put("aliases", reg.records().size());
        out.put("identities_seen", identities.size());
        out.put("problems", problems);
        if (coverage) {
            List<Map<String, Object>> unassigned = AliasRegisterAudit.unassigned(reg.records(), identities);
            out.put("unassigned", unassigned);
            out.put("unassigned_count", unassigned.size());
        }
        System.out.println(Json.compact(out));
        return problems.isEmpty() ? 0 : 1;
    }

    /** {@code resolve}: address to alias and back, exit 1 on a miss. */
    private int resolve(FileCorpus corpus, Path root, GraphRegistry registry, String graph, String register,
                        List<String> positional) {
        GraphDef def = graphOf(registry, graph);
        String query = positional.isEmpty() ? "" : positional.get(0);
        if (query.isEmpty()) {
            throw new Refusal(2, "resolve needs an entry_<hash> or an alias", null);
        }
        String registerPath = registerPath(root, def, register);
        AliasRegister reg;
        try {
            reg = AliasRegister.load(corpus, registerPath);
        } catch (IllegalArgumentException e) {
            throw new Refusal(3, "register is not valid JSONL", details("path", registerPath));
        }
        Optional<String> answer = AliasRegisterAudit.ADDRESS.matcher(query).matches()
                ? reg.aliasOf(query) : reg.addressOf(query);
        if (answer.isEmpty()) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("query", query);
            d.put("graph", def.id());
            throw new Refusal(1, "not in the alias register", d);
        }
        System.out.println(answer.get());
        return 0;
    }

    /** {@code --graph} or the registry's default; an id the registry does not declare is exit 2. */
    private static GraphDef graphOf(GraphRegistry registry, String graph) {
        try {
            return registry.resolve(graph.isEmpty() ? Optional.empty() : Optional.of(graph));
        } catch (ConfigException e) {
            throw new Refusal(2, "unknown graph", details("graph", graph.isEmpty() ? GraphRegistry.SDLC : graph));
        }
    }

    /** {@code --register} verbatim (printed as given), else {@link AliasRegister#pathFor} under the root. */
    private static String registerPath(Path root, GraphDef graph, String override) {
        return override.isEmpty() ? root.resolve(AliasRegister.pathFor(graph)).toString() : override;
    }

    /** {@code --identity-dir} / {@code MDALOG_IDENTITY_DIR}, else {@code dirname(shardDir)/entry-identity}. */
    private static String identityDir(Path root, GraphDef graph, String override) {
        return override.isEmpty() ? root.resolve(AliasRegisterAudit.identityDirFor(graph)).toString() : override;
    }

    private static List<String> sorted(List<String> ids) {
        return ids.stream().sorted(FileCorpus.C_ORDER).toList();
    }

    /** A refusal: the error envelope on stderr and the exit code. */
    static final class Refusal extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final int code;
        final transient Map<String, Object> details;

        Refusal(int code, String message, Map<String, Object> details) {
            super(message, null, false, false);
            this.code = code;
            this.details = details;
        }
    }

    static final String HELP = """
            mdalog alias-register — the alias register.

            An entry's IDENTITY is the content-address computed at emit time; the human-citable
            `D-NN` is an ALIAS, assigned at landing and recorded in the register:

              {"identity":"entry_449734a24df5","alias":"D-253","type":"decision","source":"mirrored"}

            This command READS that register. Assignment stays with CI.

            Usage:
              mdalog alias-register check   [--graph <id> | --all] [--coverage]
              mdalog alias-register resolve <entry_hash|ALIAS> [--graph <id>]
              mdalog alias-register path    [--graph <id>]
              mdalog alias-register paths

            Isolation: --config <mdalog.config.json> · --identity-dir <dir> · --register <file>
            (MDALOG_IDENTITY_DIR is honoured too).

            Exit: 0 ok - 1 check failed / resolve miss - 2 invocation error - 3 infra error
            """;

    private static Map<String, Object> details(String key, Object value) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put(key, value);
        return d;
    }

    private static int fail(int code, String error, Map<String, Object> details) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("error", error);
        if (details != null) {
            out.put("details", details);
        }
        System.err.println(Json.compact(out));
        return code;
    }
}
