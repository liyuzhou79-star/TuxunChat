#!/usr/bin/env bash
# Drives the transport prototype (§82.5): one relay process,
# then two measurement runs against it —
#   run A: a single share session at the 720p model rate
#   run B: four concurrent sessions through the same relay
# Prints the receiver stats for each run as JSON lines.
# Waits on explicit PIDs only: the relay serves forever and
# must never be part of a bare `wait`.
set -euo pipefail
cd "$(dirname "$0")"
PORT="${PORT:-17890}"
SECONDS="${SECONDS:-20}"
OUT="$(mktemp)"

python3 share_proto.py relay --port "$PORT" &
RELAY_PID=$!
trap 'kill $RELAY_PID 2>/dev/null || true; rm -f "$OUT"' EXIT
sleep 1

echo "== run A: 1 session =="
python3 share_proto.py receiver --port "$PORT" --room a \
    --seconds $((SECONDS + 5)) --out "$OUT" &
RECV_PID=$!
python3 share_proto.py sender --port "$PORT" --room a \
    --seconds "$SECONDS"
wait "$RECV_PID" || true

echo "== run B: 4 sessions, one relay =="
PIDS=()
for i in 1 2 3 4; do
    python3 share_proto.py receiver --port "$PORT" --room "b$i" \
        --seconds $((SECONDS + 5)) --out "$OUT" &
    PIDS+=($!)
done
for i in 1 2 3 4; do
    python3 share_proto.py sender --port "$PORT" --room "b$i" \
        --seconds "$SECONDS" &
    PIDS+=($!)
done
for pid in "${PIDS[@]}"; do
    wait "$pid" || true
done

echo "== receiver stats =="
cat "$OUT"
