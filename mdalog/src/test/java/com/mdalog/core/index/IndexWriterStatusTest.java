package com.mdalog.core.index;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.model.Entry;
import com.mdalog.core.model.SourceRef;
import com.mdalog.core.model.Status;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** An entry from a grammar whose domain has no lifecycle omits {@code status}, never {@code null}. */
class IndexWriterStatusTest {

    @Test
    void statusAbsentOmitsTheFieldEntirely() {
        Entry b = Entry.parsed("note-1", "note", Optional.<Status>empty(), Optional.empty(), "",
                "a note with no lifecycle", new SourceRef("docs/notes.md", 1), List.of(), List.of());
        Map<String, Object> tree = IndexWriter.entryTree(b);
        assertFalse(tree.containsKey("status"), "omitted, not null: " + tree);
    }

    @Test
    void statusPresentIsStillEmittedAsItsWireForm() {
        Entry b = Entry.parsed("D-01", "decision", Status.SETTLED, Optional.empty(), "", "x",
                new SourceRef("docs/log.md", 1), List.of(), List.of());
        Map<String, Object> tree = IndexWriter.entryTree(b);
        assertTrue(tree.containsKey("status"));
        assertEquals("settled", tree.get("status"));
    }
}
