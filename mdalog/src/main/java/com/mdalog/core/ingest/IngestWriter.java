package com.mdalog.core.ingest;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.model.Edge;
import com.mdalog.core.write.AddRequest;
import com.mdalog.core.write.EntryWriter;

/**
 * Writes an accepted {@link IngestDecision} through the normal {@link EntryWriter} path. An anchor
 * edge becomes {@code --relationships} as in {@code mdalog add}; no anchor sets
 * {@code --standalone}.
 */
public final class IngestWriter {

    private final EntryWriter writer;
    private final GraphDef graph;
    private final boolean fromConfig;

    public IngestWriter(EntryWriter writer, GraphDef graph, boolean fromConfig) {
        this.writer = writer;
        this.graph = graph;
        this.fromConfig = fromConfig;
    }

    public EntryWriter.Result write(IngestDecision decision, String workflowId) {
        AddRequest req = AddRequest.of(decision.type(), decision.content(), workflowId);
        if (decision.section().isPresent()) {
            req = req.withSection(decision.section().get());
        }
        if (decision.anchorEdge().isPresent()) {
            Edge e = decision.anchorEdge().get();
            req = req.withRelationships(e.type() + ":" + e.target());
        } else {
            req = req.withStandalone(true);
        }
        return writer.write(graph, fromConfig, req);
    }
}
