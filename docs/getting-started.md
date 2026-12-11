# Getting started

This guide takes you from an empty repository to a log you can query and append
to, in about ten minutes. It assumes you have [installed](../README.md#install)
`mdalog`, either as a native binary on your `PATH` or as
`alias mdalog='java -jar /path/to/mdalog.jar'`.

A finished version of what you build here is in
[`examples/pricing/`](../examples/pricing/README.md).

## 1. Write a log

An entry is one line of Markdown that starts with an identifier: a type letter,
a dash and a number. The six types are `D` decision, `P` principle, `Q`
question, `F` finding, `T` thesis and `O` observation. Bullets and table rows
both work:

```markdown
# Pricing log

- D-01 — Prices are stored as integer cents.
- D-02 — Rounding is half-up.

| ID | Question | Status | Answer |
|----|----------|--------|--------|
| Q-01 | Do we need multi-currency in the first release? | open | — |
```

Save it as `docs/log.md` in a git repository.

## 2. Tell mdalog where the log is

Without configuration mdalog uses its built-in default graph, which also expects
`docs/sdlc-design.md` and `docs/tech-spec.md` and warns on every build when they
are missing. Add `mdalog.config.json` at the repository root to read only your
log:

```json
{
  "defaultGraph": "sdlc",
  "graphs": {
    "sdlc": {
      "types": { "decision": "D", "principle": "P", "question": "Q", "finding": "F", "thesis": "T", "observation": "O" },
      "sources": ["docs/log.md"],
      "shardDir": "docs/log",
      "index": "index/entries.json"
    }
  }
}
```

Keep the graph id `sdlc`: it is the one that gives new entries content-addressed
ids (step 5). [Configuration](./configuration.md) explains every field.

## 3. Build and query

```
mdalog build                  # Markdown -> index/entries.json
mdalog by-id D-01             # one entry, with its links resolved
mdalog by-status open --ids   # ["Q-01"]
mdalog referencing D-01       # entries that mention D-01
```

Every query prints JSON. Add `--ids` for a list of identifiers, `--count` for a
number, `--full` for every field. `mdalog --list` shows the named queries, such
as `mdalog entries.open-questions`.

The index is a build product. Rebuild it after the Markdown changes; you can
commit it or add `index/` to `.gitignore`.

## 4. Change your mind without editing history

Rows are never edited. To reverse a decision, add a row that supersedes it. To
answer a question, add a row that resolves it. Typed edges go in the last cell
of a table row:

```markdown
| ID | Decision | Section | Edges |
|----|----------|---------|-------|
| D-03 | Rounding is half-even, to avoid an upward bias on large invoices. | rounding | @supersedes(D-02) |
| D-04 | Multi-currency waits for the second release. | scope | @resolves(Q-01) |
```

After `mdalog build`, `D-02` has status `reversed` with `superseded_by: D-03`,
and `Q-01` is `resolved` with `resolved_by: D-04`. Both original rows are
unchanged. The full edge vocabulary (`refines`, `implements`, `derived-from`,
`amends`, `retracts`, ...) is in [the format specification](./format.md#5-typed-edges).

`mdalog validate` checks that no entry is superseded twice and that no chain of
supersessions loops.

## 5. Append from a tool or an agent

Hand-numbered rows work while one person writes the log. When several branches,
people or coding agents write at once, they would pick the same next number.
`mdalog add` avoids that: each writer appends to its own file, and the new entry
gets an id derived from its content.

Every writer needs a **workflow id**: a lowercase slug, a hyphen and six random
characters from the Crockford base-32 alphabet (`0-9` and `A-Z` without `I`,
`L`, `O`, `U`), for example `pricing-7K2M9Q`. The random part keeps two writers
with the same slug apart. Make one per task or agent run:

```
export WORKFLOW_ID="pricing-$(LC_ALL=C tr -dc '0-9A-HJKMNP-TV-Z' </dev/urandom | head -c 6)"
```

`--workflow-id` defaults to `$WORKFLOW_ID`. Then:

```
mdalog add --type decision \
    --content "Totals are rounded once, after summing the line items." \
    --relationships refines:D-03
```

It prints `{"id":"entry_…","intent_id":…,"status":"committed","identity":…}`
and writes:

| Path | What | Commit it? |
|------|------|------------|
| `docs/log/<workflow-id>.md` | the new row, in this workflow's own table | yes |
| `docs/entry-identity/<workflow-id>.jsonl` | the record that ties the address to its workflow and sequence | yes |
| `.workflow/<workflow-id>/` | the workflow's event journal, which gives entries their author timestamp | yes |

An entry with no edge gets a warning, since most entries build on something.
Pass `--standalone` when one genuinely stands alone. `--supersede D-03
--justification "…"` replaces an entry; `mdalog bundle` writes several entries
at once, all or none.

## 6. Connect a coding agent

Run the MCP server in the repository and point your agent at it. The agent can
then query the log and append entries through the same write path as
`mdalog add`. See [MCP server](./mcp.md).

## Where next

- [Configuration](./configuration.md): `mdalog.config.json`, several graphs,
  custom types and environment variables.
- [MCP server](./mcp.md): client setup and the `entries.*` tools.
- [Format specification](./format.md): every row form, the status rules and the
  fold.
