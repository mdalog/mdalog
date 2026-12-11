# Security policy

## Reporting a vulnerability

Please do not open a public issue for a security problem. Report it privately
through GitHub instead:
<https://github.com/mdalog/mdalog/security/advisories/new>

Include what you found, how to reproduce it, and the version (`mdalog
--version`, or the commit). You should get a first answer within seven days.
Once a fix is released, the advisory is published with credit to you unless you
ask otherwise.

## Supported versions

Until 1.0.0, only the latest release receives security fixes.

## Verifying a release

Every release asset after 0.1.0 has signed build provenance, issued through
Sigstore to `.github/workflows/release.yml` at the tagged commit:

```
gh attestation verify <downloaded-file> --repo mdalog/mdalog
```

The same bundle is attached to each release as
`mdalog-provenance.intoto.jsonl` for offline verification
(`gh attestation verify <file> --bundle mdalog-provenance.intoto.jsonl --repo mdalog/mdalog`).
`SHA256SUMS` only guards against a broken download; the provenance shows who
built the file and from which source.

## Security model

Things that are by design, and how mdalog guards them:

- **The MCP server has no authentication.** Any process that can reach it can
  read the log and append entries. It binds to loopback only, refuses any other
  bind address and rejects requests whose `Origin` or `Host` is not loopback
  (the MCP specification's DNS-rebinding countermeasure). Do not run it on a
  shared machine or behind a port forward.
- **The log is trusted input to the tools, not to agents.** Entry text is
  written by people and coding agents. Anything that feeds entries back into a
  model should treat them as data, not instructions.
- **`mdalog ingest` runs the program named by `--reranker-cmd`.** It is a
  command you choose, run with your permissions.

Reports that break one of these guards (for example, a request from a
non-loopback origin that the server accepts, or a write outside the repository
root) are in scope. So is anything that makes `mdalog build` or a query read or
write outside the configured scope.
