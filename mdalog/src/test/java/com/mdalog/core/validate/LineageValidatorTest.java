package com.mdalog.core.validate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.model.Entry;
import com.mdalog.core.model.Edge;
import com.mdalog.core.model.SourceRef;
import com.mdalog.core.model.Status;
import com.mdalog.core.validate.LineageValidator.Kind;
import com.mdalog.core.validate.LineageValidator.Violation;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class LineageValidatorTest {

    private static Entry entry(String id, Edge... edges) {
        return Entry.parsed(id, "decision", Status.SETTLED, Optional.empty(), "", id + " content",
                new SourceRef("a.md", 1), List.of(), List.of(edges));
    }

    @Test
    void cleanChainHasNoViolations() {
        List<Entry> entries = List.of(
                entry("D-01"),
                entry("D-02", Edge.of("supersedes", "D-01")),
                entry("D-03", Edge.of("supersedes", "D-02")));
        assertEquals(List.of(), LineageValidator.validate(entries));
    }

    @Test
    void doubleSupersedeOnOneTargetIsFlagged() {
        List<Entry> entries = List.of(
                entry("D-01"),
                entry("D-02", Edge.of("supersedes", "D-01")),
                entry("D-03", Edge.of("supersedes", "D-01")));
        List<Violation> violations = LineageValidator.validate(entries);
        assertEquals(1, violations.size());
        assertEquals(Kind.DOUBLE_SUPERSEDE, violations.get(0).kind());
        assertTrue(violations.get(0).entries().containsAll(List.of("D-02", "D-03", "D-01")));
    }

    @Test
    void directCycleIsDetected() {
        List<Entry> entries = List.of(
                entry("D-01", Edge.of("supersedes", "D-02")),
                entry("D-02", Edge.of("supersedes", "D-01")));
        List<Violation> violations = LineageValidator.validate(entries);
        assertEquals(1, violations.size());
        assertEquals(Kind.CYCLE, violations.get(0).kind());
        assertTrue(violations.get(0).entries().containsAll(List.of("D-01", "D-02")));
    }

    @Test
    void longerCycleIsDetected() {
        List<Entry> entries = List.of(
                entry("D-01", Edge.of("supersedes", "D-02")),
                entry("D-02", Edge.of("supersedes", "D-03")),
                entry("D-03", Edge.of("supersedes", "D-01")));
        List<Violation> violations = LineageValidator.validate(entries);
        assertEquals(1, violations.size());
        assertEquals(Kind.CYCLE, violations.get(0).kind());
        assertEquals(3, violations.get(0).entries().size() - 1);
    }

    @Test
    void oneEntrySupersedingTwoUnrelatedTargetsIsNotAViolation() {
        // A single consolidating entry is a legitimate merge, not a fork: one active head.
        List<Entry> entries = List.of(
                entry("D-01"),
                entry("D-02"),
                entry("D-03", Edge.of("supersedes", "D-01"), Edge.of("supersedes", "D-02")));
        assertEquals(List.of(), LineageValidator.validate(entries));
    }

    @Test
    void nonSupersedesEdgesAreIgnored() {
        List<Entry> entries = List.of(
                entry("D-01"),
                entry("D-02", Edge.of("references", "D-01"), Edge.of("supports", "D-01")));
        assertEquals(List.of(), LineageValidator.validate(entries));
    }
}
