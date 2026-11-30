package com.mdalog.core.grammar;

import com.mdalog.core.io.Corpus;
import com.mdalog.core.model.Entry;
import java.util.List;

/**
 * A definition grammar, driven over the resolved source files in order. {@link GrammarSelector}
 * picks the grammar for a graph.
 *
 * <p>It works on the whole corpus because the programme grammar needs a second pass over every
 * file and the sdlc grammar needs the identity sidecars before the first line.
 */
@FunctionalInterface
public interface Grammar {

    /** Every entry the files define, in scan order (source order, then line order), before the fold. */
    List<Entry> parse(Corpus corpus, List<String> files);

    /**
     * Lines the minter counts as a definition but this grammar rejected, for
     * {@code near_miss_definitions}. None by default.
     */
    default List<NearMiss> nearMisses(Corpus corpus, List<String> files) {
        return List.of();
    }
}
