package com.mdalog.core.fold;

import com.mdalog.core.model.Entry;
import com.mdalog.core.model.Edge;
import com.mdalog.core.model.EdgeType;
import com.mdalog.core.model.Status;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The pure fold: parsed records in, a deduplicated, overlaid, id-sorted snapshot out. The passes
 * run in a fixed order: dedupe, sort, amends attribution, then the supersedes and resolves
 * overlays, each consulting the retraction tombstones. {@link FoldMode} covers where graphs differ
 * (sort order, double supersede).
 */
public final class Fold {

    record Retraction(String entry, String edgeType, String target) {
    }

    private Fold() {
    }

    public static List<Entry> fold(List<Entry> raw, FoldMode mode) {
        List<Entry> entries = dedupe(raw);
        entries.sort((a, b) -> mode.idOrder().compare(a.id(), b.id()));
        entries = attributeAmendments(entries);
        List<Retraction> tombstones = retractions(entries);
        entries = overlaySupersedes(entries, tombstones, mode);
        entries = overlayResolves(entries, tombstones);
        return entries;
    }

    /**
     * First-source-wins by id: the first record in scan order is kept whole and later records,
     * including a second definition in the same source, are dropped without merging.
     */
    static List<Entry> dedupe(List<Entry> raw) {
        Map<String, Entry> byId = new LinkedHashMap<>();
        for (Entry b : raw) {
            byId.putIfAbsent(b.id(), b);
        }
        return new ArrayList<>(byId.values());
    }

    /**
     * An entry carrying one {@code @amends(T)} has every other typed edge moved to T, tagged
     * {@code amended_by}; the amender keeps only its {@code amends} edge. Duplicates of T's
     * existing edges are dropped and the incoming edges are sorted by {@code "type target"}. A
     * missing or self target leaves the amender untouched. Two {@code @amends} on one entry fail.
     */
    static List<Entry> attributeAmendments(List<Entry> entries) {
        Set<String> ids = new HashSet<>();
        for (Entry b : entries) {
            ids.add(b.id());
        }
        List<String> ambiguous = new ArrayList<>();
        Map<String, List<Edge>> incoming = new LinkedHashMap<>();
        Set<String> amenders = new HashSet<>();
        for (Entry b : entries) {
            List<Edge> amends = b.relationships().stream().filter(e -> e.is(EdgeType.AMENDS)).toList();
            if (amends.size() > 1) {
                ambiguous.add(b.id());
                continue;
            }
            if (amends.isEmpty()) {
                continue;
            }
            String target = amends.get(0).target();
            if (target.equals(b.id()) || !ids.contains(target)) {
                continue;
            }
            for (Edge e : b.relationships()) {
                if (!e.is(EdgeType.AMENDS)) {
                    incoming.computeIfAbsent(target, k -> new ArrayList<>()).add(e.withAmendedBy(b.id()));
                    amenders.add(b.id());
                }
            }
        }
        if (!ambiguous.isEmpty()) {
            throw new FoldException("multiple @amends edges on " + String.join(", ", ambiguous)
                    + " — attribution is ambiguous (one is allowed)");
        }
        List<Entry> out = new ArrayList<>(entries.size());
        for (Entry b : entries) {
            Entry entry = b;
            if (amenders.contains(entry.id())) {
                entry = entry.withRelationships(entry.relationships().stream().filter(e -> e.is(EdgeType.AMENDS)).toList());
            }
            List<Edge> in = incoming.get(entry.id());
            if (in != null && !in.isEmpty()) {
                Set<String> have = new HashSet<>();
                for (Edge e : entry.relationships()) {
                    have.add(e.type() + " " + e.target());
                }
                // Unique by "type target": sorted by that key, first occurrence kept.
                TreeMap<String, Edge> uniq = new TreeMap<>(Fold::jqStringOrder);
                for (Edge e : in) {
                    String key = e.type() + " " + e.target();
                    if (!have.contains(key)) {
                        uniq.putIfAbsent(key, e);
                    }
                }
                List<Edge> merged = new ArrayList<>(entry.relationships());
                merged.addAll(uniq.values());
                entry = entry.withRelationships(merged);
            }
            out.add(entry);
        }
        return out;
    }

    /** Orders strings by Unicode codepoint; ASCII keys make that plain {@code compareTo}. */
    private static int jqStringOrder(String a, String b) {
        return a.compareTo(b);
    }

    /** Every {@code retracts} edge anywhere in the snapshot, post-amendment. */
    static List<Retraction> retractions(List<Entry> entries) {
        List<Retraction> out = new ArrayList<>();
        for (Entry b : entries) {
            for (Edge e : b.relationships()) {
                if (e.is(EdgeType.RETRACTS)) {
                    out.add(new Retraction(e.entry().orElse(null), e.edgeType().orElse(null), e.target()));
                }
            }
        }
        return out;
    }

    private static boolean retracted(List<Retraction> tombstones, String holder, String edgeType, String target) {
        for (Retraction r : tombstones) {
            if (holder.equals(r.entry()) && edgeType.equals(r.edgeType()) && target.equals(r.target())) {
                return true;
            }
        }
        return false;
    }

    /**
     * For every non-retracted {@code @supersedes(X)} edge, X becomes {@code reversed} with
     * {@code superseded_by}. Missing targets are tolerated. Under
     * {@link FoldMode#strictSupersede()} the build fails when one target is claimed twice, even by
     * one entry; otherwise the last claim in id order wins and {@code superseded-by} edges fold the
     * same way.
     */
    static List<Entry> overlaySupersedes(List<Entry> entries, List<Retraction> tombstones, FoldMode mode) {
        Map<String, List<String>> claims = new LinkedHashMap<>();
        for (Entry b : entries) {
            for (Edge e : b.relationships()) {
                boolean folds = e.is(EdgeType.SUPERSEDES) || (!mode.strictSupersede() && e.is(EdgeType.SUPERSEDED_BY));
                if (folds && !retracted(tombstones, b.id(), e.type(), e.target())) {
                    claims.computeIfAbsent(e.target(), k -> new ArrayList<>()).add(b.id());
                }
            }
        }
        if (mode.strictSupersede()) {
            for (Map.Entry<String, List<String>> c : claims.entrySet()) {
                if (c.getValue().size() > 1) {
                    throw new FoldException("double-supersede on " + c.getKey() + " by " + c.getValue());
                }
            }
        }
        List<Entry> out = new ArrayList<>(entries.size());
        for (Entry b : entries) {
            List<String> by = claims.get(b.id());
            out.add(by == null ? b : b.withSupersededBy(mode.strictSupersede() ? by.get(0) : by.get(by.size() - 1)));
        }
        return out;
    }

    /**
     * For every non-retracted {@code @resolves(Q)} edge, an {@code open} Q becomes
     * {@code resolved} with {@code resolved_by}; a non-open target is left alone. Several answers to
     * one question are tolerated; the first in id order wins.
     */
    static List<Entry> overlayResolves(List<Entry> entries, List<Retraction> tombstones) {
        Map<String, String> answers = new LinkedHashMap<>();
        for (Entry b : entries) {
            for (Edge e : b.relationships()) {
                if (e.is(EdgeType.RESOLVES) && !retracted(tombstones, b.id(), "resolves", e.target())) {
                    answers.putIfAbsent(e.target(), b.id());
                }
            }
        }
        List<Entry> out = new ArrayList<>(entries.size());
        for (Entry b : entries) {
            String by = answers.get(b.id());
            out.add(by != null && b.status().filter(s -> s == Status.OPEN).isPresent() ? b.withResolvedBy(by) : b);
        }
        return out;
    }
}
