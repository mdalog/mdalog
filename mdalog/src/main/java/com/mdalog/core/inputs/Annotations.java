package com.mdalog.core.inputs;

import com.mdalog.core.fold.FoldException;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.io.Json;
import com.mdalog.core.model.Occurrence;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code annotations.json}: code occurrences merged per entry id; an absent file is a no-op. An
 * annotation citing an id no entry defines fails the build (exit 3), unlike a forward reference,
 * because a code comment asserts the id exists in the same commit.
 */
public final class Annotations {

    private Annotations() {
    }

    /** Entry id to its code occurrences sorted by (path, line). Empty map when the file is absent. */
    public static Map<String, List<Occurrence>> load(Corpus corpus, Path file, Set<String> knownIds) {
        if (file == null) {
            return Map.of();
        }
        var lines = corpus.linesAt(file);
        if (lines.isEmpty()) {
            return Map.of();
        }
        Object tree;
        try {
            tree = Json.parse(String.join("\n", lines.get()));
        } catch (IllegalArgumentException e) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("path", file.toString());
            throw new FoldException("annotations.json is not valid JSON", details,
                    "annotations.json is not valid JSON: " + file);
        }
        List<Object> entries = new ArrayList<>();
        if (tree instanceof Map<?, ?> m && m.get("annotations") instanceof List<?> l) {
            entries.addAll(l);
        }
        List<String> stale = new ArrayList<>();
        Map<String, List<Occurrence>> byId = new LinkedHashMap<>();
        for (Object e : entries) {
            if (!(e instanceof Map<?, ?> a)) {
                continue;
            }
            String entryId = String.valueOf(a.get("entry_id"));
            String path = String.valueOf(a.get("path"));
            int line = a.get("line") instanceof Number n ? n.intValue() : 0;
            if (!knownIds.contains(entryId)) {
                stale.add(path + ":" + line + "  @" + a.get("tag") + "(" + entryId + ")");
                continue;
            }
            byId.computeIfAbsent(entryId, k -> new ArrayList<>()).add(Occurrence.code(path, line));
        }
        if (!stale.isEmpty()) {
            throw new FoldException("stale annotation(s) reference a nonexistent entry id: " + String.join("; ", stale));
        }
        for (List<Occurrence> occ : byId.values()) {
            occ.sort(Comparator.comparing(Occurrence::path).thenComparingInt(o -> o.line().orElse(0)));
        }
        return byId;
    }
}
