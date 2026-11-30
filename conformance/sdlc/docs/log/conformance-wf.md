# Conformance corpus — per-workflow shard

Fictional. A shard under `docs/log/` is picked up by the source glob in
addition to the configured sources, and carries the FUSED principle name form:
the kebab-name is part of the content cell rather than its own cell, which is
the shape on which a naive reader silently drops typed edges.

| P-20 | corpus-entries-cross-the-ratify-gate — Corpus-ingested entries enter only through the ratify gate. | design/corpus-ingestion.md | @derived-from(D-01) |

| ID | Decision | Section | Edges |
|----|----------|---------|-------|
| D-50 | A decision declared in a workflow shard rather than the canonical log. | s20 | @supports(D-01) |
