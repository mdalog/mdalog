package com.mdalog.core.index;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.model.Entry;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The top-level index document. {@code counts} has one key per type the
 * graph declares (sorted, zero for absent types) plus {@code total}; {@code graph} is present for
 * prefixed graphs only.
 *
 * <p>{@code forwardReferences} and {@code nearMissDefinitions} are the schema's item objects as
 * plain trees: undefined {@code entry_ref}s from the tracked workflow event logs (unprefixed graphs only), and
 * lines the minter counts as definitions but the grammar rejected.
 */
public record IndexEnvelope(Instant generatedAt,
                            Optional<String> graph,
                            List<String> sourceFiles,
                            Map<String, Integer> counts,
                            List<Entry> entries,
                            List<Map<String, Object>> forwardReferences,
                            List<Map<String, Object>> nearMissDefinitions) {

    public IndexEnvelope {
        graph = graph == null ? Optional.empty() : graph;
        sourceFiles = List.copyOf(sourceFiles);
        counts = new LinkedHashMap<>(counts);
        entries = List.copyOf(entries);
        forwardReferences = forwardReferences == null ? List.of() : List.copyOf(forwardReferences);
        nearMissDefinitions = nearMissDefinitions == null ? List.of() : List.copyOf(nearMissDefinitions);
    }

    /**
     * One key per declared type (sorted, zero-filled), then {@code total} over every entry.
     * Types the graph does not declare (from an external grammar) follow the declared ones in
     * sorted order and still count toward {@code total}.
     */
    public static Map<String, Integer> counts(GraphDef graph, List<Entry> entries) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String t : graph.typeNamesSorted()) {
            if (!"total".equals(t)) {
                counts.put(t, 0);
            }
        }
        java.util.TreeMap<String, Integer> undeclared = new java.util.TreeMap<>();
        for (Entry b : entries) {
            Integer n = counts.get(b.type());
            if (n != null) {
                counts.put(b.type(), n + 1);
            } else if (!"total".equals(b.type())) {
                undeclared.merge(b.type(), 1, Integer::sum);
            }
        }
        counts.putAll(undeclared);
        counts.put("total", entries.size());
        return counts;
    }
}
