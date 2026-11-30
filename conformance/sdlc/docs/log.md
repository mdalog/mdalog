# Conformance corpus — decision log

Fictional content. Every row exists to make an extractor parse a shape the
grammar admits — including shapes the live corpus no longer contains, which is
the class this corpus exists to cover: a diff against a real log can stay
green while a build is wrong, because the token that would show it has left
that log.

No `mdalog.config.json` and no `.entries-config.json` here, on purpose: both
extractors fall back to their default sdlc-shaped triplet, which converge on
the same graph shape without a config file to keep in step. The config-driven
source lists are covered by the sibling corpora.

## §1 — the ratified edge vocabulary, as source tokens

Every `ratified[].type` in `index/edge-types.json` appears below as a token an
extractor must parse. `retracts` has its own section (it is the only
three-argument form); the rest are here.

| ID | Decision | Section | Edges |
|----|----------|---------|-------|
| D-01 | A plain decision with no edge cell at all. | s1 | |
| D-02 | Implements a principle. | s1 | @implements(P-01) |
| D-03 | Derived from an earlier decision. | s1 | @derived-from(D-01) |
| D-04 | Supports an earlier decision. | s1 | @supports(D-01) |
| D-05 | Contradicts an earlier decision. | s1 | @contradicts(D-02) |
| D-06 | References a sibling. | s1 | @references(D-01) |
| D-07 | Carries the derived superseded-by direction, kept for round-trip parsing. | s1 | @superseded-by(D-08) |
| D-08 | Anchors to a principle — specified since v1, zero authored edges in the live corpus. | s1 | @anchor(P-02) |
| D-09 | Refines an earlier decision without reversing it. | s1 | @refines(D-03) |
| D-10 | Closes a question for navigable provenance only, driving no status transition. | s1 | @closes(Q-02) |

## §2 — held-for-scrutiny types

Not blessed for new authoring, but the grammar admits them and the live corpus
carries them, so a reader must still produce them.

| ID | Decision | Section | Edges |
|----|----------|---------|-------|
| D-11 | Relates to an earlier decision. | s2 | @relates-to(D-01) |
| D-12 | Blocks an earlier decision. | s2 | @blocks(D-11) |
| D-13 | Composes two earlier decisions. | s2 | @composes(D-01) @composes(D-02) |
| D-14 | Generalises an earlier decision. | s2 | @generalises(D-09) |

## §3 — multiplicity, ordering, cross-graph and forward references

| ID | Decision | Section | Edges |
|----|----------|---------|-------|
| D-15 | Three edges of three types in one cell, order preserved. | s3 | @supports(D-01) @contradicts(D-02) @refines(D-03) |
| D-16 | The same type twice to two different targets. | s3 | @derived-from(D-01) @derived-from(D-02) |
| D-17 | A cross-graph reference into a prefixed graph's id space. | s3 | @references(PD-D-06) |
| D-18 | A forward reference to an id no row in this corpus ever defines. | s3 | @derived-from(D-99) |

## §4 — retired and malformed edge forms

The underscore spelling is prose, not an edge, on either row shape and either
reader. A scanner that accepts it as an edge type is wrong, and this is the
row that shows it.

| ID | Decision | Section | Edges |
|----|----------|---------|-------|
| D-19 | The retired underscore spelling alone yields no edge. | s4 | @derived_from(D-01) |
| D-20 | The retired spelling beside a valid edge drops only itself. | s4 | @derived_from(D-01) @supports(D-02) |
| D-21 | A well-formed type outside the declared vocabulary is still an edge. | s4 | @invented-type(D-01) |
| D-22 | A type with no parenthesised target is prose. | s4 | @supports D-01 |
| D-23 | An empty target is prose. | s4 | @supports() |
| D-24 | A target that is not an id is prose. | s4 | @supports(not-an-id) |

## §5 — overlay folds: resolution, supersession, amendment, retraction

Every row here is a table row, so both readers must produce the identical full
record including the fold-derived fields.

| ID | Question | Status | Resolution |
|----|----------|--------|------------|
| Q-01 | An open question a later decision resolves. | open | — |
| Q-02 | A question a later decision closes for provenance only; it stays open. | open | — |
| Q-03 | A question nothing in this corpus touches. | open | — |

| ID | Decision | Section | Edges |
|----|----------|---------|-------|
| D-25 | Resolves an open question, flipping its status and recording resolved_by. | s5 | @resolves(Q-01) |
| D-26 | A decision a later row supersedes. | s5 | |
| D-27 | Supersedes an earlier decision. | s5 | @supersedes(D-26) |
| D-28 | An amendment onto D-01 whose other edges fold onto the target. | s5 | @amends(D-01) @supports(D-25) |
| D-29 | A decision whose supersession a later retraction tombstones. | s5 | |
| D-30 | Declares a supersession that D-31 retracts. | s5 | @supersedes(D-29) |
| D-31 | Retracts the D-30 supersession, so D-29 keeps its own status. | s5 | @retracts(D-30,supersedes,D-29) |

## §6 — malformed retractions

`@retracts` is the only three-argument edge form in the grammar, with an
excision pass and a documented drop-on-malformed behaviour. Each row below
carries exactly one malformed triple; every one must be dropped silently and
must not disturb a well-formed edge sharing the cell.

| ID | Decision | Section | Edges |
|----|----------|---------|-------|
| D-32 | Two arguments instead of three. | s6 | @retracts(D-30,supersedes) |
| D-33 | Four arguments instead of three. | s6 | @retracts(D-30,supersedes,D-29,extra) |
| D-34 | A first argument that is not an id. | s6 | @retracts(nope,supersedes,D-29) |
| D-35 | A third argument that is not an id. | s6 | @retracts(D-30,supersedes,nope) |
| D-36 | An underscore-spelled type inside the triple. | s6 | @retracts(D-30,superseded_by,D-29) |
| D-37 | An unclosed retraction swallows the rest of the cell. | s6 | @retracts(D-30,supersedes,D-29 @supports(D-01) |
| D-38 | A malformed triple beside a well-formed edge, which survives. | s6 | @retracts(D-30,supersedes) @supports(D-01) |
| D-39 | Two well-formed retractions in one cell, in order. | s6 | @retracts(D-30,supersedes,D-29) @retracts(D-30,refines,D-01) |

## §7 — row forms

A bullet and a paragraph definition are read by bash and not by the TypeScript
reader (D-152's row-form asymmetry, by design, not a defect).

- D-40 — A bullet-form definition.

D-41 — A paragraph-form definition.

A mid-line citation such as D-42 stays prose and defines nothing.

## §8 — a row widened by a raw bar

The content cell is rejoined from the surplus fields and the edge cell is
anchored from the right.

| ID | Decision | Section | Edges |
|----|----------|---------|-------|
| D-43 | A decision whose content contains a raw | bar character. | s8 | @supports(D-01) |

## §9 — content-addressed heads

An `entry_<12 hex>` head carries no type letter; both readers type it from the
identity sidecar `docs/entry-identity/conformance-wf.jsonl` beside this corpus.
The table row is read by both; the bullet and paragraph rows are bash-only
exactly like D-40/D-41.

| ID | Decision | Section |
|----|----------|---------|
| entry_0123456789ab | A content-addressed table row, typed from its identity sidecar. | s9 |

- entry_0123456789ac — A content-addressed bullet row, bash-only.

entry_0123456789ad — A content-addressed paragraph row, bash-only.

## §10 — the remaining entry types

The type letter is part of the id, so a corpus that carries only decisions,
principles and questions never exercises three of the six counted types.

| ID | Entry | Section | Edges |
|----|-----|---------|-------|
| F-01 | A finding, the empirical type. | s10 | @supports(D-01) |
| F-02 | A finding with no edges. | s10 | |
| O-01 | An observation. | s10 | @references(F-01) |
| T-01 | A thesis the findings support. | s10 | @derived-from(F-01) |

## §11 — near-miss definitions

Rows the minter counts as definitions but the extractor rejects. They must
surface under `near_miss_definitions` rather than as entries, so a grammar that
silently narrows is visible instead of merely quieter.

| ID | Decision | Section |
|----|----------|---------|
| D-60 (superseded) | A single-token annotation after the id. | s11 |
| D-61 (a multi word title) | An index row, not a definition. | s11 |
| D-62 slice boundaries | A mapping row keyed by id plus a label. | s11 |
| D-63 ("a quoted tag") | Quotes mean prose, not a tag. | s11 |

A mid-line citation such as D-64 stays prose, defines nothing, and must NOT
surface as a near miss either.

The paragraph form has its own near miss. D-41 above is extracted because its
id is followed by an em dash; the line below starts with an id and is not,
so the minter counts it and the extractor does not — which is the definition
of a near miss.

D-65 is an id at the start of a line with no em dash after it, so no entry.

## §12 — forward references

An event log carries `entry_ref` entries for ids no row here defines. See
`.workflow/conformance-wf/workflow-events.jsonl`: two refs name ids that are
defined (one of them twice, so the earliest timestamp must win), two name ids
that are not, one is malformed, and one has no `entry_ref` at all.
