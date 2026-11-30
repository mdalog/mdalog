# mdalog format specification

mdalog (MarkDownAppendLog) keeps a typed, cross-referenced decision log in plain Markdown. Entries are appended as single lines and never edited in place. A deterministic build turns the Markdown into a JSON index. This document specifies what an entry is, how it is written, how the index is derived and which rules the tooling enforces.

## Contents

1. [Model](#1-model)
2. [Entry types and identifiers](#2-entry-types-and-identifiers)
3. [Authoring forms](#3-authoring-forms)
4. [Status](#4-status)
5. [Typed edges](#5-typed-edges)
6. [The fold](#6-the-fold)
7. [Graph registry and configuration](#7-graph-registry-and-configuration)
8. [The generated index](#8-the-generated-index)
9. [Content-addressed identity](#9-content-addressed-identity)
10. [Appending entries](#10-appending-entries)
11. [Validation rules](#11-validation-rules)

## 1. Model

An entry is one self-contained statement: a decision, a principle, an open question, a finding, a thesis or an observation. It has an identifier, a type, a status, a content text, the file and line that define it, and links to other entries.

A graph is a named set of entries with its own identifier prefix, type map, source files and index file. A repository can hold several graphs. An identifier is unique within its graph.

Markdown is the source of truth and the index is a build product. `mdalog build` reads a graph's source files, recognises definition lines, folds them into one record per identifier and writes the index. The same inputs produce the same index, apart from the `generated_at` timestamp. An existing definition line is never changed. A change of mind, an answer or a correction is recorded as a new entry whose typed edges (section 5) change how the older entry is read.

## 2. Entry types and identifiers

### 2.1 Types

A graph declares its types as a map from type name to identifier letter. The built-in default graph declares six:

| Letter | Type | Meaning |
|---|---|---|
| `D` | `decision` | A choice that was made, with its rationale. |
| `P` | `principle` | A rule the project follows. May carry a short authored name. |
| `Q` | `question` | Something unresolved, tracked until answered. |
| `F` | `finding` | A verified fact. |
| `T` | `thesis` | A claim under exploration. |
| `O` | `observation` | A noticed pattern. |

Other graphs declare their own maps (for example a `hypothesis` or `risk` type). A letter has meaning only against the type map of its graph. An identifier whose letter the graph does not declare gets the type `unknown`.

### 2.2 Identifiers

A numbered identifier is `<idPrefix><letter>-<number>`: `D-01` in an unprefixed graph, `RX-D-01` in a graph whose `idPrefix` is `RX-`.

- The canonical form pads the number to at least two digits. `D-7` is read as `D-07`; `D-120` stays as it is.
- Numbers are never reused. An entry that no longer applies keeps its identifier and becomes `reversed` (section 4).
- Gaps are allowed. Every referenced identifier must resolve; the sequence need not be contiguous.
- Write identifiers bare. The row grammar of unprefixed graphs unwraps `**D-01**` at the start of a definition line. Elsewhere, emphasis around an identifier carries no meaning.

An entry can also be keyed by a content address: `entry_` followed by exactly twelve lowercase hexadecimal digits, for example `entry_7c8932a5a01b` (section 9). An address can stand wherever a numbered identifier can: at the head of a definition line, as an edge target and as a reference in prose.

## 3. Authoring forms

A definition is recognised by the shape of the start of a line. An identifier in the middle of a line is a reference, never a definition. The accepted shapes depend on the graph's grammar (section 7.3).

### 3.1 Row grammar (unprefixed graphs)

Three forms, each with a numbered identifier or a content address:

```markdown
| D-01 | Cache entries expire after 15 minutes. | §2 |
- Q-01 — Should expiry be configurable per tenant?
F-01 — Median entry lifetime in the trace is 11 minutes.
```

- Table row: the line starts with `| `, then the identifier, then ` | `.
- Bullet: the line starts with `- `, then the identifier, then a separator.
- Paragraph: the line starts with the identifier, then a separator.

The separator is an em dash or a hyphen with whitespace on both sides. A parenthesised tag may sit between the identifier and the separator. In a table row it is a single token without spaces (`| D-03 (draft) |`); in the other two forms it is any parenthetical without quotes or nested parentheses. The tag is not part of the content.

A table row is read as cells after the identifier:

```markdown
| D-02 | Expiry is configurable per namespace. | §2      | @refines(D-01) @derived-from(F-01) |
```

- The first cell is the content.
- The last cell is the edge cell when the row has at least three cells after the identifier and the last one contains an `@type(target)` token (section 5).
- A literal pipe inside a cell is written `\|` and decoded to `|` in the content. If an unescaped pipe makes a row wider than three cells, the surplus cells are joined back into the content and the section and edge cells are taken from the right.

This grammar reads every line of a file, including lines inside fenced code blocks.

### 3.2 Principle names

A principle may carry an authored kebab-case name. Three shapes are read:

```markdown
| P-01 | `bounded-staleness` | No reader sees data older than the expiry. | D-01 |
| P-02 | explicit-invalidation | Writers invalidate explicitly. | D-02 |
| P-03 | single-writer — One process owns each namespace. | §4 | @implements(D-01) |
```

1. A backticked name at the head of the row, in its own cell or directly before the statement.
2. A bare name in a cell of its own.
3. A bare name of two or more hyphen-joined segments followed by an em dash, fused into the content cell.

When the name has its own cell (`P-01`, `P-02`), the next cell is the statement and the one after it is the edge cell. There, a bare list of identifiers separated by spaces or commas is read as `derived-from` edges, so `P-01` derives from `D-01`.

### 3.3 Strict table grammar (prefixed graphs)

A prefixed graph without a named extractor accepts only the table-row form with single spaces: `| RX-D-01 | content | section | edges |`, optionally with a single-token tag after the identifier. Bold is not unwrapped and lines inside fenced code blocks are ignored. Cells honour the `\|` escape and wide rows are anchored from the right as in section 3.1. Edge targets are stored as written, without zero padding.

### 3.4 Lenient grammar

A graph that sets `"extractor": "programme"` uses a grammar for hand-written registers. It accepts four forms, tried in this order on each line outside fenced code blocks:

```markdown
| `RX-D-01` | Sample at 1 Hz. | §1 |
#### RX-D-02 — Keep raw samples for 30 days
- **RX-Q-01 — Retention.** Is 30 days enough?
RX-F-01 — Storage grows by 2 GB per day.
```

- Table row and heading accept the identifier bare, bold or in backticks. The bullet form accepts it bare or bold.
- The content is the rest of the matched line plus up to three continuation lines, with whitespace collapsed and capped at 600 characters. A blank line, heading, table row, bullet or a line starting with an identifier ends the continuation.
- The first definition of an identifier across all source files wins. These entries carry `"provenance": "defined"`.
- An identifier of the graph that is mentioned but never defined becomes a stub entry. Its content is the first line that cites it (capped at 300 characters), with `"provenance": "cited"` and no references.
- No typed edges are read. Questions start `open`, every other type `settled`.

### 3.5 References and slug

Every identifier mentioned in a row after its head, in any cell, goes into the entry's `references` list: in canonical form, in order of first mention, without duplicates and without the entry's own identifier. The row `| D-04 | Follows from D-01 and answers Q-01. | §3 |` yields `"references": ["D-01", "Q-01"]`. References are untyped. Only an explicit `@type(target)` token creates a typed edge.

The two row grammars recognise a fixed set of identifier shapes in prose and edge cells, independent of the graph's type map: `[DPQTFO]-<digits>`, `PD-[DHFRQPU]-<digits>` (the built-in `pdlc` graph) and `entry_<hex>`. A match glued to a preceding ASCII letter or digit is part of a longer token and is ignored, so `XP-12` does not yield `P-12`. The lenient grammar recognises its own graph's identifiers and the first two shapes.

Every entry gets a derived display label, the `slug`. It is the authored name when there is one. Otherwise it is built from the content: backticks, asterisks and underscores removed, cut at the first clause end (`.`, `,`, `;` or `:` followed by a space or the end), lowercased, runs of other characters replaced by one hyphen, limited to ten words and 60 bytes on a word boundary. The slug is not an identity and need not be unique.

## 4. Status

| Value | Meaning |
|---|---|
| `settled` | Accepted and in force. |
| `open` | Unresolved. |
| `partially-resolved` | A partial answer is recorded. |
| `resolved` | Answered. |
| `reversed` | No longer in force; superseded or retracted. |
| `speculative` | Part of the vocabulary. No built-in grammar assigns it. |

Default status: in the row grammar and the lenient grammar a question starts `open` and every other type `settled`. In the strict table grammar `decision`, `principle`, `finding`, `thesis` and `observation` start `settled` and every other type starts `open`.

A later table cell whose whole text is a status word overrides the default. The words are checked in this order: `resolved`, `partially-resolved` (also `partially resolved`), `partial` (read as `partially-resolved`), `open`, `reversed`. This applies to every type, so a section cell that reads `open` makes a decision open.

```markdown
| Q-02 | How are tombstones compacted? | resolved | Nightly sweep, see D-04. |
```

The fold (section 6) applies two transitions. Neither is written on the target's own line:

- `@supersedes(X)` on another entry sets X to `reversed` and records `superseded_by`. This reverses a decision, and it also retires a duplicate: append an entry that supersedes the redundant one and explains why.
- `@resolves(Q)` on another entry sets an `open` Q to `resolved` and records `resolved_by`.
- There is no transition back. A reversed entry stays reversed. To revive its content, append a new entry.

A grammar supplied from outside (section 7.3) may leave `status` absent for a domain without a lifecycle. Such an entry never matches a status query as parsed, but a `supersedes` edge still sets it to `reversed`.

## 5. Typed edges

### 5.1 Syntax

Typed edges are written in the edge cell of a table row as whitespace-separated tokens:

```markdown
| D-05 | Namespaces are isolated per tenant. | §3 | @supports(D-02) @resolves(Q-01) |
```

- A token is `@<type>(<target>)`. The type matches `[a-z][a-z-]*`. The target is one identifier in a shape from section 3.5.
- Type names use hyphens. A token spelled with an underscore (`@derived_from(...)`) is not an edge and stays text.
- Edges are stored in cell order as `{"type": ..., "target": ...}` in the entry's `relationships` list.
- A retraction takes three comma-separated arguments, `@retracts(<entry>,<type>,<target>)`, and is stored as `{"type": "retracts", "entry": ..., "edge_type": ..., "target": ...}`. A retraction with a malformed argument is dropped.
- The parser accepts any type name of the right shape. The ratified vocabulary classifies those names; it does not restrict parsing.

### 5.2 Ratified vocabulary

The vocabulary is kept in `conformance/edge-types.json` under `ratified`.

| Type | Meaning | Effect in the fold |
|---|---|---|
| `implements` | This entry puts the target into practice. | none |
| `derived-from` | This entry is justified by the target. | none |
| `supports` | This entry reinforces the target. | none |
| `contradicts` | This entry conflicts with the target. | none |
| `references` | Typed form of a plain mention. | none |
| `supersedes` | This entry replaces the target. | target becomes `reversed`, gets `superseded_by` |
| `superseded-by` | Inverse of `supersedes`. Not the authoring direction. | in prefixed graphs folded like `supersedes` |
| `anchor` | This entry is anchored to a foundational target. | none |
| `amends` | This entry's other edges belong to the target. | edges move to the target (6.2) |
| `refines` | This entry narrows or sharpens the target without reversing it. | none |
| `resolves` | This entry answers the target question. | `open` target becomes `resolved`, gets `resolved_by` |
| `closes` | This entry records that it answers the target. Provenance only. | none |
| `retracts` | Names an existing edge whose effect is cancelled. | the named edge is skipped by the overlays (6.3) |

The same file lists four names under `held_for_scrutiny`: `relates-to`, `blocks`, `composes` and `generalises`. They parse like any other edge, have no fold effect and are not in the ratified set.

## 6. The fold

The build turns parsed definitions into index records in a fixed order: deduplicate, sort, amend, collect retractions, apply supersession, apply resolution.

### 6.1 Deduplicate and sort

When several lines define the same identifier, the first in scan order is kept whole and the others are dropped with their references and edges. Scan order is the order of the graph's source files (section 7.4), then line order.

Entries are then sorted by identifier: plain string order in an unprefixed graph (so `D-100` sorts before `D-11`), numeric-aware order in a prefixed graph.

### 6.2 Amendment

An entry that carries exactly one `@amends(T)` gives its other edges to T:

```markdown
| D-06 | Records that D-05 supersedes D-03. | §3 | @amends(D-05) @supersedes(D-03) |
```

- Every edge of the amending entry except `amends` moves to T and is marked `"amended_by": "<amending id>"`. The amending entry keeps only its `amends` edge.
- An edge T already has (same type and target) is not added again. Moved edges are appended to T's list, sorted by type and target.
- Moved edges take effect as if written on T's line. In the example `D-03` gets `"superseded_by": "D-05"`.
- An `amends` edge that names a missing entry or the entry itself has no effect.
- More than one `amends` edge on one entry fails the build.

### 6.3 Retraction

After amendment, every `retracts` edge in the graph forms a tombstone `(entry, type, target)`. An edge that matches a tombstone stays in its entry's `relationships` list, but the supersession and resolution overlays skip it. A tombstone that matches no edge has no effect.

```markdown
| D-11 | Corrects the edge D-10 declared on Q-05. | §5 | @amends(D-10) @retracts(D-10,supersedes,Q-05) @resolves(Q-05) |
```

Here `D-10` wrongly superseded a question. The amendment gives `D-10` the `resolves` edge, the retraction cancels its `supersedes` edge, and `Q-05` ends `resolved` with `"resolved_by": "D-10"`.

### 6.4 Supersession and resolution

For every `supersedes` edge that is not retracted, the target gets status `reversed` and `superseded_by` set to the superseding entry, whatever its previous status. A missing target is ignored. When several edges claim the same target, the build fails in an unprefixed graph; in a prefixed graph the last claimant in identifier order wins.

For every `resolves` edge that is not retracted, a target with status `open` gets status `resolved` and `resolved_by` set to the resolving entry. A target in any other status is left alone. With several answers to one question, the first in identifier order is recorded.

## 7. Graph registry and configuration

### 7.1 `mdalog.config.json`

The registry is the file `mdalog.config.json` at the repository root:

```json
{
  "defaultGraph": "sdlc",
  "graphs": {
    "sdlc": {
      "idPrefix": "",
      "types": { "decision": "D", "principle": "P", "question": "Q", "finding": "F", "thesis": "T", "observation": "O" },
      "sources": ["docs/log.md"],
      "shardDir": "docs/log",
      "index": "index/entries.json"
    }
  }
}
```

| Field | Required | Meaning |
|---|---|---|
| `graphs` | yes | Non-empty object, graph id to definition. |
| `defaultGraph` | no | Graph used when none is named. Must be a declared id. |
| `idPrefix` | no | String placed before the type letter. Default empty. |
| `types` | yes | Object, type name to identifier letter(s). |
| `sources` | yes | Array of repository-relative Markdown files, in priority order. |
| `shardDir` | yes | Directory whose `*.md` files are read after the sources. |
| `index` | yes | Path of the generated index file. |
| `extractor` | no | Grammar selection, a string (7.3). |

These are errors, with no fallback: a config file that does not parse, a graph definition with a missing or wrongly typed field, a request for an undeclared graph, and a registry with several graphs, no requested id and no `defaultGraph`.

### 7.2 Built-in registry and `.entries-config.json`

Without `mdalog.config.json` the built-in registry applies. Its default graph is `sdlc`: no prefix, the six types of section 2.1, the sources `docs/sdlc-design.md`, `docs/tech-spec.md` and `docs/log.md`, shard directory `docs/log`, index `index/entries.json`. The built-in registry also names two prefixed graphs, `pdlc` and `pdlc-clusters`, which share the prefix `PD-`.

A file `.entries-config.json` at the repository root replaces only the source list of the default graph: `{ "sources": ["docs/notes.md"] }`.

`mdalog build` resolves its graph in this order: a graph named on the command line is looked up in the registry; otherwise `.entries-config.json` applies if it exists; otherwise `mdalog.config.json`; otherwise the built-in default graph.

### 7.3 Grammar selection

| `extractor` | Grammar |
|---|---|
| absent, `"row"` or `"lenient-row"` | Chosen by prefix: the row grammar (3.1) for an unprefixed graph, the strict table grammar (3.3) for a prefixed one. |
| `"programme"` | The lenient grammar (3.4). |
| any other string | A fully qualified Java class name that implements `com.mdalog.core.grammar.Grammar` and has a public no-argument constructor. |

An external grammar returns entries with `id`, `type`, `content`, `source` and whatever references and edges it recognises. It does not take part in the fold, which runs unchanged on its output. Its `type` may be a name the graph does not declare. The class must be on the JVM classpath; a class that cannot be loaded is a configuration error. The row grammar needs single uppercase letters as type letters, so a graph that declares none cannot use it.

### 7.4 Source resolution

A build reads the declared sources that exist, in declared order, then every `*.md` file in the shard directory in byte order of the file name, skipping files already listed. A missing declared source produces a warning. If no file is found the build fails. Because the first definition wins (6.1), a declared source takes precedence over a shard.

A shard is a per-workflow log file `<shardDir>/<workflow-id>.md`. Each writer appends to its own shard, so parallel branches do not touch the same file.

## 8. The generated index

### 8.1 Envelope

```json
{
  "generated_at": "2030-01-15T09:30:00Z",
  "source_files": ["docs/log.md", "docs/log/cache-policy-7K2M9Q.md"],
  "counts": { "decision": 2, "finding": 1, "observation": 0, "principle": 0, "question": 1, "thesis": 0, "total": 4 },
  "entries": [ ],
  "forward_references": [ ],
  "near_miss_definitions": [ ]
}
```

| Key | Content |
|---|---|
| `generated_at` | UTC timestamp, `YYYY-MM-DDTHH:MM:SSZ`. |
| `graph` | The graph id. Present for prefixed graphs only, after `generated_at`. |
| `source_files` | Every file read, in scan order. |
| `counts` | One key per declared type in sorted order, zero when empty; then any undeclared type that occurs, sorted; then `total`, the number of entries. |
| `entries` | The folded entries in the sort order of 6.1. |
| `forward_references` | `[{"id", "sources": [{"file", "line"}]}]`, see 8.3. Empty for prefixed graphs. |
| `near_miss_definitions` | `[{"id", "defined_elsewhere", "sources": [{"file", "line", "text"}]}]`, see 8.3. |

### 8.2 Entry object

```json
{
  "id": "D-02",
  "type": "decision",
  "status": "settled",
  "slug": "expiry-is-configurable-per-namespace",
  "content": "Expiry is configurable per namespace.",
  "source": { "file": "docs/log.md", "line": 14 },
  "references": ["D-01", "F-01"],
  "relationships": [{ "type": "refines", "target": "D-01" }, { "type": "derived-from", "target": "F-01" }]
}
```

Keys appear in the order of this table. An optional key without a value is omitted, never written as `null` or an empty list.

| Key | Present | Content |
|---|---|---|
| `id` | always | Canonical identifier or content address. |
| `type` | always | Type name. |
| `status` | unless the grammar left it absent | Section 4. |
| `name` | principles with an authored name | Section 3.2. |
| `slug` | when non-empty | Section 3.5. |
| `content` | always | Content text with `\|` decoded. |
| `source` | always | `file` (repository-relative) and 1-based `line`. |
| `references` | when non-empty | Section 3.5. |
| `relationships` | when non-empty | Edge objects: `type`, then `entry` and `edge_type` on a retraction, `target`, then `amended_by` on a moved edge. |
| `superseded_by` | set by the fold | Section 6.4. |
| `resolved_by` | set by the fold | Section 6.4. |
| `author` | shard entries of an unprefixed graph | `workflow_id`, `workstream_id`, `agent_role`, `ts`; the last three may be `null`. |
| `identity` | when a sidecar record matches | Content address, section 9.2. |
| `provenance` | lenient grammar | `defined` or `cited`. |
| `retraction_note` | lenient grammar | Text attached by that grammar's retraction overlay, together with status `reversed`. |
| `occurrences` | when annotations cite the entry | `[{"type": "code", "path", "line"}]`, sorted by path and line. |

### 8.3 Joined inputs and diagnostics

After the fold, an unprefixed graph is joined with data from outside the log:

- Author: an entry defined in `docs/log/<workflow-id>.md` gets an `author` object. `workstream_id` and `agent_role` come from `.workflow/<workflow-id>/meta.json`. `ts` is the timestamp of the first event in `.workflow/<workflow-id>/workflow-events.jsonl` whose `entry_ref` is the entry's identifier. The path test uses the literal prefix `docs/log/`, whatever `shardDir` the graph declares.
- Identity: see section 9.2.
- Occurrences: `mdalog build --annotations <file>` merges a file of the shape `{"annotations": [{"entry_id", "path", "line", "tag"}]}`. An annotation that names an identifier no entry defines fails the build.
- Forward references: every `entry_ref` of the shape `[DPQTFO]-<digits>` that no entry defines, found in a git-tracked `workflow-events.jsonl` (any such file when the repository is not a git work tree), is listed under `forward_references` with the file and line of each occurrence.

`near_miss_definitions` lists lines that start like a definition (optionally after `| ` or `- `, optionally bold, then an identifier at a word boundary) but match no accepted form. `defined_elsewhere` tells whether another line defines the identifier. The number 999 is reserved as a placeholder and never reported. `text` is the line, cut to 200 bytes. The lenient grammar reports no near misses.

## 9. Content-addressed identity

### 9.1 Computing the address

The address of an entry is a function of three strings: the workflow id it was written in, its sequence number within that workflow, and its content.

1. Build the JSON object `{"w":<workflow>,"s":<sequence>,"c":<content>}` in compact form: keys in this order, no whitespace, all three values as JSON strings. The sequence is the decimal number without padding.
2. Escape `"` and `\` with a backslash; backspace, form feed, newline, carriage return and tab as `\b`, `\f`, `\n`, `\r`, `\t`; every other character below U+0020, and U+007F, as `\u00xx` with lowercase hex. Everything else, including `/` and all non-ASCII characters, is written as is.
3. Append one newline, encode as UTF-8 and take the SHA-256 digest.
4. The address is `entry_` followed by the first twelve hex digits of the digest.

Example: workflow `cache-policy-7K2M9Q`, sequence `1` and content `Cache entries expire after 15 minutes.` hash the line

```json
{"w":"cache-policy-7K2M9Q","s":"1","c":"Cache entries expire after 15 minutes."}
```

to the address `entry_7c8932a5a01b`.

The content is the authored text with surrounding whitespace trimmed, as the index reports it, not the pipe-escaped table cell. The sequence number of a new entry is one more than the number of lines in the workflow's sidecar file, or 1 when the file does not exist. Because the workflow id and the sequence salt the hash, writers in different workflows cannot produce the same address and no shared counter is needed. An empty workflow id is valid. It is used for entries that predate per-workflow shards, with the entry's own number as the sequence.

### 9.2 Sidecar records

Addresses are recorded in sidecar files, one per workflow, at `docs/entry-identity/<workflow-id>.jsonl`. The environment variable `MDALOG_IDENTITY_DIR` names a different directory, relative to the repository root. Each line is one JSON object:

```json
{"hash":"entry_7c8932a5a01b","id":"","workflow_id":"cache-policy-7K2M9Q","seq":1,"type":"decision"}
```

`hash` is the address. `id` is the entry's numbered identifier, or empty when the entry is keyed by its address. `workflow_id` (possibly empty) and `seq` are the salt. `type` is the entry's type name; it is optional and not an input to the hash.

The build uses the sidecars as follows:

- A definition line keyed by an address has no type letter. Its type is the `type` of the sidecar record with that `hash`, or `unknown` without such a record.
- In an unprefixed graph an entry gets an `identity` key when a record matches its `(workflow_id, id)` pair, where the workflow id is the entry's author workflow or empty.
- Files are read in byte order of their names. A later record for the same key replaces an earlier one. Blank and unparsable lines are skipped.

### 9.3 Alias register

A numbered identifier can be attached to an address as a human-citable alias. Aliases are kept in one append-only file per graph, next to the shard directory: `<parent of shardDir>/entry-aliases-<graph-id>.jsonl`.

```json
{"identity":"entry_7c8932a5a01b","alias":"D-08","type":"decision","source":"assigned"}
```

`source` is `assigned` for a number given to an address-keyed entry and `mirrored` for a number the entry already had. The first record that claims an alias keeps it, and the first record that names an identity defines its alias. Later conflicting records are ignored on lookup. A missing file is an empty register. A line that is not JSON makes the register invalid.

mdalog reads and audits the register but does not write it. The audit (`mdalog alias-register`) compares the register with the sidecars in `<parent of shardDir>/entry-identity` and reports these problem kinds:

- `malformed_record`: a line that is not an object with the four string fields.
- `malformed_identity`: not `entry_` plus twelve hex digits.
- `identity_assigned_twice`: one identity, two aliases.
- `alias_claimed_twice`: one alias, two identities.
- `alias_does_not_mirror_sidecar`: a `mirrored` record whose alias differs from the sidecar's `id`.
- `identity_not_in_sidecars`.

An address without an alias is not a problem.

## 10. Appending entries

`mdalog add` appends one entry to the shard `<shardDir>/<workflow-id>.md`. On first use it creates the file with the table header `| ID | Content | Section | Edges |`. The rendered line is `| <id> | <content> | <section> | <edges> |`; the edge cell and its closing pipe are left out when the entry has no edges.

- The workflow id has the form `<slug>-<suffix>`: lowercase alphanumeric words joined by hyphens, then a six-character Crockford base-32 suffix, for example `cache-policy-7K2M9Q`.
- Every `|` in content and section is written as `\|`. Content, section and justification must not contain a line break. A rendered line longer than 4096 bytes is refused.
- `--relationships type:target,...` becomes `@type(target)` tokens. The edge cell order is `amends`, the listed relationships, `supersedes`, `retracts`.
- `--supersede X --justification <text>` adds `@supersedes(X)` and prefixes the content with `supersedes X: <text>. `. The two flags are only valid together.
- `--amends T` adds `@amends(T)`; T must differ from the superseded entry. `--retracts E,<type>,X` adds the retraction triple.

Before writing, the command folds the graph and checks that a superseded, amended or retracted entry exists, that the supersede target is not already superseded, and that some entry declares the edge being retracted. In the graph `sdlc` the new line is keyed by its content address. In every other graph it gets the next number for the type: one more than the highest number defined in the graph's files and the locally recorded high-water mark, padded to two digits.

The check and the write run under a lock directory `.entry-assign.lock`. It is placed in `<git common dir>/mdalog`, so all worktrees of a clone share it, or in `docs` outside a git checkout. The shard is copied to a temporary file, the line is appended and the copy is renamed over the original, so a reader never sees a partial line. The sidecar record (9.2) is appended after the line has landed.

`mdalog bundle` writes several entries with the same guarantees, all or none. With `--native` the command also appends a JSON record to `<shardDir>/<workflow-id>.jsonl` with `id`, `type`, `status`, `content`, `section` and `edges` (each `{"type", "target"}`, a retraction additionally with `entry` and `edgeType`).

## 11. Validation rules

Rules enforced when the index is built:

| Rule | Consequence when broken |
|---|---|
| The config file parses and every graph definition is well formed. | Error, exit code 2. |
| The requested graph is declared. | Error, exit code 2. |
| At least one source file exists. | Error, exit code 2. |
| An entry carries at most one `amends` edge. | Build fails, exit code 3. |
| In an unprefixed graph no target is superseded by more than one edge. | Build fails, exit code 3. |
| Every annotation names a defined entry. | Build fails, exit code 3. |
| An identifier is defined once. | Later definitions are dropped; the first wins. |
| A line that starts like a definition matches an accepted form. | Reported under `near_miss_definitions`. |
| An event-log reference names a defined entry. | Reported under `forward_references`. |

Errors are printed on standard error as a JSON object with an `error` message and, where applicable, a `details` object.

`mdalog validate` checks the `supersedes` edges of a built graph independently of the fold. It reports, as JSON with `ok` and `violations`, two kinds: `cycle` (a chain of `supersedes` edges that returns to its start) and `double_supersede` (a target claimed by more than one `supersedes` edge, in any graph). It exits 0 when there is no violation and 1 otherwise.

Rules the format relies on, which authors and writers must keep:

- Definition lines are never edited or removed after they are committed.
- Identifiers are never reused.
- Every identifier used as an edge target or reference resolves to a defined entry. An unresolved target does not fail the build; the supersession and resolution overlays ignore it.
- The index file is never edited by hand. It is regenerated from the Markdown.
