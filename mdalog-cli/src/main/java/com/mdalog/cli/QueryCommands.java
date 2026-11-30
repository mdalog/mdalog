package com.mdalog.cli;

import com.mdalog.core.query.QueryArgs;
import com.mdalog.core.query.QueryDispatcher;
import com.mdalog.core.query.QueryEnv;
import com.mdalog.core.query.QueryRegistry;
import com.mdalog.core.query.QueryResult;
import com.mdalog.core.query.named.NamedQueryCatalogue;
import com.mdalog.core.query.named.NamedQueryRunner;
import picocli.CommandLine.Command;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Unmatched;
import picocli.CommandLine;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * The query sub-commands of the {@code mdalog} tree ({@code graphs}, {@code by-id}, {@code by-type},
 * {@code by-status}, {@code referencing}, {@code referenced-by}, {@code relationships},
 * {@code relating-to}). picocli only names the sub-command; the arguments go to
 * {@link QueryDispatcher} untouched, so flag order and the later-wins rule are the dispatcher's.
 *
 * <p>{@link #register} also installs the root fallback: an invocation the root cannot parse (a flag
 * before the sub-command, {@code mdalog --list}, an unknown or dotted name) runs through the
 * dispatcher with the original argv and gets its envelopes and exit codes. The dotted names are
 * {@link Forward}s too ({@link NamedQueryCommands#register}).
 */
public final class QueryCommands {

    /** The {@code --list} / usage catalogue of named queries. */
    public static volatile Supplier<List<String>> namedQueryCatalogue = NamedQueryCatalogue::names;

    /** Dotted names that reach the dispatcher after the index guard; a test may set it. */
    public static volatile QueryDispatcher.NamedQueryHook namedQueryHook = QueryCommands::dispatchNamed;

    /** The process environment, overridable by a test (cwd and {@code MDALOG_REPO_ROOT} cannot be set in-process). */
    public static volatile Supplier<QueryEnv> env = QueryEnv::fromSystem;

    private QueryCommands() {
    }

    /** Adds the eight sub-commands and the root fallback. */
    public static void register(CommandLine root) {
        for (String name : QueryDispatcher.SUB_COMMANDS) {
            root.addSubcommand(name, new CommandLine(new Forward(name)));
        }
        CommandLine.IParameterExceptionHandler previous = root.getParameterExceptionHandler();
        root.setParameterExceptionHandler((ParameterException ex, String[] args) -> {
            if (ex.getCommandLine() == root || ex.getCommandLine().getCommand() instanceof Forward) {
                return run(args);
            }
            return previous.handleParseException(ex, args);
        });
    }

    /**
     * A dotted name that reached the dispatcher, as its own sub-command or through the root fallback:
     * the named-query runner over the index and registry the dispatcher resolved. An unknown name
     * stays empty so the dispatcher answers with its {@code unknown named query} envelope.
     */
    static Optional<QueryResult> dispatchNamed(String name, List<String> params, QueryArgs args, String entriesFile, Path file,
                                               Supplier<QueryRegistry> registry) {
        return NamedQueryRunner.dispatch(name, params, args, entriesFile, file, registry);
    }

    /** The bare invocation: the catalogue on stderr, exit 2. */
    public static int missingSubCommand() {
        return run(new String[0]);
    }

    /** Runs one argv through the dispatcher and prints its result (stdout as UTF-8 bytes). */
    public static int run(String... argv) {
        QueryDispatcher d = new QueryDispatcher(env.get(), namedQueryCatalogue, namedQueryHook);
        QueryResult r = d.run(Arrays.asList(argv));
        emit(System.out, r.stdout());
        emit(System.err, r.stderr());
        return r.exitCode();
    }

    private static void emit(PrintStream to, String text) {
        if (!text.isEmpty()) {
            to.writeBytes(text.getBytes(StandardCharsets.UTF_8));
            to.flush();
        }
    }

    /**
     * One query sub-command or named query: collects every argument after its name (no options, no
     * help mixin, since {@code --help} is the dispatcher's to answer) and forwards
     * {@code [name] + args}.
     */
    @Command(hidden = false, description = "Query sub-command (see `mdalog` with no arguments for the catalogue).")
    static final class Forward implements Callable<Integer> {
        private final String name;

        @Unmatched
        List<String> rest = new ArrayList<>();

        Forward(String name) {
            this.name = name;
        }

        @Override
        public Integer call() {
            List<String> argv = new ArrayList<>();
            argv.add(name);
            argv.addAll(rest);
            return run(argv.toArray(new String[0]));
        }
    }
}
