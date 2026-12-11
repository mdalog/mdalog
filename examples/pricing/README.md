# Example: a pricing log

A small, complete mdalog setup you can copy into a repository or run in place.
It shows the common row forms, a reversed decision, an answered question and a
named principle. [Getting started](../../docs/getting-started.md) walks through
the same ideas step by step.

```
examples/pricing/
├── mdalog.config.json   one graph, reading docs/log.md
└── docs/log.md          the log
```

## Try it

```
cd examples/pricing
mdalog build
```

Then ask it things:

| Command | Answer |
|---------|--------|
| `mdalog by-status open --ids` | `["Q-01"]`. `Q-02` was open, but `D-04` resolves it. |
| `mdalog by-status reversed --ids` | `["D-02"]`, superseded by `D-03`. Its row is unchanged. |
| `mdalog by-id D-02` | status `reversed`, `superseded_by: "D-03"` |
| `mdalog by-id Q-02` | status `resolved`, `resolved_by: "D-04"` |
| `mdalog referencing D-01 --ids` | `["P-01"]`: the principle derives from it. |
| `mdalog relating-to D-03 --ids` | `["D-04"]`: `D-04` refines it. |
| `mdalog entries.supersession-chain id=D-03` | `D-02` → `D-03` |
| `mdalog entries.open-questions` | `Q-01` |
| `mdalog validate` | `"ok": true` |

## Add an entry

```
export WORKFLOW_ID="pricing-$(LC_ALL=C tr -dc '0-9A-HJKMNP-TV-Z' </dev/urandom | head -c 6)"
mdalog add --type decision \
    --content "Invoices show prices with two decimals." \
    --relationships references:D-01
mdalog build && mdalog referencing D-01 --ids
```

The new entry lands in `docs/log/$WORKFLOW_ID.md` with an id like
`entry_7e4edbabcfd6`. Everything the commands create is listed in this
example's `.gitignore`, so trying it leaves the repository clean. To start over:
`git clean -fdX examples/pricing`.

## Serve it to an agent

```
mdalog-mcp --mdalog.mcp.repo-root="$PWD"
```

and connect your client as described in [MCP server](../../docs/mcp.md).
