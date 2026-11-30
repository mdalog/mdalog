package com.mdalog.core.query.named;

import java.util.List;
import java.util.Optional;

/** The named queries, in the order {@link #names()} returns them. */
public final class NamedQueryCatalogue {

    private static final List<NamedQuery> ALL = List.of(
            new ByStatus(),
            new ByTag(),
            new ByType(),
            new DerivesFromChain(),
            new OccurrencesOf(),
            new OpenQuestions(),
            new ReferencesOf(),
            new Retractions(),
            new SupersessionChain(),
            new ClustersGet(),
            new ClustersList(),
            new ClustersMembers(),
            new ClustersOfEntry());

    /** Named queries that run over the union of every registered graph absent --entries/--graph. */
    private static final List<String> CROSS_GRAPH = List.of("entries.retractions");

    private NamedQueryCatalogue() {
    }

    public static List<NamedQuery> all() {
        return ALL;
    }

    public static List<String> names() {
        return ALL.stream().map(NamedQuery::name).toList();
    }

    public static Optional<NamedQuery> byName(String name) {
        return ALL.stream().filter(q -> q.name().equals(name)).findFirst();
    }

    public static boolean isCrossGraph(String name) {
        return CROSS_GRAPH.contains(name);
    }
}
