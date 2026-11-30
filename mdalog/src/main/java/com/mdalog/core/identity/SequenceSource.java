package com.mdalog.core.identity;

/**
 * The sequence number a new entry takes within its workflow. It is derived from the identity
 * sidecar, so two writers on the same checkout agree. See {@link SidecarSequence}.
 */
public interface SequenceSource {

    /** The next unused sequence number for {@code workflowId}; {@code 1} for a workflow with no entries. */
    int nextSeq(String workflowId);
}
