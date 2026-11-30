package com.mdalog.core.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class WorkflowIdsTest {

    // WritePreflight.WORKFLOW_ID, reproduced: what mdalog add requires.
    private static final Pattern WORKFLOW_ID = Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*-[0-9A-HJKMNP-TV-Z]{6}$");

    @Test
    void producesAValidWorkflowId() {
        String id = WorkflowIds.forCorpus("design-notes", new Random(1));
        assertTrue(WORKFLOW_ID.matcher(id).matches(), id);
        assertTrue(id.startsWith("ingest-design-notes-"), id);
    }

    @Test
    void sanitizesAnUncleanCorpusId() {
        String id = WorkflowIds.forCorpus("Q4 Report_v2!!", new Random(1));
        assertTrue(WORKFLOW_ID.matcher(id).matches(), id);
        assertTrue(id.startsWith("ingest-q4-report-v2-"), id);
    }

    @Test
    void rejectsACorpusIdWithNoAlnumContent() {
        assertThrows(IllegalArgumentException.class, () -> WorkflowIds.forCorpus("___", new Random(1)));
    }

    @Test
    void differentRandomnessProducesDifferentIds() {
        String a = WorkflowIds.forCorpus("corpus", new Random(1));
        String b = WorkflowIds.forCorpus("corpus", new Random(2));
        assertTrue(!a.equals(b));
    }

    @Test
    void sameSeedIsReproducible() {
        assertEquals(WorkflowIds.forCorpus("corpus", new Random(42)), WorkflowIds.forCorpus("corpus", new Random(42)));
    }
}
