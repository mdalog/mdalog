package com.mdalog.core.identity;

import com.mdalog.core.inputs.IdentitySidecar;
import com.mdalog.core.io.Corpus;

/**
 * The next sequence is one past the number of lines in the workflow's sidecar file
 * ({@code <identityDir>/<workflow>.jsonl}), or {@code 1} when the file does not exist. Counting is
 * per file, so two workflows never contend. Blank or malformed lines count too: a sequence is a
 * line position. The directory follows {@code MDALOG_IDENTITY_DIR} ({@link IdentitySidecar#dir()}).
 */
public final class SidecarSequence implements SequenceSource {

    private final Corpus corpus;
    private final String dir;

    public SidecarSequence(Corpus corpus) {
        this(corpus, IdentitySidecar.dir());
    }

    public SidecarSequence(Corpus corpus, String identityDir) {
        this.corpus = corpus;
        this.dir = identityDir;
    }

    /** The sidecar path a workflow's records live in, repo-relative. */
    public String sidecarPath(String workflowId) {
        return dir + "/" + workflowId + ".jsonl";
    }

    @Override
    public int nextSeq(String workflowId) {
        if (workflowId == null || workflowId.isEmpty()) {
            throw new IllegalArgumentException("--workflow is required");
        }
        String file = sidecarPath(workflowId);
        int lines = corpus.isFile(file) ? corpus.lines(file).size() : 0;
        return lines + 1;
    }
}
