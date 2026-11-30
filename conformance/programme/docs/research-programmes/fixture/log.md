# Programme-graph conformance register

Fictional. One row per head form the programme reader accepts (table, heading,
bullet, paragraph), the Pass-2 cited stub and a cross-graph mention.

The edge cells below pin a NEGATIVE: the programme grammar has no typed-edge
path at all. A fourth cell is dropped whole — it produces no `relationships`,
and unlike a cross-graph id in the CONTENT cell (CF-D-01's `D-01`, which does
reach `references`), nothing in it is modelled. That is the reader's real
behaviour, not an oversight in this corpus, and it is worth a row so that a
future grammar change here becomes visible instead of silent.

## Table form (backtick-wrapped id)

| ID | Decision | Section | Edges |
|----|----------|---------|-------|
| `CF-D-01` | A table-cell definition that cites the sdlc decision D-01 across graphs. | §1 | |
| `CF-D-02` | A typed edge in a fourth cell yields no relationship here. | §1 | @supports(CF-D-01) |
| `CF-D-03` | The retired underscore spelling, likewise nothing. | §1 | @derived_from(CF-D-01) |
| `CF-D-04` | A well-formed retraction, likewise nothing. | §1 | @retracts(CF-D-02,supports,CF-D-01) |
| `CF-D-05` | A malformed retraction, likewise nothing. | §1 | @retracts(CF-D-02,supports) |

## Heading form

#### `CF-D-06` — A heading-form definition

Prose under the heading that is not part of the entry.

## Bullet form (bold wrapper closes after the em dash title)

- **CF-D-07 — A bullet-form definition.** Body text after the wrapper closes.

## Paragraph form

CF-Q-01 — A bare paragraph question, open on capture.

## The remaining type letters

| ID | Entry | Section | Edges |
|----|-----|---------|-------|
| `CF-F-01` | A finding in a programme graph. | §2 | |
| `CF-O-01` | An observation in a programme graph. | §2 | |
| `CF-T-01` | A thesis in a programme graph. | §2 | @derived-from(CF-F-01) |
| `CF-P-01` | A principle in a programme graph. | §2 | |

## Cited fallback (Pass 2)

A mid-paragraph mention of CF-Q-02 that no structured form defines becomes a
`provenance: "cited"` stub. A sibling programme's id such as XY-D-01 survives
in this content but is not modelled as a reference.
