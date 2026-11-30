package com.mdalog.core.grammar;

import com.mdalog.core.config.ConfigException;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.grammar.programme.LenientRowGrammar;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Grammar-per-graph dispatch, and the extension point for a grammar from outside this module:
 *
 * <ul>
 *   <li>{@code extractor: "programme"}: {@link ProgrammeGrammar}.</li>
 *   <li>{@code extractor} absent, {@code "row"} or {@code "lenient-row"}: by prefix. An unprefixed
 *       graph (sdlc) gets {@link RowGrammar}, a prefixed one gets {@link LenientRowGrammar}. The
 *       two names do not override what {@code idPrefix} selects.</li>
 *   <li>any other {@code extractor} value: a fully qualified {@link Grammar} class name,
 *       resolved via {@link #external}.</li>
 * </ul>
 *
 * <p>Both row grammars type an {@code entry_<hash>} head through the address map read from the
 * identity sidecars.
 */
public final class GrammarSelector {

    public static final String PROGRAMME = "programme";
    public static final String ROW = "row";
    public static final String LENIENT_ROW = "lenient-row";

    /** The three built-in short names; any other {@code extractor} value is a class name. */
    private static final Set<String> BUILTIN_NAMES = Set.of(ROW, LENIENT_ROW, PROGRAMME);

    private GrammarSelector() {
    }

    /** @param addressTypes {@code entry_<hash> -> type name} from the identity sidecars */
    public static Grammar grammarFor(GraphDef graph, Map<String, String> addressTypes) {
        return graph.extractor()
                .filter(x -> !BUILTIN_NAMES.contains(x))
                .<Grammar>map(GrammarSelector::external)
                .orElseGet(() -> builtin(graph, addressTypes));
    }

    private static Grammar builtin(GraphDef graph, Map<String, String> addressTypes) {
        if (graph.extractor().map(PROGRAMME::equals).orElse(false)) {
            return new ProgrammeGrammar(graph);
        }
        if (!graph.isPrefixed()) {
            return new RowGrammar(graph, addressTypes);
        }
        return new LenientRowGrammar(graph, addressTypes);
    }

    /**
     * Loads {@code extractor} as a {@link Grammar} class via {@code Class.forName} and its public
     * no-arg constructor. Any failure on that path becomes a {@link ConfigException} naming the
     * value.
     *
     * <p>JVM only: the native binary cannot load an arbitrary class. {@code java -jar} ignores
     * extra jars, so run an external grammar as {@code java -cp mdalog.jar:grammar.jar
     * com.mdalog.cli.MdalogCli build ...}.
     */
    private static Grammar external(String className) {
        try {
            Class<?> cls = Class.forName(className);
            if (!Grammar.class.isAssignableFrom(cls)) {
                throw unknownExtractor(className);
            }
            Constructor<?> ctor = cls.getConstructor();
            return (Grammar) ctor.newInstance();
        } catch (ClassNotFoundException | NoSuchMethodException | InstantiationException
                | IllegalAccessException | InvocationTargetException e) {
            throw unknownExtractor(className);
        } catch (LinkageError e) {
            // NoClassDefFoundError (missing dependency) and ExceptionInInitializerError are
            // Errors, so they need their own arm to get the envelope.
            throw unknownExtractor(className);
        }
    }

    private static ConfigException unknownExtractor(String value) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("extractor", value);
        return new ConfigException("unknown or unloadable extractor in mdalog.config.json", details,
                "unknown or unloadable extractor in mdalog.config.json: " + value);
    }
}
