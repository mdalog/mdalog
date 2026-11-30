package com.mdalog.core.grammar.programme;

import com.mdalog.core.model.Entry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A curated overlay over a programme graph: each {@link Retraction} names an entry id and the note
 * that retracts it. A matched entry flips to {@code reversed} and carries the note; a retraction
 * naming an id the build did not produce is a silent no-op.
 *
 * <p>The list is empty by default. A retraction belongs to the log that owns the entry, so a
 * project adds its own here together with a citation to the row that says so.
 */
public final class ProgrammeRetractions {

    public record Retraction(String id, String note) {
    }

    public static final List<Retraction> ENTRIES = List.of();

    private ProgrammeRetractions() {
    }

    /** The default overlay over an extracted list. */
    public static List<Entry> apply(List<Entry> entries) {
        return apply(entries, ENTRIES);
    }

    /** The overlay over an extracted list: same order, matched entries reversed with their note. */
    public static List<Entry> apply(List<Entry> entries, List<Retraction> retractions) {
        Map<String, String> byId = new LinkedHashMap<>();
        for (Retraction r : retractions) {
            byId.put(r.id(), r.note());
        }
        List<Entry> out = new ArrayList<>(entries.size());
        for (Entry b : entries) {
            String note = byId.get(b.id());
            out.add(note == null ? b : b.withRetraction(note));
        }
        return out;
    }
}
