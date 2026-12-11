# Configuration

mdalog reads its settings from one optional file, `mdalog.config.json`, at the
repository root, plus a few environment variables. This page is the practical
reference; the normative rules are in
[the format specification, section 7](./format.md#7-graph-registry-and-configuration).

## Graphs

A **graph** is one log: a set of Markdown files, a map of entry types to
identifier letters, and an index file. Most repositories need exactly one. A
repository can hold several, for example a product log and an architecture
register, each with its own identifiers and index.

## `mdalog.config.json`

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

| Field | Required | Meaning |
|-------|----------|---------|
| `graphs` | yes | Graph id → definition. At least one. |
| `defaultGraph` | with several graphs | The graph used when a command names none (`--graph`). Must be one of the ids. |
| `types` | yes | Type name → identifier letter. |
| `sources` | yes | Markdown files to read, relative to the repository root, in priority order. Missing files are skipped with a warning; if none exists the build fails. |
| `shardDir` | yes | Directory of per-workflow files (`<workflow-id>.md`) that `mdalog add` writes. Its `*.md` files are read after `sources`. |
| `index` | yes | Where `mdalog build` writes the index, and where queries read it. |
| `idPrefix` | no | Text before the type letter, for example `"ARCH-"` gives `ARCH-D-01`. Default: none. |
| `extractor` | no | Which grammar reads the files. Leave it out; see [Grammars](#grammars). |

A config file that does not parse, a graph with a missing or mistyped field, or
an unknown graph id stops the command with exit code 2 and a JSON error on
stderr. There is no silent fallback.

Check what mdalog sees with `mdalog graphs`: it lists every graph, where the
registry came from, and whether each index exists.

### Why the default graph is called `sdlc`

The graph id `sdlc` is special in two ways:

- It is the built-in default. Without any config file, mdalog uses an `sdlc`
  graph with the six types, the sources `docs/sdlc-design.md`,
  `docs/tech-spec.md` and `docs/log.md`, shard directory `docs/log` and index
  `index/entries.json`. Those first two files are a convention from the
  project mdalog grew out of: a design document and a technical specification
  that hold numbered entries alongside their prose. If you don't have them,
  each build warns that they are missing, which is harmless but noisy.
- `mdalog add` gives new entries in the `sdlc` graph a content address
  (`entry_7c8932a5a01b`) instead of the next number, so parallel writers never
  collide. In every other graph it hands out the next number.

So for a typical project, declare a graph called `sdlc` and list your own
sources, as in the example above.

### Only replacing the source list

If the built-in default suits you except for the file list, a smaller file
`.entries-config.json` replaces only the sources of the default graph:

```json
{ "sources": ["docs/log.md", "docs/adr/decisions.md"] }
```

When both files exist, `.entries-config.json` wins for an `mdalog build` that
names no graph.

## Several graphs

```json
{
  "defaultGraph": "sdlc",
  "graphs": {
    "sdlc": {
      "types": { "decision": "D", "principle": "P", "question": "Q", "finding": "F", "thesis": "T", "observation": "O" },
      "sources": ["docs/log.md"],
      "shardDir": "docs/log",
      "index": "index/entries.json"
    },
    "arch": {
      "idPrefix": "ARCH-",
      "types": { "decision": "D", "risk": "R" },
      "sources": ["docs/architecture/log.md"],
      "shardDir": "docs/architecture/log",
      "index": "index/arch.json"
    }
  }
}
```

Name the graph on each command: `mdalog build --graph arch`,
`mdalog by-type risk --graph arch`,
`mdalog add --graph arch --type decision ...` (which writes the next number,
`ARCH-D-02`).

A prefixed graph reads only table rows (`| ARCH-D-01 | content | section | edges |`).

**Current limits of custom graphs.** The parsers recognise references and edge
targets only in the built-in identifier shapes (`D-01`, `PD-D-01`,
`entry_…`). So in a graph with a custom prefix or custom letters, a mention of
`ARCH-R-01` in another row is not recorded as a reference, `mdalog add
--relationships` refuses it as a target, and the MCP tools serve only the
`sdlc` graph and the built-in `pdlc` graph. Use the default six types when you need links between entries.

## Grammars

`extractor` picks how lines are read:

| Value | Grammar |
|-------|---------|
| absent | The row grammar: bullets, table rows and paragraphs for an unprefixed graph; strict table rows for a prefixed one. |
| `"programme"` | A lenient grammar for hand-written registers: headings, bold or backticked identifiers, multi-line content. It reads no typed edges. |
| a Java class name | Your own implementation of `com.mdalog.core.grammar.Grammar`, on the JVM classpath (jar only, not the native binary). |

The row forms are specified in [format.md, section 3](./format.md#3-authoring-forms).

## Environment variables

| Variable | Used by | Meaning |
|----------|---------|---------|
| `WORKFLOW_ID` | `add`, `bundle` | Default for `--workflow-id`. Format: `<slug>-<6 Crockford base-32 chars>`, see [Getting started](./getting-started.md#5-append-from-a-tool-or-an-agent). |
| `MDALOG_REPO_ROOT` | queries | Repository root to read `mdalog.config.json` from. Default: the working directory. |
| `MDALOG_IDENTITY_DIR` | `build`, `add`, `identity` | Where identity sidecars live, relative to the root. Default: `docs/entry-identity`. |

## Files mdalog writes

| Path | Written by | Commit it? |
|------|------------|------------|
| the `index` path (`index/entries.json`) | `mdalog build` | optional; it is rebuilt from the Markdown |
| `<shardDir>/<workflow-id>.md` | `mdalog add`, `bundle` | yes |
| `docs/entry-identity/<workflow-id>.jsonl` | `mdalog add`, `bundle` | yes |
| `.workflow/<workflow-id>/` | `mdalog add`, `bundle` | yes, it supplies entry timestamps |
| `.git/mdalog/` (or `docs/.entry-assign.lock` outside git) | `mdalog add`, `bundle` | no, it is a lock |
