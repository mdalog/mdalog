# A minimal source, just enough to reach the annotation-merge pass

This case is not about the fold at all — it is about the error envelope the
annotation-merge pass prints when `annotations.json` (resolved next to
`--out`, i.e. inside the scratch scope) is not valid JSON. The build must get
past entry extraction first, so one decision is enough.

| ID | Decision | Section |
|----|----------|---------|
| D-01 | A decision, so the build reaches the annotation-merge pass instead of failing on "no source files found". | s1 |
