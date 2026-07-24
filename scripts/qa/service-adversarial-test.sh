#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
TEMP_DIR="$(mktemp -d /tmp/opencode/task3-adversarial-XXXXXX)"
readonly TEMP_DIR
readonly DIRTY_SENTINEL="$ROOT_DIR/task3-dirty-sentinel-$$.tmp"
readonly OUTPUT_FILE="${DESKPARA_ADVERSARIAL_OUTPUT_FILE:-$ROOT_DIR/.omo/evidence/task-3-ai-water-bar-android/adversarial.json}"

cleanup() {
    rm -f "$DIRTY_SENTINEL"
    rm -rf "$TEMP_DIR"
}
trap cleanup EXIT

set +e
"$ROOT_DIR/scripts/qa/live-service-smoke.py" --unknown >"$TEMP_DIR/malformed.log" 2>&1
malformed_exit=$?
set -e
[[ "$malformed_exit" == 2 ]]

bash "$ROOT_DIR/scripts/qa/generate-service-vectors.sh" "$TEMP_DIR/stale" >/dev/null
printf 'stale' >>"$TEMP_DIR/stale/fixtures/requests/main-request.json"
if cmp -s "$ROOT_DIR/docs/protocols/service-v1/fixtures/requests/main-request.json" \
    "$TEMP_DIR/stale/fixtures/requests/main-request.json"; then
    exit 1
fi

printf 'synthetic dirty-state sentinel\n' >"$DIRTY_SENTINEL"
set +e
DESKPARA_TEST_API_KEY=task3-local-only \
DESKPARA_SERVICE_STATUS_FILE="$TEMP_DIR/dirty.json" \
    "$ROOT_DIR/scripts/qa/live-service-smoke.py" >"$TEMP_DIR/dirty.log" 2>&1
dirty_exit=$?
set -e
[[ "$dirty_exit" == 1 ]]
rg -Fx 'LIVE_SERVICE_STATUS=FAIL classification=dirty_worktree' "$TEMP_DIR/dirty.log" >/dev/null
jq -e '.reasonCode == "dirty_worktree" and .networkRequests == 0 and .liveQualified == false' \
    "$TEMP_DIR/dirty.json" >/dev/null
rm -f "$DIRTY_SENTINEL"

if command -v strace >/dev/null 2>&1; then
    printf 'synthetic dirty-state sentinel\n' >"$DIRTY_SENTINEL"
    set +e
    DESKPARA_TEST_API_KEY=task3-local-only \
    DESKPARA_SERVICE_STATUS_FILE="$TEMP_DIR/dirty-strace.json" \
        strace -f -e trace=network -o "$TEMP_DIR/dirty-network.trace" \
        "$ROOT_DIR/scripts/qa/live-service-smoke.py" >/dev/null 2>&1
    dirty_trace_exit=$?
    set -e
    [[ "$dirty_trace_exit" == 1 ]]
    if rg -n 'socket\(|connect\(|sendto\(|sendmsg\(|recvfrom\(|recvmsg\(' "$TEMP_DIR/dirty-network.trace"; then
        exit 1
    fi
    rm -f "$DIRTY_SENTINEL"
fi

timeout 60 bash "$ROOT_DIR/scripts/qa/live-service-failure-test.sh" >"$TEMP_DIR/failure.log"
rg -Fx 'LIVE_SERVICE_FAILURE_TEST=PASS classifications=17 retry=idempotent cancellation=4 harness=synthetic' \
    "$TEMP_DIR/failure.log" >/dev/null

mkdir -p "$(dirname "$OUTPUT_FILE")"
jq -n '{
  malformedInput:{status:"pass",details:"unknown mode and malformed structured JSON are rejected with nonzero classified outcomes"},
  promptInjection:{status:"pass",details:"tested ignore, disregard, and do-not-obey rule-override prompt forms in structured 2xx results are schema_invalid"},
  staleVectorCache:{status:"pass",details:"fresh regeneration and byte comparison detect a mutated request vector"},
  dirtyWorktree:{status:"pass",details:"live mode rejects an injected untracked file before any network request"},
  hungLongProbe:{status:"pass",details:"a delayed local response is bounded by the absolute test deadline and classified timeout"},
  flakyTiming:{status:"pass",details:"deadline classification is monotonic and the bounded failure matrix completes under timeout"},
  misleading2xx:{status:"pass",details:"malformed JSON, wrong MIME, empty WAV, and injected prompt 2xx responses cannot pass"},
  cancelResume:{status:"pass",details:"cancel exits 143, terminates the owned process group, records no resumable state, and removes temporary bodies"},
  repeatedInterruptions:{status:"pass",details:"three active requests and one retry backoff were interrupted within the bounded cancellation latency"}
}' >"$OUTPUT_FILE"

printf 'SERVICE_ADVERSARIAL_TEST=PASS classes=9\n'
