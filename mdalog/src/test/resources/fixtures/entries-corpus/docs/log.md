# Minimal log fixture for build-entries tests

## Session 1

- D-01 — The scope is fictional. Bullet-form paragraph definition.
- D-02 — Another decision in bullet form, references D-01.

| D-NN | Decision | Spec section |
|------|----------|-------------|
| D-03 | A table-cell decision referencing P-01 | §1 |
| D-04 | Another table-cell decision | §2 |

| Q-NN | Question | Status | Resolution |
|------|----------|--------|------------|
| Q-01 | An open question | open | — |
| Q-02 | A resolved question | resolved | answered by D-03 |

| D-NN | Decision | Spec section | Edges |
|------|----------|--------------|-------|
| D-05 | A typed-edge decision supporting D-03 | §3 | @supports(D-03) |
| D-06 | A decision with multiple typed edges | §4 | @derived-from(D-01) @contradicts(D-04) |
| D-07 | supersedes D-04 with a refined model | §5 | @supersedes(D-04) |
| D-08 | A cross-graph decision realizing PD-D-06 from the PDLC graph | §6 | @references(PD-D-06) |
