#!/usr/bin/env bash
#
# scripts/lib/conformance-common.sh: sourced, never executed. Shared
# helpers of scripts/conformance.sh.
#
# Callers must already have `set -euo pipefail` and must source this file
# with `source`, not run it.

# The error envelope is one JSON object on stderr, which may sit among
# unrelated lines (a JVM writing JAVA_TOOL_OPTIONS, a wrapper's banner). Take
# the last line that parses, and replace every occurrence of the scratch
# scope with a placeholder so the golden does not pin a mktemp path.
#
# A literal substring replacement: an error envelope can name a file below the
# scope root (e.g. a resolved --annotations path). jq's `/` and `join` replace
# every occurrence without treating mktemp's `.` in `entries-conformance.XXXXXX`
# as a regex metacharacter, as `gsub` would.
error_envelope() {
  local stderr_file="$1" scope="$2" line out=""
  while IFS= read -r line; do
    if printf '%s' "$line" | jq -e . >/dev/null 2>&1; then
      out="$line"
    fi
  done < "$stderr_file"
  [[ -n "$out" ]] || { echo "no JSON error envelope on stderr" >&2; return 1; }
  printf '%s' "$out" | jq -S --arg scope "$scope" '
    walk(if type == "string" then ($scope as $s | . / $s | join("<scope>")) else . end)'
}

# Case names under a conformance root, in the fixed order the replay
# uses: every immediate subdirectory,
# sorted. Prints one name per line.
conformance_case_names() {
  local conformance_dir="$1"
  find "$conformance_dir" -mindepth 1 -maxdepth 1 -type d | sort | while IFS= read -r d; do
    basename "$d"
  done
}

# Copies one case's corpus out of this repository, excluding its own case.json
# and expected/ golden directory. The replay needs the corpus outside any git
# work tree: the event-log scan asks git first, so a corpus inside a work tree
# would be enumerated relative to the repo root and would not reproduce the golden.
copy_corpus_out() {
  local case_dir="$1" work_dir="$2"
  (cd "$case_dir" && tar -cf - --exclude=expected --exclude=case.json .) | (cd "$work_dir" && tar -xf -)
}

# A content hash of one case's corpus, over the same files copy_corpus_out
# copies. Hashed from the case directory itself, so a side effect a run leaves
# in its scratch copy cannot change it.
#
# Filenames are read NUL-delimited and hashed per array element, so a name with
# a space or a quote is not re-split into several arguments.
corpus_sha() {
  local case_dir="$1" f
  local -a names=() sorted=()
  while IFS= read -r -d '' f; do
    names+=("$f")
  done < <(cd "$case_dir" && find . -type f ! -name case.json ! -path '*/expected/*' -print0)
  if [[ ${#names[@]} -gt 0 ]]; then
    while IFS= read -r f; do
      sorted+=("$f")
    done < <(printf '%s\n' "${names[@]}" | sort)
  fi
  local name
  if [[ ${#sorted[@]} -gt 0 ]]; then
    for name in "${sorted[@]}"; do
      (cd "$case_dir" && sha256sum -- "$name")
    done | sha256sum | cut -d' ' -f1
  else
    sha256sum < /dev/null | cut -d' ' -f1
  fi
}
