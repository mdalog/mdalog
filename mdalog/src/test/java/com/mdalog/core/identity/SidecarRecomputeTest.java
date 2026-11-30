package com.mdalog.core.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.mdalog.core.Fixtures;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.inputs.IdentitySidecar;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.io.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Every record of the in-repo sample recomputes to its stored address: a single mismatch means the
 * encoder, not the data. The sample holds invented records in the shapes a real log carries (long
 * rows, Markdown, quotes, non-ASCII) plus synthetic ones for tab, DEL, CR, U+0001 and empty content.
 */
class SidecarRecomputeTest {

    private static final IdentityEncoder ENCODER = new Sha256Identity();

    @Test
    void inRepoSampleRecomputes() throws Exception {
        Path sample = Fixtures.dir("identity").resolve("sidecar-sample.jsonl");
        int checked = 0;
        for (String line : Files.readAllLines(sample)) {
            if (line.isBlank()) {
                continue;
            }
            Map<String, Object> m = Json.asObject(Json.parse(line), "sample record");
            String expected = (String) m.get("hash");
            String got = ENCODER.address((String) m.get("workflow_id"), ((Number) m.get("seq")).intValue(),
                    (String) m.get("content"));
            assertEquals(expected, got, "sample record " + (checked + 1) + ": " + line);
            checked++;
        }
        assertTrue(checked >= 12, "sample holds " + checked + " records; expected at least 12");
    }
}
