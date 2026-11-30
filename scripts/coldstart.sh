#!/usr/bin/env bash
#
# scripts/coldstart.sh <mdalog-binary> <root> [runs=20] [budget_ms=50] [id=D-164]
#
# The cold-start budget as a release check. Runs `mdalog by-id <id>` <runs> times
# with cwd = <root> (the default index is index/entries.json relative to cwd, so
# the root must carry mdalog.config.json and a built index), prints every sample
# plus p50 / p95 (nearest-rank), and exits 1 when p50 is over the budget. Exit 2
# is a usage error, 3 a run that did not exit 0.
#
# One untimed warm-up run precedes the samples: the check is per-process start,
# not page-cache state, and the release runner has never seen the binary.
#
# Clock: GNU `date +%s%N` when the platform has it, else Time::HiRes through perl
# (BSD date has no %N). Both timestamps are taken outside the child, so each
# sample includes the clock call (~1 ms) and errs on the side of the budget.

set -euo pipefail

if [[ $# -lt 2 ]]; then
  echo "usage: $0 <mdalog-binary> <root> [runs=20] [budget_ms=50] [id=D-164]" >&2
  exit 2
fi
BIN="$1"
ROOT="$2"
RUNS="${3:-20}"
BUDGET_MS="${4:-50}"
ID="${5:-D-164}"

[[ -x "$BIN" ]] || { echo "not executable: $BIN" >&2; exit 2; }
BIN="$(cd "$(dirname "$BIN")" && pwd)/$(basename "$BIN")"
[[ -d "$ROOT" ]] || { echo "not a directory: $ROOT" >&2; exit 2; }
ROOT="$(cd "$ROOT" && pwd)"
[[ -f "$ROOT/index/entries.json" ]] || { echo "no index/entries.json under $ROOT" >&2; exit 2; }
[[ "$RUNS" =~ ^[1-9][0-9]*$ ]] || { echo "runs must be a positive integer: $RUNS" >&2; exit 2; }
[[ "$BUDGET_MS" =~ ^[0-9]+$ ]] || { echo "budget_ms must be an integer: $BUDGET_MS" >&2; exit 2; }

if [[ "$(date +%s%N 2>/dev/null)" =~ ^[0-9]{16,}$ ]]; then
  now_ns() { date +%s%N; }
elif command -v perl >/dev/null && perl -MTime::HiRes -e 1 2>/dev/null; then
  now_ns() { perl -MTime::HiRes=time -e 'printf "%.0f\n", time * 1e9'; }
else
  echo "no nanosecond clock: need GNU date or perl Time::HiRes" >&2
  exit 2
fi

cd "$ROOT"
export MDALOG_REPO_ROOT="$ROOT"
# The JVM's stderr banner for JAVA_TOOL_OPTIONS is not the CLI's output; a native
# binary ignores these anyway, but the script also serves `java -jar` comparisons.
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS JDK_JAVA_OPTIONS || true

# Warm-up (untimed): the run must succeed at all before its timing means anything.
if ! "$BIN" by-id "$ID" >/dev/null 2>&1; then
  echo "warm-up failed: $BIN by-id $ID (cwd $ROOT) exited non-zero:" >&2
  "$BIN" by-id "$ID" >/dev/null || true
  exit 3
fi

samples=()
for ((i = 1; i <= RUNS; i++)); do
  t0=$(now_ns)
  set +e
  "$BIN" by-id "$ID" >/dev/null 2>&1
  rc=$?
  set -e
  t1=$(now_ns)
  if (( rc != 0 )); then
    echo "run $i exited $rc" >&2
    exit 3
  fi
  ms=$(( (t1 - t0) / 1000000 ))
  us=$(( ((t1 - t0) / 1000) % 1000 ))
  samples+=("$(( t1 - t0 ))")
  printf 'run %2d: %d.%03d ms\n' "$i" "$ms" "$us"
done

# Nearest-rank percentiles over the sorted samples (ns).
#
# A `while read` loop rather than `mapfile`/`readarray`: those are bash 4+
# builtins, and macOS (GitHub's macos-latest runners included) ships bash 3.2.
sorted=()
while IFS= read -r line; do
  sorted+=("$line")
done < <(printf '%s\n' "${samples[@]}" | sort -n)
rank() { local p=$1 n=${#sorted[@]}; local r=$(( (p * n + 99) / 100 )); (( r < 1 )) && r=1; echo "${sorted[$((r - 1))]}"; }
p50_ns=$(rank 50)
p95_ns=$(rank 95)
min_ns=${sorted[0]}
max_ns=${sorted[$((${#sorted[@]} - 1))]}
fmt() { printf '%d.%03d' "$(( $1 / 1000000 ))" "$(( ($1 / 1000) % 1000 ))"; }

echo "mdalog by-id $ID in $ROOT: runs=$RUNS min=$(fmt "$min_ns")ms p50=$(fmt "$p50_ns")ms p95=$(fmt "$p95_ns")ms max=$(fmt "$max_ns")ms budget(p50)=${BUDGET_MS}ms"
if (( p50_ns > BUDGET_MS * 1000000 )); then
  echo "FAIL: p50 $(fmt "$p50_ns") ms is over the ${BUDGET_MS} ms cold-start budget" >&2
  exit 1
fi
echo "OK: p50 within the ${BUDGET_MS} ms cold-start budget"
