# Pricing log

Decisions, principles and open questions for the shop's pricing code.
Rows are never edited: a change of mind is a new row that supersedes the old one.

## Principles

| ID | Name | Statement | Derived from |
|----|------|-----------|--------------|
| P-01 | `money-is-exact` | Money is never stored or computed as a floating-point number. | D-01 |

## Decisions

| ID | Decision | Section | Edges |
|----|----------|---------|-------|
| D-01 | Prices are stored as integer cents. | storage |
| D-02 | Rounding is half-up. | rounding |
| D-03 | Rounding is half-even (banker's rounding), to avoid a systematic upward bias on large invoices. | rounding | @supersedes(D-02) @implements(P-01) |
| D-04 | Totals are rounded once, after summing the line items. | rounding | @refines(D-03) @resolves(Q-02) |

## Findings

- F-01 — The payment provider accepts amounts as integer minor units only.

## Questions

| ID | Question | Status | Answer |
|----|----------|--------|--------|
| Q-01 | Do we need multi-currency in the first release? | open | — |
| Q-02 | Do we round per line item or per total? | open | — |
