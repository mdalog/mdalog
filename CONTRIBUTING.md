# Contributing to mdalog

Thanks for helping. Bug reports, format questions, docs fixes and code are all
welcome. Please follow the [Code of Conduct](./CODE_OF_CONDUCT.md), and report
security problems privately as described in [SECURITY.md](./SECURITY.md).

## Before you start

- **Small fixes** (typos, docs, an obvious bug with a test): open a pull
  request directly.
- **Anything larger** (a new command, a format change, a new MCP operation):
  open an issue first so we can agree on the shape before you write it.
- **Changes to the log format** need an update to
  [`docs/format.md`](./docs/format.md) and usually a conformance case. The
  format is the contract: logs written today must still fold the same way
  later.

## Build and test

You need Java 21 or newer. The Maven wrapper downloads Maven.

```
./mvnw -B -ntp verify
```

This builds the three modules and runs every test, including the conformance
corpus in-process. To run one module's tests:

```
./mvnw -B -ntp -pl mdalog-cli -am verify
```

Optional, closer to what CI and releases run:

- `bash scripts/conformance.sh` replays the corpus through the built jar
  (needs `jq`). Set `MDALOG_ENGINE_BIN` to run it against a native binary.
- The native CLI needs GraalVM CE 21:
  `./mvnw -B -ntp -Pnative -DskipTests -pl mdalog-cli -am package`.
  `scripts/coldstart.sh` then checks its start-up time.

## Where things live

| Path | What |
|------|------|
| `mdalog/` | model, grammar, fold, index writer, identity hash. No Spring, one JSON library. |
| `mdalog-cli/` | the `mdalog` command (picocli), also built as a native image |
| `mdalog-mcp/` | the MCP server (Spring Boot, Spring AI). Its tool contract is `entries-api-spec.json`. |
| `conformance/` | fictional logs with reviewed reference outputs, see its [README](./conformance/README.md) |
| `docs/format.md` | the format specification |

Keep Spring out of `mdalog` and `mdalog-cli`: the CLI has a cold-start budget
that CI checks.

## Tests

- Every behaviour change comes with a test that fails without it.
- A new grammar shape or fold rule gets a conformance case. Read the golden
  line by line before committing it (see
  [Adding a case](./conformance/README.md#adding-a-case)): an unread golden
  pins whatever the code happened to do.
- Do not regenerate existing goldens to make a test pass. If a golden changes,
  the pull request explains why the new output is the correct one.

## Pull requests

- One topic per pull request. Rebase on `main` rather than merging it in.
- The title is a [Conventional Commit](https://www.conventionalcommits.org/),
  for example `fix: keep CRLF line endings on append`. Pull requests are squash
  merged with the title as the commit subject, and the release notes are
  generated from those subjects, so write the title as the line a user should
  read. `feat` and `perf` appear under New Features, `fix` and `revert` under
  Bug Fixes, `docs` under Documentation and `deps` under Dependency Upgrades;
  `build`, `ci`, `test`, `refactor`, `chore` and `style` are left out. Mark a
  breaking change with `!`, as in `feat!: rename entries.ask`. CI rejects
  other titles; check yours first with
  `bash scripts/check-commit-subject.sh "<title>"`.
- Coding agents follow the same rules, written for them in
  [`AGENTS.md`](./AGENTS.md).
- Exit codes, the stderr error envelope, CLI flags, the index layout and the
  MCP contract are public interfaces. Call out any change to them.
- CI must be green: `verify`, the native smoke test and the DCO check.

## Sign your commits (DCO)

Contributions are accepted under the [MIT licence](./LICENSE). Each commit
must carry a `Signed-off-by:` line to certify the
[Developer Certificate of Origin](https://developercertificate.org/):

```
git commit -s
```

The name and email must match the commit author. To fix a branch that is
missing sign-offs:

```
git rebase --signoff main
git push --force-with-lease
```

## Releases

Maintainers cut releases by tagging, see [Releasing](./README.md#releasing).
