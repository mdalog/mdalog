package com.mdalog.core.identity;

/**
 * Content-addressed entry identity: an entry's address depends only on its workflow, its sequence
 * number within the workflow and its content.
 *
 * <p>The reference encoder is {@link Sha256Identity}: {@code "entry_"} plus the first twelve hex
 * digits of the SHA-256 of {@code {"w":<workflowId>,"s":<seq>,"c":<content>}} in jq's compact
 * encoding ({@link JqCompactJson}).
 */
public interface IdentityEncoder {

    /**
     * The address of the {@code seq}-th entry of {@code workflowId} with the given content. An empty
     * workflow id is valid (entries recorded without a workflow) and is hashed as is.
     */
    String address(String workflowId, int seq, String content);
}
