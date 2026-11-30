package com.mdalog.core.validate;

import com.mdalog.core.model.Entry;
import com.mdalog.core.model.Edge;
import com.mdalog.core.model.EdgeType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Read-only audit of the {@code supersedes} lineage, independent of the fold and the write
 * pre-checks. It reports two problems those do not catch in every mode: a cycle in the
 * {@code supersedes} graph (the chain queries just stop walking), and a target claimed by more
 * than one superseder (the lenient fold mode resolves this silently by last id wins).
 */
public final class LineageValidator {

    public enum Kind { CYCLE, DOUBLE_SUPERSEDE }

    /** @param entries the members of the violation: the cycle's entries, or a claimed target plus its claimants */
    public record Violation(Kind kind, List<String> entries) {
    }

    private LineageValidator() {
    }

    public static List<Violation> validate(List<Entry> entries) {
        Map<String, List<String>> supersedesEdges = new LinkedHashMap<>();
        Map<String, List<String>> claims = new LinkedHashMap<>();
        for (Entry b : entries) {
            for (Edge e : b.relationships()) {
                if (e.is(EdgeType.SUPERSEDES)) {
                    supersedesEdges.computeIfAbsent(b.id(), k -> new ArrayList<>()).add(e.target());
                    claims.computeIfAbsent(e.target(), k -> new ArrayList<>()).add(b.id());
                }
            }
        }

        List<Violation> violations = new ArrayList<>();
        for (Map.Entry<String, List<String>> c : claims.entrySet()) {
            if (c.getValue().size() > 1) {
                List<String> members = new ArrayList<>(c.getValue());
                members.add(c.getKey());
                violations.add(new Violation(Kind.DOUBLE_SUPERSEDE, members));
            }
        }

        Set<String> visited = new LinkedHashSet<>();
        Set<String> onStack = new LinkedHashSet<>();
        for (String start : supersedesEdges.keySet()) {
            if (visited.contains(start)) {
                continue;
            }
            List<String> cycle = detectCycle(start, supersedesEdges, visited, onStack, new ArrayDeque<>());
            if (cycle != null) {
                violations.add(new Violation(Kind.CYCLE, cycle));
                // Stop: a found cycle returns without unwinding onStack for its ancestor frames,
                // so continuing the outer loop on that stale state could misreport further cycles.
                break;
            }
        }
        return violations;
    }

    private static List<String> detectCycle(String node, Map<String, List<String>> edges,
                                            Set<String> visited, Set<String> onStack, Deque<String> path) {
        visited.add(node);
        onStack.add(node);
        path.addLast(node);
        for (String target : edges.getOrDefault(node, List.of())) {
            if (onStack.contains(target)) {
                List<String> cycle = new ArrayList<>();
                boolean inCycle = false;
                for (String p : path) {
                    if (p.equals(target)) {
                        inCycle = true;
                    }
                    if (inCycle) {
                        cycle.add(p);
                    }
                }
                cycle.add(target);
                return cycle;
            }
            if (!visited.contains(target)) {
                List<String> found = detectCycle(target, edges, visited, onStack, path);
                if (found != null) {
                    return found;
                }
            }
        }
        path.removeLast();
        onStack.remove(node);
        return null;
    }
}
