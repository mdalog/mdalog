## What and why

<!-- What does this change, and what problem does it solve? Link the issue: Fixes #123 -->

## How it was tested

<!-- New or changed tests, conformance cases, commands you ran. -->

## Checklist

- [ ] `./mvnw -B -ntp verify` passes
- [ ] Tests cover the change; any new or changed golden was read line by line
- [ ] `docs/format.md` updated if the log format changed
- [ ] The title is a Conventional Commit (`feat: ...`, `fix: ...`); it becomes the line in the release notes
- [ ] Changes to CLI flags, exit codes, the index layout or the MCP contract are called out above
- [ ] Every commit is signed off (`git commit -s`)
