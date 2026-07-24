#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
TEMP_DIR="$(mktemp -d /tmp/opencode/task3-blocked-test-XXXXXX)"
readonly TEMP_DIR
readonly STATUS_FILE="$TEMP_DIR/live-status.json"
readonly TRACE_FILE="$TEMP_DIR/network.trace"

cleanup() {
    rm -rf "$TEMP_DIR"
}
trap cleanup EXIT

if [[ ! -x "$ROOT_DIR/scripts/qa/live-service-smoke.py" ]]; then
    printf 'RED_MISSING_EXECUTABLE=scripts/qa/live-service-smoke.py\n' >&2
    exit 1
fi

set +e
blocked_output="$(env -u DESKPARA_TEST_API_KEY \
    DESKPARA_SERVICE_STATUS_FILE="$STATUS_FILE" \
    timeout 30 "$ROOT_DIR/scripts/qa/live-service-smoke.py" 2>&1)"
blocked_exit=$?
set -e

[[ "$blocked_exit" == "4" ]]
[[ "$blocked_output" == "LIVE_SERVICE_STATUS=blocked_external code=4" ]]
jq -e '
  keys == ["liveQualified","mode","networkRequests","reasonCode","schemaVersion","status"] and
  .schemaVersion == 1 and
  .status == "blocked_external" and
  .mode == "live" and
  .reasonCode == "missing_rotated_credential" and
  .networkRequests == 0 and
  .liveQualified == false
' "$STATUS_FILE" >/dev/null

if command -v strace >/dev/null 2>&1; then
    set +e
    env -u DESKPARA_TEST_API_KEY \
        DESKPARA_SERVICE_STATUS_FILE="$TEMP_DIR/strace-status.json" \
        strace -f -e trace=network -o "$TRACE_FILE" \
        timeout 30 "$ROOT_DIR/scripts/qa/live-service-smoke.py" >/dev/null 2>&1
    trace_exit=$?
    set -e
    [[ "$trace_exit" == "4" ]]
    if rg -n 'socket\(|connect\(|sendto\(|sendmsg\(|recvfrom\(|recvmsg\(' "$TRACE_FILE"; then
        exit 1
    fi
fi

printf 'LIVE_SERVICE_BLOCKED_TEST=PASS code=4 network_requests=0\n'
