package com.mdalog.cli;

import com.mdalog.core.query.named.NamedQuery;
import com.mdalog.core.query.named.NamedQueryCatalogue;
import picocli.CommandLine;

/**
 * Wires the named-query catalogue into the {@code mdalog} command tree: one sub-command per query
 * under its dotted name, so {@code mdalog entries.by-type type=decision} is the argv. Each is a
 * {@link QueryCommands.Forward}, so every argument after the name goes to the dispatcher untouched.
 * A dotted name that is not in the catalogue, or flags before the name, reach the dispatcher
 * through the root fallback {@link QueryCommands#register} installs.
 */
public final class NamedQueryCommands {

    private NamedQueryCommands() {
    }

    /** Adds every catalogue query as a sub-command of {@code root}, in catalogue order. */
    public static void register(CommandLine root) {
        for (NamedQuery q : NamedQueryCatalogue.all()) {
            root.addSubcommand(q.name(), new CommandLine(new QueryCommands.Forward(q.name())));
        }
    }
}
