<p align="center">
  <a href="https://mdalog.com/">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="docs/brand/mdalog-logo-dark.svg">
      <img src="docs/brand/mdalog-logo.svg" alt="mdalog" width="320">
    </picture>
  </a>
</p>

<p align="center">
  <b>A decision log that only grows.</b><br>
  Typed Markdown entries in git, with a CLI and an MCP server for people and coding agents.
</p>

<p align="center">
  <a href="https://mdalog.com/">Website</a> ·
  <a href="./docs/format.md">Format spec</a> ·
  <a href="https://github.com/mdalog/mdalog/releases/latest">Download</a> ·
  <a href="./CHANGELOG.md">Changelog</a>
</p>

<div align="center">

[![CI](https://github.com/mdalog/mdalog/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/mdalog/mdalog/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/mdalog/mdalog?include_prereleases&sort=semver&logo=github)](https://github.com/mdalog/mdalog/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/mdalog/mdalog/total?logo=github)](https://github.com/mdalog/mdalog/releases)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/mdalog/mdalog/badge)](https://scorecard.dev/viewer/?uri=github.com/mdalog/mdalog)
[![License: MIT](https://img.shields.io/github/license/mdalog/mdalog)](./LICENSE)
<br>
[![Java 21+](https://img.shields.io/badge/Java-21%2B-ED8B00?logo=openjdk&logoColor=white)](https://adoptium.net/)
[![Native binaries](https://img.shields.io/badge/native-linux%20%7C%20macOS%20%7C%20Windows-F29111?logo=graalvm&logoColor=white)](https://github.com/mdalog/mdalog/releases/latest)
[![MCP server](https://img.shields.io/badge/MCP-server-6E56CF?logo=modelcontextprotocol&logoColor=white)](#mcp-server)
[![Contributor Covenant](https://img.shields.io/badge/Contributor%20Covenant-2.1-4baaaa.svg)](./CODE_OF_CONDUCT.md)
[![DCO](https://img.shields.io/badge/DCO-signed--off-blue)](./CONTRIBUTING.md#sign-your-commits-dco)

</div>

MarkDownAppendLog is an append-only log of typed entries for AI-assisted
software development. Decisions, principles, questions, findings, theses and
observations are Markdown rows in your repository. Entries reference and
supersede each other without losing history. A CLI and an MCP server make the
log queryable for people and coding agents.

- The log is Markdown in git. The index is generated from it and can be rebuilt
  at any time.
- Entries are never edited away. A later entry supersedes, amends, resolves or
  retracts an earlier one, and the fold computes the current state.
- A new entry gets an id derived from its content (`entry_<hash>`), so two
  branches can add entries and merge without a server handing out numbers.
- There is no service and no account. The CLI is a jar or a native binary, and
  the MCP server binds to loopback only.

The format is specified in [`docs/format.md`](./docs/format.md).

## Install

Download from the [latest release](https://github.com/mdalog/mdalog/releases/latest):

| Asset | For |
|-------|-----|
| `mdalog-linux-x64`, `mdalog-linux-arm64`, `mdalog-macos-arm64`, `mdalog-macos-x64`, `mdalog-windows-x64.exe` | native CLI, no Java needed |
| `mdalog-mcp-linux-x64`, `mdalog-mcp-linux-arm64`, `mdalog-mcp-macos-arm64`, `mdalog-mcp-macos-x64`, `mdalog-mcp-windows-x64.exe` | native MCP server, no Java needed |
| `mdalog.jar` | the CLI on any OS with Java 21+ (`java -jar mdalog.jar`) |
| `mdalog-mcp.jar` | the MCP server on any OS with Java 21+ |
| `SHA256SUMS` | checksums of all of the above |

For example, on Apple silicon:

```
curl -fLO https://github.com/mdalog/mdalog/releases/latest/download/mdalog-macos-arm64
curl -fLO https://github.com/mdalog/mdalog/releases/latest/download/SHA256SUMS
shasum -a 256 --ignore-missing -c SHA256SUMS
chmod +x mdalog-macos-arm64 && mv mdalog-macos-arm64 /usr/local/bin/mdalog
xattr -d com.apple.quarantine /usr/local/bin/mdalog   # the binary is not notarized
mdalog --version
```

Changes per version are in [`CHANGELOG.md`](./CHANGELOG.md).

## Build

Requires Java 21. The Maven wrapper fetches Maven itself.

```
./mvnw -B -ntp verify
```

This builds three modules and runs their tests:

```
mdalog/       model, parser, fold, index output, identity hash (no Spring)
mdalog-cli/   command line (picocli), also buildable as a GraalVM native image
mdalog-mcp/   MCP server (Spring Boot, Spring AI) over Streamable HTTP
```

## Quick start

A log is a Markdown file with one entry per bullet or table row:

```markdown
# Decision log

- D-01 — We store prices as integer cents.
- D-02 — Rounding is half-even, see D-01.

| ID | Question | Status | Resolution |
|----|----------|--------|------------|
| Q-01 | Do we need multi-currency? | open | — |
```

Save it as `docs/log.md` in a git repository, then:

```
mdalog build                              # generate the index from the Markdown
mdalog by-id D-02                         # one entry, with its resolved links
mdalog by-status open                     # every open entry
mdalog referencing D-01                   # who cites D-01
mdalog validate                           # audit the supersession lineage
```

To append entries from a script or an agent, give each writer a workflow id,
a slug plus six random Crockford base-32 characters:

```
export WORKFLOW_ID="pricing-$(LC_ALL=C tr -dc '0-9A-HJKMNP-TV-Z' </dev/urandom | head -c 6)"
mdalog add --type decision \
    --content "Prices are shown with two decimals, see D-01." \
    --relationships references:D-01
```

`mdalog add` appends one row to `docs/log/<workflow-id>.md`, records its
identity under `docs/entry-identity/`, and prints
`{"id","intent_id","status","identity"}`.

Without a config file each build also looks for `docs/sdlc-design.md` and
`docs/tech-spec.md` and warns that they are missing. Add an
`mdalog.config.json` to name your own files; see
[Getting started](./docs/getting-started.md).

## Documentation

| Guide | For |
|-------|-----|
| [Getting started](./docs/getting-started.md) | your first log, queries, superseding, appending with a workflow id |
| [Configuration](./docs/configuration.md) | `mdalog.config.json`, several graphs, environment variables, which files to commit |
| [MCP server](./docs/mcp.md) | running the server and connecting Claude Code, Cursor or VS Code |
| [Example](./examples/pricing/README.md) | a complete pricing log to copy or run in place |
| [Format specification](./docs/format.md) | the normative rules: row forms, statuses, typed edges, the fold, identity |

## Command line

```
mdalog build [--graph <id>] [--scope <root>] [--out <file>] [--annotations <file>]
mdalog graphs | by-id <ID> | by-type <t> | by-status <s> | referencing <ID> | referenced-by <ID>
     | relationships <ID> | relating-to <ID> [<edge-type>]
     [--graph <id>] [--entries <path>] [--full] [--links] [--no-links] [--count] [--ids]
mdalog <name.with.dot> [key=value ...] [--graph <id>] [--entries <path>] [--full]   (mdalog --list for the catalogue)
mdalog add   --type <t> --content <text> --workflow-id <id> [--section <s>]
           [--relationships type:target,...] [--supersede <X> --justification <why>]
           [--amends <T>] [--retracts <B>,<T>,<X>] [--standalone] [--native]
           [--graph <id>] [--workflow-dir <path>] [--scope <root>]
mdalog bundle --workflow-id <id> [--workflow-dir <path>] [--graph <id>] [--scope <root>]
           < <JSON array of {type, content, section?, relationships?} specs>
mdalog identity compute --workflow <id> --seq <n> --content-file <path>
     identity seq-for --workflow <id>
     identity record  --workflow <id> --seq <n> --content-file <path> --id <entry-id> [--type <t>]
mdalog alias-register check [--graph <id> | --all] [--coverage] | resolve <entry_hash|ALIAS>
     alias-register path [--graph <id>] | paths
     [--config <mdalog.config.json>] [--identity-dir <dir>] [--register <file>]
mdalog validate [--graph <id>] [--scope <root>]
mdalog ingest --corpus-id <slug> --reranker-cmd <cmd> [--reranker-timeout <seconds>]
           [--graph <id>] [--samples <n>] [--min-score <0..1>] [--min-margin <0..1>]
           [--top-k <n>] [--scope <root>] [<file>]   (default: stdin)
mdalog pr-event --type <t> --content <text> --reference <entry-id> --source-revision <rev>
           [--graph <id>] [--scope <root>]
```

Exit codes: 0 ok, 1 miss, 2 usage error, 3 infrastructure error, 5 malformed
index. Errors are one JSON envelope on stderr. `MDALOG_REPO_ROOT` sets the
repository root for queries. `WORKFLOW_ID` is the default for `--workflow-id`.

`bundle` writes N entries under one lock. Every address is computed before the
first row is written, so `#N` sibling references resolve in both directions. On
failure the files are rolled back to their bytes before the bundle.

`validate` is a read-only audit of the `supersedes` lineage (cycles and
double-supersede conflicts). It exits 1 if it finds anything.

`ingest` turns unstructured text into entries in four stages: segment, type and
anchor, connect, confirm. The CLI calls no model itself. `--reranker-cmd` names
an external program that receives
`{"segment_text","candidates":[{"id","description"}]}` on stdin and answers
`{"candidate_id","rationale"}` on stdout.

`pr-event` writes an explicitly linked event through the same
deterministic write path, with no model call. `--reference` must name an existing entry. The pair
of `--reference` and `--source-revision` is the replay key, so repeating it is a
no-op.

## MCP server

```
java -jar mdalog-mcp/target/mdalog-mcp.jar --mdalog.mcp.repo-root=<repo>   # POST http://127.0.0.1:3737/mcp
```

The `entries.*` operations (`query`, `fold`, `occurrences`, `referenced_in`,
`add`, `commit_bundle`, `ask`, and the `ingest` operations) are MCP tools over
Streamable HTTP. Requests and results of the operations declared in
[`entries-api-spec.json`](./mdalog-mcp/src/main/resources/com/mdalog/mcp/entries-api-spec.json)
are validated against that contract.

[MCP server](./docs/mcp.md) shows how to connect Claude Code, Cursor and
VS Code, and lists the tools.

**The endpoint is unauthenticated.** Any process that can reach it can read the
log and write entries. The server binds to loopback only, refuses any other
address and rejects cross-origin requests. Do not run it on a shared machine.

## Native binaries

```
JAVA_HOME=<GraalVM 25> ./mvnw -B -ntp -Pnative -DskipTests package   # -> mdalog-cli/target/mdalog, mdalog-mcp/target/mdalog-mcp
bash scripts/coldstart.sh mdalog-cli/target/mdalog mdalog/src/test/resources/fixtures/named-query 20 50 D-01
bash scripts/mcp-smoke.sh mdalog-mcp/target/mdalog-mcp mdalog/src/test/resources/fixtures/named-query
```

`scripts/coldstart.sh` measures the process start of `mdalog by-id` and fails
when the median is over the budget (50 ms here). `scripts/mcp-smoke.sh` starts
the server and checks that it answers an MCP `initialize`. Add
`-pl mdalog-cli -am` to build the CLI alone. The `native` profile is off by
default, and the JVM build does not need GraalVM.

## Conformance corpus

[`conformance/`](./conformance/README.md) holds small fictional logs, each with
a recorded reference output. They include retired and malformed row shapes.
`mvn verify` replays them in-process, and `scripts/conformance.sh` replays them
through a built jar or native binary.

## Releasing

1. Move the `[Unreleased]` entries in `CHANGELOG.md` under a new
   `## [X.Y.Z]` heading and add its compare link at the bottom.
2. Optionally run the `release` workflow by hand (Actions → release → Run
   workflow) as a dry run: it builds and smoke-tests every platform and
   publishes nothing.
3. Tag and push: `git tag -s vX.Y.Z -m vX.Y.Z && git push origin vX.Y.Z`.

The tag sets the version (the POM on `main` stays at `-SNAPSHOT`), and
`.github/workflows/release.yml` builds the jars and native binaries and
publishes them with that CHANGELOG section as the release notes. A tag with a
hyphen (`v0.2.0-rc.1`) becomes a pre-release.

## Licence

MIT, see [`LICENSE`](./LICENSE).

## Contributing

See [`CONTRIBUTING.md`](./CONTRIBUTING.md). Contributions are accepted under
the same licence, with each commit signed off (`git commit -s`) to certify the
[Developer Certificate of Origin](https://developercertificate.org/). Please
follow the [Code of Conduct](./CODE_OF_CONDUCT.md), and report security
problems privately as described in [`SECURITY.md`](./SECURITY.md).
