# A single configured source

This corpus has no `docs/sdlc-design.md`, no `docs/tech-spec.md` and no
`docs/log.md`. `.entries-config.json` names `docs/notes.md` instead, so the
default triplet must not be consulted and `source_files` must carry exactly
the configured path.

| ID | Decision | Section | Edges |
|----|----------|---------|-------|
| D-01 | A decision in a configured, non-default source. | s1 | |
| D-02 | A decision with an edge in a configured source. | s1 | @supports(D-01) |
