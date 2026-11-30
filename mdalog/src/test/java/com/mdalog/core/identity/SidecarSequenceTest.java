package com.mdalog.core.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.mdalog.core.Fixtures;
import org.junit.jupiter.api.Test;

/** {@link SidecarSequence}: one past the line count of the workflow's own sidecar file. */
class SidecarSequenceTest {

    @Test
    void firstEntryOfAWorkflowIsSequenceOne() {
        SidecarSequence seq = new SidecarSequence(new Fixtures.MemoryCorpus(), "docs/entry-identity");
        assertEquals(1, seq.nextSeq("fresh-workflow-01ABCD"));
        assertEquals("docs/entry-identity/fresh-workflow-01ABCD.jsonl", seq.sidecarPath("fresh-workflow-01ABCD"));
    }

    @Test
    void countsLinesOfThatWorkflowsFileOnly() {
        Fixtures.MemoryCorpus corpus = new Fixtures.MemoryCorpus()
                .put("docs/entry-identity/wf-a.jsonl",
                        "{\"hash\":\"entry_000000000001\",\"id\":\"\",\"workflow_id\":\"wf-a\",\"seq\":1}\n"
                        + "{\"hash\":\"entry_000000000002\",\"id\":\"\",\"workflow_id\":\"wf-a\",\"seq\":2}\n"
                        + "{\"hash\":\"entry_000000000003\",\"id\":\"\",\"workflow_id\":\"wf-a\",\"seq\":3}\n")
                // Records filed under wf-b whose field says wf-a: the count reads the file, not the field.
                .put("docs/entry-identity/wf-b.jsonl",
                        "{\"hash\":\"entry_000000000004\",\"id\":\"\",\"workflow_id\":\"wf-a\",\"seq\":9}\n");
        SidecarSequence seq = new SidecarSequence(corpus, "docs/entry-identity");
        assertEquals(4, seq.nextSeq("wf-a"));
        assertEquals(2, seq.nextSeq("wf-b"));
    }

    @Test
    void blankAndUnterminatedLinesCountAsGrepCountsThem() {
        Fixtures.MemoryCorpus corpus = new Fixtures.MemoryCorpus()
                .put("docs/entry-identity/wf-c.jsonl", "{}\n\n{}")   // grep -c '' → 3
                .put("docs/entry-identity/wf-d.jsonl", "");           // grep -c '' → 0
        SidecarSequence seq = new SidecarSequence(corpus, "docs/entry-identity");
        assertEquals(4, seq.nextSeq("wf-c"));
        assertEquals(1, seq.nextSeq("wf-d"));
    }

    @Test
    void emptyWorkflowIsAnInvocationError() {
        SidecarSequence seq = new SidecarSequence(new Fixtures.MemoryCorpus(), "docs/entry-identity");
        assertThrows(IllegalArgumentException.class, () -> seq.nextSeq(""));
    }
}
