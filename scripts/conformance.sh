#!/usr/bin/env bash
#
# scripts/conformance.sh [case...]
#
# Replay this repository's conformance corpus (conformance/) through the built
# CLI and strict-diff each result against the recorded golden under
# <case>/expected/. Needs java and jq; needs no network. One or more case names
# restrict the run to those cases; with none, every case under conformance/ runs.
#
#   Prints one line per case:  case=<n> MATCH=<n> UNEXPECTED=<n> exit=<rc>
#
# The corpus keeps retired and malformed row shapes that a real log sheds as it
# matures, so a grammar change that breaks one of them is caught here.

set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CONFORMANCE="$HERE/conformance"
# shellcheck source=lib/conformance-common.sh
source "$HERE/scripts/lib/conformance-common.sh"

# --- The engine under test.
#
# MDALOG_ENGINE_BIN, when set, is run as-is: that is how the native image and an
# installed release binary are put through the same corpus as the jar.
build_engine() {
  if [[ -n "${MDALOG_ENGINE_BIN:-}" ]]; then
    ENGINE=("${MDALOG_ENGINE_BIN}")
    return
  fi
  command -v java >/dev/null || { echo "java not on PATH (and MDALOG_ENGINE_BIN unset)" >&2; exit 3; }
  MVN="${MVN:-mvn}"
  # -pl mdalog-cli -am: this job only needs the CLI jar; a reactor-wide build
  # would also build mdalog-mcp (Spring Boot + Spring AI).
  # clean first: shading a jar that already contains its dependencies re-shades them.
  (cd "$HERE" && "$MVN" -q -B -ntp -DskipTests -pl mdalog-cli -am clean package)
  JAR="$HERE/mdalog-cli/target/mdalog.jar"
  [[ -f "$JAR" ]] || { echo "jar not built: $JAR" >&2; exit 3; }
  case "$JAR" in
    *[[:space:]\*\?\[]*) echo "jar path must not contain whitespace or glob characters: $JAR" >&2; exit 2 ;;
  esac
  ENGINE=(java -jar "$JAR")
}

# Compares the .entries of a golden and an actual envelope, and prints one JSON
# report:
#
#   match       ids on both sides with identical content. Counted over the
#               golden's ids, so it can never exceed either side or go negative.
#   diverging   one entry per id whose content differs or which one side lacks.
#   duplicates  ids that occur more than once, per side. A keyed comparison
#               silently keeps the last of them, so they are reported on their own.
#   order       the first index where the id sequences part, or null. Entry
#               emission order is part of the output; a keyed comparison alone
#               cannot see it.
compare_entries() {
  jq -n --slurpfile a "$1" --slurpfile b "$2" '
    ($a[0].entries // []) as $ab | ($b[0].entries // []) as $bb
    | ($ab | map(.id)) as $ai | ($bb | map(.id)) as $bi
    | ($ab | map({key: .id, value: .}) | from_entries) as $am
    | ($bb | map({key: .id, value: .}) | from_entries) as $bm
    | def dups: group_by(.) | map(select(length > 1) | .[0]);
    {
      match: [$ai | unique | .[] | select($bm[.] != null and $am[.] == $bm[.])] | length,
      diverging: [($ai + $bi) | unique | .[] | select($am[.] != $bm[.])
                  | {id: ., expected: ($am[.] // "ABSENT"), actual: ($bm[.] // "ABSENT")}],
      duplicates: {expected: ($ai | dups), actual: ($bi | dups)},
      order: (if $ai == $bi then null else
                first(range(0; [($ai | length), ($bi | length)] | max)
                      | select($ai[.] != $bi[.])
                      | {index: ., expected: ($ai[.] // "END"), actual: ($bi[.] // "END")})
              end)
    }'
}

# --- LOCAL mode ------------------------------------------------------------
run_local() {
  command -v jq >/dev/null || { echo "jq not on PATH" >&2; exit 3; }
  [[ -d "$CONFORMANCE" ]] || { echo "no conformance corpus at $CONFORMANCE" >&2; exit 3; }
  build_engine

  local cases=("$@")
  if [[ ${#cases[@]} -eq 0 ]]; then
    cases=()
    while IFS= read -r name; do
      cases+=("$name")
    done < <(conformance_case_names "$CONFORMANCE")
  fi

  local overall=0
  local summary=()
  local name case_dir graph expect_exit golden rc match unexpected
  # work is not local: an EXIT trap set inside this function can fire after bash
  # has unwound the function's locals (e.g. a `set -e` death inside this loop),
  # leaving the trap nothing to clean up. A global variable survives that unwind.
  work=
  for name in "${cases[@]}"; do
    case_dir="$CONFORMANCE/$name"
    [[ -f "$case_dir/case.json" ]] || { echo "no case.json in $case_dir" >&2; exit 2; }
    graph="$(jq -r '.graph // empty' "$case_dir/case.json")"
    expect_exit="$(jq -r '.expect_exit' "$case_dir/case.json")"
    golden="$(jq -r '.golden' "$case_dir/case.json")"
    if [[ ! -f "$case_dir/$golden" ]]; then
      echo "case $name: golden missing: $case_dir/$golden" >&2
      echo "  the corpus is incomplete: every case needs its recorded golden" >&2
      exit 3
    fi

    # Outside any git work tree:
    # the event-log scan asks git first, and a corpus inside a repo would be
    # enumerated relative to the repo root rather than the scope.
    work="$(mktemp -d -t entries-conformance.XXXXXX)"
    trap 'rm -rf "$work"' EXIT
    copy_corpus_out "$case_dir" "$work"

    local -a args=(build --scope "$work" --out "$work/out.json")
    [[ -n "$graph" ]] && args=(build --graph "$graph" --scope "$work" --out "$work/out.json")

    set +e
    "${ENGINE[@]}" "${args[@]}" >"$work/stdout" 2>"$work/stderr"
    rc=$?
    set -e

    match=0
    unexpected=0
    if [[ "$rc" != "$expect_exit" ]]; then
      unexpected=1
      echo "--- case=$name: exit $rc, expected $expect_exit"
      sed -n '1,20p' "$work/stderr"
    elif [[ "$expect_exit" == "0" ]]; then
      jq 'del(.generated_at)' "$work/out.json" > "$work/actual.json"
      compare_entries "$case_dir/$golden" "$work/actual.json" > "$work/report.json"
      match="$(jq '.match' "$work/report.json")"
      if ! diff -q <(jq -S . "$case_dir/$golden") <(jq -S . "$work/actual.json") >/dev/null; then
        # Report per id: a count alone does not tell you what moved.
        unexpected="$(jq '(.diverging | length) + (.duplicates.expected | length) + (.duplicates.actual | length)' "$work/report.json")"
        if [[ "$unexpected" != "0" ]]; then
          echo "--- case=$name: $unexpected divergence(s) against $golden"
          jq '.diverging[]' "$work/report.json"
          jq -r '.duplicates | to_entries[] | select(.value | length > 0)
                 | "    duplicate id(s) in \(.key): \(.value | join(", "))"' "$work/report.json"
        elif [[ "$(jq '.order' "$work/report.json")" != "null" ]]; then
          # Every entry matches by id, so only the emission order moved.
          unexpected=1
          jq -r --arg name "$name" '.order
            | "--- case=\($name): entry order differs at index \(.index): expected \(.expected), actual \(.actual)"' \
            "$work/report.json"
        else
          # An envelope-level move (counts, source_files, forward_references,
          # near_miss_definitions) is a divergence even when every entry matches.
          unexpected=1
          echo "--- case=$name: envelope differs outside .entries:"
          diff <(jq -S 'del(.entries)' "$case_dir/$golden") <(jq -S 'del(.entries)' "$work/actual.json") || true
        fi
      fi
    else
      # A non-zero case is pinned on its error envelope, which is the whole
      # observable result.
      if ! error_envelope "$work/stderr" "$work" > "$work/actual-stderr.json"; then
        unexpected=1
        echo "--- case=$name: no JSON error envelope on stderr"
        sed -n '1,20p' "$work/stderr"
      elif ! diff -q <(jq -S . "$case_dir/$golden") "$work/actual-stderr.json" >/dev/null; then
        unexpected=1
        echo "--- case=$name: error envelope differs"
        diff <(jq -S . "$case_dir/$golden") "$work/actual-stderr.json" || true
      fi
    fi

    summary+=("case=$name MATCH=$match UNEXPECTED=$unexpected exit=$rc")
    (( unexpected != 0 )) && overall=1
    rm -rf "$work"
    trap - EXIT
  done

  printf '%s\n' "${summary[@]}"
  exit "$overall"
}

usage() {
  cat <<'USAGE' >&2
usage: scripts/conformance.sh [case...]

Replay the conformance corpus against its recorded goldens. Pass one or more
case names to replay only those.
USAGE
}

case "${1:-}" in
  -h|--help) usage; exit 0 ;;
  --local) shift ;;
esac

run_local "$@"
