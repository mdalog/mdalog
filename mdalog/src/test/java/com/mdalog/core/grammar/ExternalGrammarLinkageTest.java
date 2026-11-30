package com.mdalog.core.grammar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.mdalog.core.config.ConfigException;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.model.Entry;
import com.mdalog.core.io.Corpus;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** A grammar whose class fails to initialise is "unloadable", reported as the envelope, not a stack trace. */
class ExternalGrammarLinkageTest {

    public static final class ExplodingGrammar implements Grammar {
        static {
            if (true) {
                throw new IllegalStateException("static initialiser failed on purpose");
            }
        }

        @Override
        public List<Entry> parse(Corpus corpus, List<String> files) {
            return List.of();
        }
    }

    @Test
    void aClassWhoseStaticInitialiserThrowsIsAnUnloadableExtractor() {
        GraphDef graph = new GraphDef("custom", "CX-", Map.of("note", "N"), List.of("docs/a.md"),
                "docs/log", "index/custom.json", Optional.of(ExplodingGrammar.class.getName()));
        ConfigException e = assertThrows(ConfigException.class, () -> GrammarSelector.grammarFor(graph, Map.of()));
        assertEquals(ExplodingGrammar.class.getName(), e.details().get("extractor"));
    }
}
