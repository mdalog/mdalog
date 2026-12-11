# Instructions for coding agents

These rules apply to every coding agent working in this repository (Claude
Code, Codex, Cursor, Copilot and others) and to the people driving them. They
are the same rules as in [CONTRIBUTING.md](./CONTRIBUTING.md); the ones that
shape what ships are also enforced by CI, so breaking them fails a check rather
than going unnoticed.

## Changes reach `main` only through pull requests

- Work on a branch and open a pull request into `main`. Never push to `main`
  directly, and never force-push it (the repository ruleset blocks both).
- Pull requests are **squash merged**: the pull request title becomes the one
  commit subject on `main`. Commit messages on your branch are not published.
- Sign off every commit with `git commit -s`. The name and email must match the
  commit author (the DCO check fails otherwise).

## The pull request title is a line in the release notes

Release notes are generated from the commit subjects on `main` by git-cliff
([`cliff.toml`](./cliff.toml)). Nobody edits them by hand, so the title you
choose is exactly what users read. It must be a Conventional Commit:

```
<type>[(<scope>)][!]: <description>
```

| Type | Appears in the release notes under |
|------|-------------------------------------|
| `feat`, `perf` | New Features |
| `fix`, `revert` | Bug Fixes |
| `docs` | Documentation |
| `deps` | Dependency Upgrades |
| `build`, `ci`, `test`, `refactor`, `chore`, `style` | (left out) |

- Add `!` after the type for a change that breaks the CLI flags, exit codes,
  the stderr error envelope, the index layout or the MCP contract
  (`feat!: rename entries.ask to entries.query`). It is listed under Breaking
  Changes.
- The scope is optional and lower case (`fix(cli): ...`).
- Write the description for a user of mdalog: what changes for them, not how
  the code changed. No full stop at the end; at most 100 characters in all.
- Pick the type by what the user gets. A change only to CI, the website or the
  build is not a feature.

Check the title before opening the pull request. This is the same script CI
runs on every pull request title and on every commit that reaches `main`:

```bash
bash scripts/check-commit-subject.sh "fix: keep CRLF line endings on append"
```

If you change the allowed types, change `scripts/check-commit-subject.sh`,
`cliff.toml` and the table above together.

## Do not write release notes

There is no `CHANGELOG.md`. Do not add one, and do not add release-note text to
pull requests, commits or the README: the title is the release note. To see the
notes the next release would get, run
`GITHUB_TOKEN=$(gh auth token) git cliff --unreleased --bump`.

## Build and test

- `./mvnw -B -ntp verify` must pass. It builds all modules and runs the tests,
  including the conformance corpus.
- Every behaviour change comes with a test that fails without it.
- Never regenerate an existing conformance golden to make a test pass. Read a
  new or changed golden line by line; see
  [conformance/README.md](./conformance/README.md#adding-a-case).
- A change to the log format updates [`docs/format.md`](./docs/format.md).

## Workflows

- Pin every GitHub Action to a full commit SHA with a version comment
  (`uses: actions/checkout@<sha> # v7.0.1`).
- Never pass untrusted text (pull request titles, branch names, issue text)
  into a `run:` script directly; pass it through `env:`.
