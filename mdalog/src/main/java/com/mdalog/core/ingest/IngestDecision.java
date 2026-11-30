package com.mdalog.core.ingest;

import com.mdalog.core.model.Edge;
import java.util.Objects;
import java.util.Optional;

/**
 * The accepted outcome of {@code ingest} for one segment: a declared type and either the anchor
 * {@link Edge} the reranker chose (real ids only) or none, meaning no edge applies and the entry
 * is standalone.
 */
public record IngestDecision(String type, String content, Optional<String> section, Optional<Edge> anchorEdge) {

    public IngestDecision {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(content, "content");
        section = section == null ? Optional.empty() : section;
        anchorEdge = anchorEdge == null ? Optional.empty() : anchorEdge;
    }
}
