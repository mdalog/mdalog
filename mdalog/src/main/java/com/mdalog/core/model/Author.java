package com.mdalog.core.model;

import java.util.Objects;
import java.util.Optional;

/**
 * Derived author block, joined from {@code .workflow/<id>/meta.json} and
 * {@code workflow-events.jsonl} rather than read from the markdown. Every field but
 * {@code workflowId} is null on the wire when its source is absent. Present on shard entries of
 * the sdlc graph only.
 */
public record Author(String workflowId, Optional<String> workstreamId, Optional<String> agentRole,
                     Optional<String> ts) {
    public Author {
        Objects.requireNonNull(workflowId, "workflowId");
        workstreamId = workstreamId == null ? Optional.empty() : workstreamId;
        agentRole = agentRole == null ? Optional.empty() : agentRole;
        ts = ts == null ? Optional.empty() : ts;
    }
}
