package com.mdalog.core.write;

import java.util.Objects;
import java.util.Optional;

/**
 * One {@code mdalog add} invocation, one component per flag. Validation happens in
 * {@link WritePreflight#plan}.
 *
 * @param type          {@code --type}, a type name the graph declares ({@code decision})
 * @param content       {@code --content}, the row body as authored (pipes unescaped)
 * @param section       {@code --section}, default {@value #DEFAULT_SECTION}
 * @param relationships {@code --relationships type:target,...} raw, empty for none
 * @param workflowId    {@code --workflow-id} (or the {@code WORKFLOW_ID} environment)
 * @param workflowDir   {@code --workflow-dir}; absent means {@code .workflow/<workflowId>}
 * @param supersede     {@code --supersede <X>}
 * @param justification {@code --justification}, required with {@code --supersede}
 * @param amends        {@code --amends <T>}
 * @param retracts      {@code --retracts <B>,<T>,<X>} raw
 * @param standalone    {@code --standalone}: silences the typed-edge warning
 * @param nativeRecord  {@code --native}: also append the JSONL record (off by default)
 */
public record AddRequest(String type,
                         String content,
                         String section,
                         String relationships,
                         String workflowId,
                         Optional<String> workflowDir,
                         String supersede,
                         String justification,
                         String amends,
                         String retracts,
                         boolean standalone,
                         boolean nativeRecord) {

    public static final String DEFAULT_SECTION = "—";

    public AddRequest {
        type = Objects.requireNonNullElse(type, "");
        content = Objects.requireNonNullElse(content, "");
        section = section == null ? DEFAULT_SECTION : section;
        relationships = Objects.requireNonNullElse(relationships, "");
        workflowId = Objects.requireNonNullElse(workflowId, "");
        workflowDir = workflowDir == null ? Optional.empty() : workflowDir;
        supersede = Objects.requireNonNullElse(supersede, "");
        justification = Objects.requireNonNullElse(justification, "");
        amends = Objects.requireNonNullElse(amends, "");
        retracts = Objects.requireNonNullElse(retracts, "");
    }

    /** The minimal request: a typed entry with content in a workflow, everything else default. */
    public static AddRequest of(String type, String content, String workflowId) {
        return new AddRequest(type, content, null, "", workflowId, Optional.empty(), "", "", "", "", false, false);
    }

    public AddRequest withSection(String s) {
        return new AddRequest(type, content, s, relationships, workflowId, workflowDir, supersede, justification, amends, retracts, standalone, nativeRecord);
    }

    public AddRequest withRelationships(String r) {
        return new AddRequest(type, content, section, r, workflowId, workflowDir, supersede, justification, amends, retracts, standalone, nativeRecord);
    }

    public AddRequest withSupersede(String x, String j) {
        return new AddRequest(type, content, section, relationships, workflowId, workflowDir, x, j, amends, retracts, standalone, nativeRecord);
    }

    public AddRequest withAmends(String t) {
        return new AddRequest(type, content, section, relationships, workflowId, workflowDir, supersede, justification, t, retracts, standalone, nativeRecord);
    }

    public AddRequest withRetracts(String r) {
        return new AddRequest(type, content, section, relationships, workflowId, workflowDir, supersede, justification, amends, r, standalone, nativeRecord);
    }

    public AddRequest withStandalone(boolean s) {
        return new AddRequest(type, content, section, relationships, workflowId, workflowDir, supersede, justification, amends, retracts, s, nativeRecord);
    }

    public AddRequest withNative(boolean n) {
        return new AddRequest(type, content, section, relationships, workflowId, workflowDir, supersede, justification, amends, retracts, standalone, n);
    }

    public AddRequest withWorkflowDir(String dir) {
        return new AddRequest(type, content, section, relationships, workflowId, Optional.ofNullable(dir), supersede, justification, amends, retracts, standalone, nativeRecord);
    }
}
