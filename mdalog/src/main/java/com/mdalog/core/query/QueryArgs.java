package com.mdalog.core.query;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Parses the common query flags from any position; everything else, including an unknown
 * {@code --flag}, stays positional in order. Of {@code --links}/{@code --no-links} the later wins,
 * and likewise the later of {@code --entries}/{@code --graph} names the index. Every
 * {@code --graph} is still resolved through the registry, so an unknown id fails.
 */
public final class QueryArgs {

    public enum Links { AUTO, ON, OFF }

    /** Which flag named the index last: none (the default file), {@code --entries} or {@code --graph}. */
    public enum IndexFlag { DEFAULT, ENTRIES, GRAPH }

    /** Set when {@code --entries} or {@code --graph} was given; cross-graph resolution then never engages. */
    public final boolean graphExplicit;
    /** The last {@code --entries <path>}, if any. */
    public final Optional<String> entriesFile;
    /** The last {@code --graph <id>}, if any. */
    public final Optional<String> graph;
    /** Every {@code --graph <id>} in argv order (each is resolved, and may fail, in that order). */
    public final List<String> graphs;
    /** The later of {@code --entries} and {@code --graph}. */
    public final IndexFlag indexFlag;
    public final boolean count;
    public final boolean ids;
    public final boolean full;
    public final boolean list;
    public final Links links;
    public final List<String> positional;

    private QueryArgs(IndexFlag indexFlag, Optional<String> entriesFile, List<String> graphs, boolean count,
                      boolean ids, boolean full, boolean list, Links links, List<String> positional) {
        this.graphExplicit = indexFlag != IndexFlag.DEFAULT;
        this.indexFlag = indexFlag;
        this.entriesFile = entriesFile;
        this.graphs = List.copyOf(graphs);
        this.graph = graphs.isEmpty() ? Optional.empty() : Optional.of(graphs.get(graphs.size() - 1));
        this.count = count;
        this.ids = ids;
        this.full = full;
        this.list = list;
        this.links = links;
        this.positional = List.copyOf(positional);
    }

    /**
     * @throws QueryException exit 1 for {@code --entries} without a value; {@code --graph} without
     *                        a value is left for the registry, which reports
     *                        {@code unknown graph ""} (exit 2).
     */
    public static QueryArgs parse(List<String> argv) {
        IndexFlag flag = IndexFlag.DEFAULT;
        Optional<String> entries = Optional.empty();
        List<String> graphs = new ArrayList<>();
        boolean count = false;
        boolean ids = false;
        boolean full = false;
        boolean list = false;
        Links links = Links.AUTO;
        List<String> positional = new ArrayList<>();
        for (int i = 0; i < argv.size(); i++) {
            String a = argv.get(i);
            switch (a) {
                case "--entries" -> {
                    if (i + 1 >= argv.size()) {
                        throw new QueryException(1, "entries: --entries requires <path>");
                    }
                    entries = Optional.of(argv.get(++i));
                    flag = IndexFlag.ENTRIES;
                }
                case "--graph" -> {
                    graphs.add(i + 1 < argv.size() ? argv.get(++i) : "");
                    flag = IndexFlag.GRAPH;
                }
                case "--count" -> count = true;
                case "--full" -> full = true;
                case "--ids" -> ids = true;
                case "--list" -> list = true;
                case "--links" -> links = Links.ON;
                case "--no-links" -> links = Links.OFF;
                default -> positional.add(a);
            }
        }
        return new QueryArgs(flag, entries, graphs, count, ids, full, list, links, positional);
    }
}
