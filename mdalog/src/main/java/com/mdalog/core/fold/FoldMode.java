package com.mdalog.core.fold;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.grammar.programme.LenientIds;
import java.util.Comparator;

/**
 * The per-graph variant of the fold: {@link #STRICT} for an unprefixed graph, {@link #LENIENT} for every
 * prefixed graph. Grammar dispatch is {@code GrammarSelector}'s; this covers what happens after
 * parsing.
 */
public enum FoldMode {

    /** Ids sorted as strings; a double supersede fails the build. */
    STRICT(Comparator.naturalOrder(), true),

    /**
     * Ids sorted numerically (digit runs compare by value); supersession is last-writer-wins in
     * id order and {@code superseded-by} edges fold like {@code supersedes}.
     */
    LENIENT(LenientIds.NUMERIC, false);

    private final Comparator<String> idOrder;
    private final boolean strictSupersede;

    FoldMode(Comparator<String> idOrder, boolean strictSupersede) {
        this.idOrder = idOrder;
        this.strictSupersede = strictSupersede;
    }

    public static FoldMode of(GraphDef graph) {
        return graph.isPrefixed() ? LENIENT : STRICT;
    }

    /** The order {@code entries[]} is emitted in, the one sort of the build. */
    public Comparator<String> idOrder() {
        return idOrder;
    }

    /** True when two claims on one supersede target abort the build; false for last-writer-wins. */
    public boolean strictSupersede() {
        return strictSupersede;
    }
}
