package com.mdalog.core.mint;

import com.mdalog.core.config.GraphDef;

/**
 * The highest number already taken for a type on the base ref ({@code origin/main} unless
 * {@code MDALOG_BASE_REF} is set), so a branch behind main does not reuse it. A minter takes the
 * maximum of this and its own working-tree scan.
 */
public interface MintFloor {

    /**
     * The highest number already used for {@code typeLetter} on the base ref, {@code 0} when the
     * base ref holds none (or does not exist, when stale minting is allowed).
     *
     * @throws MintException when the base ref cannot be consulted and
     *                       {@code MDALOG_ALLOW_STALE=1} is not set
     */
    int floorFor(GraphDef graph, String typeLetter);
}
