#!/usr/bin/env bash
#
# scripts/check-commit-subject.sh <subject>
# scripts/check-commit-subject.sh --range <from>..<to> [--warn]
#
# The one definition of a valid commit subject for mdalog. Pull requests are
# squash merged with their title as the subject, and the release notes are
# generated from the subjects on main (cliff.toml), so the title of every pull
# request has to pass this check. CI runs it on every pull request title
# (.github/workflows/pr-title.yml) and on every commit that reaches main
# (.github/workflows/ci.yml); contributors and coding agents run it before
# opening a pull request (AGENTS.md).
#
# A valid subject is a Conventional Commit:
#
#   <type>[(<scope>)][!]: <description>
#
#   type         feat fix perf docs deps build ci test refactor chore revert style
#   scope        optional, lower case: a-z 0-9 . _ / -
#   !            marks a breaking change
#   description  starts with a non-space, does not end with a full stop
#
# and is at most 100 characters long, including a squash suffix like " (#12)".
#
# With a subject: exit 0 if it is valid, 1 with the reasons if not.
# With --range: checks the subject of every non-merge commit in the range and
# exits 1 if any is invalid, or always 0 with --warn (the reasons are printed
# either way; under GitHub Actions as annotations). Exit 2 is a usage error.

set -euo pipefail

TYPES='feat|fix|perf|docs|deps|build|ci|test|refactor|chore|revert|style'
PATTERN="^(${TYPES})(\([a-z0-9][a-z0-9._/-]*\))?!?: [^[:space:]].*$"
MAX_LENGTH=100

usage() {
  echo "usage: $0 <subject> | $0 --range <from>..<to> [--warn]" >&2
  exit 2
}

# Prints the reasons a subject is invalid, one per line; prints nothing if valid.
problems() {
  local subject="$1"
  if ! printf '%s\n' "$subject" | grep -Eq "$PATTERN"; then
    echo "it is not '<type>[(<scope>)][!]: <description>' with type one of: ${TYPES//|/, }"
  fi
  if [ "${#subject}" -gt "$MAX_LENGTH" ]; then
    echo "it is ${#subject} characters long; the limit is $MAX_LENGTH"
  fi
  # A full stop before an optional squash suffix " (#12)".
  if printf '%s\n' "$subject" | grep -Eq '\.( \(#[0-9]+\))?$'; then
    echo "it ends with a full stop"
  fi
}

annotate() {
  local level="$1" message="$2"
  if [ -n "${GITHUB_ACTIONS:-}" ]; then
    echo "::${level}::${message}"
  else
    echo "${level}: ${message}" >&2
  fi
}

[ $# -ge 1 ] || usage

if [ "$1" != "--range" ]; then
  [ $# -eq 1 ] || usage
  reasons="$(problems "$1")"
  if [ -z "$reasons" ]; then
    exit 0
  fi
  echo "Invalid commit subject: $1" >&2
  printf '%s\n' "$reasons" | sed 's/^/  - /' >&2
  echo "Example: fix: keep CRLF line endings on append" >&2
  exit 1
fi

[ $# -ge 2 ] || usage
range="$2"
level=error
if [ "${3:-}" = "--warn" ]; then
  level=warning
elif [ $# -gt 2 ]; then
  usage
fi

invalid=0
while IFS= read -r line; do
  [ -n "$line" ] || continue
  sha="${line%% *}"
  subject="${line#* }"
  reasons="$(problems "$subject")"
  if [ -n "$reasons" ]; then
    invalid=$((invalid + 1))
    annotate "$level" "${sha:0:7} '${subject}': $(printf '%s' "$reasons" | paste -sd ';' - | sed 's/;/; /g')"
  fi
done < <(git log --no-merges --format='%H %s' "$range")

if [ "$invalid" -gt 0 ]; then
  echo "$invalid commit subject(s) in $range are not valid Conventional Commits; they are left out of the release notes." >&2
  [ "$level" = warning ] && exit 0
  exit 1
fi
echo "Every commit subject in $range is a valid Conventional Commit."
