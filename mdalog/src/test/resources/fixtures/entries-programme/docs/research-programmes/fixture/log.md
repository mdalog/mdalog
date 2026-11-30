# Programme-graph fixture register

One row per head form the lenient grammar accepts
(table / heading / bullet / paragraph), one Pass-2 cited stub, and one
cross-graph mention. `expected-ids.json` beside this scope is the id set.

## Table form (backtick-wrapped id, SAC/FPS shape)

| ID | Decision | Section |
|----|----------|---------|
| `FX-D-01` | A table-cell definition that cites the sdlc decision D-01 across graphs. | §1 |

## Heading form (PMM/PAD shape)

#### `FX-D-02` — A heading-form definition

Prose under the heading that is not part of the entry.

## Bullet form (CE shape — bold wrapper closes after the em-dash title)

- **FX-D-03 — A bullet-form definition.** Body text after the wrapper closes.

## Paragraph form

FX-Q-01 — A bare paragraph question, open on capture.

## Cited fallback (Pass 2)

A mid-paragraph mention of FX-Q-02 that no structured form defines becomes a
`provenance: "cited"` stub. A sibling programme's id such as CE-D-01 survives
in this content but is not modelled as a reference.
