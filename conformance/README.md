# The conformance corpus

Small, fictional logs, each with a recorded reference output (a golden).
`scripts/conformance.sh` replays every case through the built CLI and
strict-diffs the result against its golden. `ConformanceCorpusTest` does the
same in-process, so `mvn verify` covers the corpus without a shell or `jq`.
Pass one or more case names (`scripts/conformance.sh sdlc`) to replay only
those. `MDALOG_ENGINE_BIN=<binary>` runs the corpus through a native binary
instead of the jar.

The corpus keeps retired and malformed row shapes. A real log sheds them as its
project matures, so a diff against a real log stops covering them, and that is
where a grammar change breaks.

## Cases

| case | graph | what it pins |
|---|---|---|
| `sdlc/` | bare (no `--graph`) | every row form, the whole declared edge vocabulary as source tokens, the retired and malformed forms, the overlay folds, near misses, forward references, the author overlay |
| `programme/` | `research-cf` | the lenient grammar's four head forms, the cited stub, and that this grammar has no typed-edge path |
| `config-sources/` | bare | the `.entries-config.json` source list replaces the default source files |
| `config-empty-sources/` | bare | `"sources": []` gives an error envelope on stderr and exit 2, not an empty index |
| `annotations-invalid/` | bare | an invalid `annotations.json` next to `--out` gives exit 3 and an error envelope naming a file below the scope root |

Each case has a `case.json` naming its graph argument, its expected exit code
and its golden under `expected/`. `conformance/edge-types.json` is the declared
edge vocabulary. It lives here so the test can check coverage against it.

## Asserted coverage

`ConformanceCorpusTest` fails if any of this stops holding:

- All 17 declared edge types reach a golden as a relationship: 13 `ratified`
  plus 4 `held_for_scrutiny`. The test counts them, so the number cannot
  drift. One type outside the vocabulary is covered too, since the grammar
  admits any `[a-z][a-z-]*` token.
- `@retracts(entry,type,target)` appears as a source token in its well-formed
  and its malformed shapes. It is the only three-argument form in the grammar.
- The retired underscore spelling of an edge type is read as prose on both row
  shapes: the canonical row and the name-stripped principle row.

## Adding a case

1. Make a directory with the log files and a `case.json`.
2. Build the expected output and read it line by line. Commit it under
   `expected/` only when every entry in it is what the format specifies
   ([`docs/format.md`](../docs/format.md)). An unread golden pins whatever the
   build happened to do.
3. Run `scripts/conformance.sh` to confirm the case replays.

The script and the test copy each case to a temp dir before every build, so a
case is never read in place inside this repository's git work tree.
