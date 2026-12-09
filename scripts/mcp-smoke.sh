#!/usr/bin/env bash
#
# scripts/mcp-smoke.sh <mdalog-mcp-binary> <root> [port=37370] [timeout_s=30]
#
# Release check for the native MCP server: starts the binary with cwd = <root>
# on a loopback port, sends one MCP `initialize` over Streamable HTTP and passes
# when the answer names the server. A binary built without its Spring AOT
# metadata dies before it listens, which this catches and `--help` would not.
# Exit 2 is a usage error, 1 a server that did not answer in time.

set -euo pipefail

if [[ $# -lt 2 ]]; then
  echo "usage: $0 <mdalog-mcp-binary> <root> [port=37370] [timeout_s=30]" >&2
  exit 2
fi
BIN="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
ROOT="$2"
PORT="${3:-37370}"
TIMEOUT_S="${4:-30}"

[[ -x "$BIN" ]] || { echo "not executable: $BIN" >&2; exit 2; }
[[ -d "$ROOT" ]] || { echo "not a directory: $ROOT" >&2; exit 2; }

LOG="$(mktemp)"
(cd "$ROOT" && exec "$BIN" --server.port="$PORT") >"$LOG" 2>&1 &
PID=$!
trap 'kill "$PID" 2>/dev/null || true; rm -f "$LOG"' EXIT

INIT='{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"mcp-smoke","version":"0"}}}'

for _ in $(seq 1 "$TIMEOUT_S"); do
  if ! kill -0 "$PID" 2>/dev/null; then
    echo "mdalog-mcp exited before answering:" >&2
    cat "$LOG" >&2
    exit 1
  fi
  if BODY="$(curl -fsS -m 5 -X POST "http://127.0.0.1:$PORT/mcp" \
        -H 'Content-Type: application/json' \
        -H 'Accept: application/json, text/event-stream' \
        -d "$INIT" 2>/dev/null)" && grep -q '"mdalog-mcp"' <<<"$BODY"; then
    echo "mdalog-mcp answered initialize on port $PORT"
    exit 0
  fi
  sleep 1
done

echo "mdalog-mcp did not answer initialize within ${TIMEOUT_S}s:" >&2
cat "$LOG" >&2
exit 1
