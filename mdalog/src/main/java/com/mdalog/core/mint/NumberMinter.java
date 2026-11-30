package com.mdalog.core.mint;

import com.mdalog.core.config.GraphDef;

/**
 * Mints the next numbered id for an entry type ({@code "D-282"}), a human-facing alias of the
 * content address. It must be unique across the graph's sources, its shard dir and, through
 * {@link MintFloor}, the base ref.
 */
public interface NumberMinter {

    /**
     * The next free id for {@code typeLetter} in {@code graph}, prefixed as the graph's row grammar
     * expects ({@code idPrefix + letter + "-" + number}), e.g. {@code "D-282"} or {@code "PD-7"}.
     *
     * @throws MintException on a shallow clone or unreadable base ref, unless
     *                       {@code MDALOG_ALLOW_STALE=1} is set
     */
    String nextId(GraphDef graph, String typeLetter);
}
