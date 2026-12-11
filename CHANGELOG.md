# Changelog

All notable changes to mdalog are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/). Until 1.0.0 the CLI flags, the MCP
tool contract and the index layout may still change between minor versions.

## [Unreleased]

### Added

- Release assets carry signed SLSA build provenance: check a download with
  `gh attestation verify <file> --repo mdalog/mdalog`, or offline against the
  attached `mdalog-provenance.intoto.jsonl`.
- CodeQL analysis of the Java sources and the workflows on every pull request.

## [0.1.0]

First public release.

### Added

- Log format: typed entries as Markdown bullets or table rows, specified in
  `docs/format.md`. Entries supersede, amend, resolve or retract earlier ones,
  and the fold computes the current state without editing history.
- Content-addressed entry ids (`entry_<hash>`), so branches can add entries and
  merge without a central number allocator.
- `mdalog` CLI: `build`, the query commands (`by-id`, `by-type`, `by-status`,
  `referencing`, `referenced-by`, `relationships`, `relating-to`, named
  queries), `add`, `bundle`, `identity`, `alias-register`, `validate`, `ingest`
  and `pr-event`.
- `mdalog-mcp`: the `entries.*` operations as MCP tools over Streamable HTTP,
  bound to loopback and validated against `entries-api-spec.json`.
- Conformance corpus under `conformance/`, replayed by `mvn verify` and by
  `scripts/conformance.sh` against a built jar or native binary.
- Release artifacts: `mdalog.jar`, `mdalog-mcp.jar` and native `mdalog` and
  `mdalog-mcp` binaries for linux-x64, linux-arm64, macos-arm64, macos-x64 and
  windows-x64, built with GraalVM for JDK 25.

[Unreleased]: https://github.com/mdalog/mdalog/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/mdalog/mdalog/releases/tag/v0.1.0
