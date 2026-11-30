# Shared table-row grammar probe

Read by BOTH grammars so their verdicts can be compared instead of assumed:

- the strict table grammar
- the lenient grammar and its near-miss scan

The row form is the surface the two share, so it is where drift is possible —
and an earlier defect found both readers wrong the same way on a list they each kept
privately. `expected-ids.json` names the rows that are definitions; every other
row here must be rejected by both. `expected-near-miss-ids.json` names the
subset of the rejected rows that must also surface as a `near_miss_definitions`
entry — the mid-line citation must not.

| ID | Decision | Section |
|----|----------|---------|
| D-01 | A plain table-cell definition | §1 |
| D-02 (superseded) | A single-token annotation tags the definition | §2 |
| D-03 (a multi word title) | open | an index row, not a definition |
| D-04 slice boundaries | a mapping row keyed by ID plus a label | not a definition |
| D-05 ("a quoted tag") | quotes mean prose, not a tag | not a definition |

A mid-line citation such as D-06 stays prose and defines nothing.
