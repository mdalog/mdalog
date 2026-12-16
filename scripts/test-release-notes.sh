#!/usr/bin/env bash
# Checks that cliff.toml renders the release notes we expect, offline, from a
# throwaway repository of squash-merge-shaped commits. Needs git-cliff on PATH.
#
#   bash scripts/test-release-notes.sh
set -euo pipefail

config="$(cd "$(dirname "$0")/.." && pwd)/cliff.toml"
repo="$(mktemp -d)"
trap 'rm -rf "$repo"' EXIT

git -C "$repo" init -q -b main
commit() { git -C "$repo" -c user.name=Test -c user.email=test@example.com commit -q --allow-empty -m "$1" ${2:+-m "$2"}; }

commit "feat: initial release"
git -C "$repo" tag v0.1.0
# A squash merge: GitHub appends " (#N)" to the title and puts the branch's
# commits in the body.
commit "feat(cli): add the export command (#21)" "* add export
* Signed-off-by: Test <test@example.com>"
commit "fix: keep CRLF line endings on append (#22)"
commit "docs: explain the index layout (see #3) (#23)" "Body line ending in (#99)"
commit "ci: speed up the build (#24)"
# #21 reached main under its commit subject, not its retitled PR title;
# cliff.toml maps that exact subject to the intended one.
commit "build(mcp): call the Messages API directly in ClaudeReranker, drop anthropic-java (#21)" "anthropic-java (with kotlin-reflect) made the image too big."

notes="$(cd "$repo" && git cliff --config "$config" --offline --unreleased 2>/dev/null)"

fail=0
expect() {
  if ! grep -qxF -- "$1" <<<"$notes"; then
    echo "missing line: $1" >&2
    fail=1
  fi
}
expect "- cli: Add the export command"
expect "- Keep CRLF line endings on append"
expect "- Explain the index layout (see #3)"
expect "- mcp: Build the macOS arm64 MCP binary reliably, reading the API key from the environment"
if grep -q "speed up the build" <<<"$notes"; then
  echo "a ci: commit reached the notes" >&2
  fail=1
fi

if [ "$fail" -ne 0 ]; then
  printf -- '--- rendered notes ---\n%s\n' "$notes" >&2
  exit 1
fi
echo "Release notes render as expected."
