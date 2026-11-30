package com.mdalog.cli;

import java.util.concurrent.Callable;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * {@code mdalog}, the picocli front end. It is not Spring Boot because of the per-call cold-start
 * budget. Exit codes: 0 ok, 1 violations, 2 invocation error, 3 infra error. Only {@link #main}
 * exits the process; every command returns its code, so a test can run the tree in-process.
 */
@Command(name = "mdalog",
        mixinStandardHelpOptions = true,
        versionProvider = MdalogVersionProvider.class,
        description = "mdalog: an append-only Markdown log of typed entries.",
        subcommands = {BuildCommand.class, AddCommand.class, BundleCommand.class,
                IdentityCommand.class, AliasRegisterCommand.class, ValidateCommand.class, IngestCommand.class,
                PrEventCommand.class})
public final class MdalogCli implements Callable<Integer> {

    @Override
    public Integer call() {
        // No subcommand: the catalogue envelope on stderr, exit 2.
        return QueryCommands.missingSubCommand();
    }

    /** The command tree, for callers that want the exit code rather than the process exit. */
    public static int run(String... args) {
        CommandLine cmd = new CommandLine(new MdalogCli());
        QueryCommands.register(cmd); // the query sub-commands and the root fallback
        NamedQueryCommands.register(cmd); // the dotted named queries, the same pass-through
        return cmd.execute(args);
    }

    public static void main(String[] args) {
        System.exit(run(args));
    }
}
