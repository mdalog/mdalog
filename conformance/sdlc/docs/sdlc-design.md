# Conformance corpus — design doc

Fictional. This file carries the name-stripped principle-library row form: the
principle's name sits in its own cell, so the edge cell is taken
unconditionally rather than gated on looking like one. That asymmetry is why
the underscore alias has to be rejected by the scanner itself and not
only on the gate.

## §10 Principles

| P-NN | Name | Statement | Derived from |
|------|------|-----------|--------------|
| P-01 | `name-alpha` | Own-cell backtick name with a bare legacy derived_from cell. | D-01 |
| P-02 | `name-beta` | Own-cell backtick name with a bare legacy list of two ids. | D-01, D-03 |
| P-03 | `name-gamma` | Own-cell backtick name with a typed edge. | @supports(D-01) |
| P-04 | `name-delta` | Own-cell backtick name with the retired underscore alias — no edge on either reader. | @derived_from(D-01) |
| P-05 | `name-epsilon` | Own-cell backtick name with a bare id list separated by whitespace only. | D-01 D-03 |
| P-06 | `name-zeta` | Own-cell backtick name with an empty derived-from cell. | |
| P-07 | `name-eta` | Own-cell backtick name whose typed edge outranks the bare-id fallback. | D-01 @supports(D-03) |

## §11 Questions

| ID | Question | Status | Resolution |
|----|----------|--------|------------|
| Q-04 | A question declared in the design doc rather than the log. | open | — |
