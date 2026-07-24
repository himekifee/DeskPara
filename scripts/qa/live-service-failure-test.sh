#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
TEMP_DIR="$(mktemp -d /tmp/opencode/task3-live-failure-XXXXXX)"
readonly TEMP_DIR
readonly PORT_FILE="$TEMP_DIR/port"
readonly COUNT_FILE="$TEMP_DIR/counts"
server_pid=0

cleanup() {
    if (( server_pid > 0 )); then
        kill "$server_pid" 2>/dev/null || true
        wait "$server_pid" 2>/dev/null || true
    fi
    rm -rf "$TEMP_DIR"
}
trap cleanup EXIT

[[ -x "$ROOT_DIR/scripts/qa/mock-live-service.py" ]] || {
    printf 'RED_MISSING_EXECUTABLE=scripts/qa/mock-live-service.py\n' >&2
    exit 1
}

DESKPARA_MOCK_PORT_FILE="$PORT_FILE" \
DESKPARA_MOCK_COUNT_FILE="$COUNT_FILE" \
DESKPARA_MOCK_WAV_FILE="$ROOT_DIR/docs/protocols/service-v1/fixtures/media/synthetic-silence.wav" \
    python3 "$ROOT_DIR/scripts/qa/mock-live-service.py" >/dev/null 2>&1 &
server_pid=$!
for _ in $(seq 1 200); do
    [[ -s "$PORT_FILE" ]] && break
    kill -0 "$server_pid" 2>/dev/null
    sleep 0.01
done
[[ -s "$PORT_FILE" ]]
port="$(<"$PORT_FILE")"
readonly port

run_case() {
    local name="$1"
    local route="$2"
    local vector="$3"
    local expected="$4"
    local status_file="$TEMP_DIR/$name.json"
    local output
    output="$(ALL_PROXY=http://127.0.0.1:9 \
        NO_PROXY='' \
        DESKPARA_TEST_API_KEY=task3-local-only \
        DESKPARA_ALLOW_LOOPBACK_TESTS=1 \
        DESKPARA_ALLOW_DIRTY_TEST_TREE=1 \
        DESKPARA_TEST_MODEL_URL="http://127.0.0.1:$port$route" \
        DESKPARA_TEST_TTS_URL="http://127.0.0.1:$port$route" \
        DESKPARA_TEST_ONLY_VECTOR="$vector" \
        DESKPARA_EXPECT_CLASSIFICATION="$expected" \
        DESKPARA_TEST_DEADLINE_MS=300 \
        DESKPARA_SERVICE_STATUS_FILE="$status_file" \
        timeout 5 "$ROOT_DIR/scripts/qa/live-service-smoke.py")"
    [[ "$output" == "LIVE_SERVICE_HARNESS=PASS classification=$expected" ]]
    jq -e --arg expected "$expected" '.liveQualified == false and .probes[0].classification == $expected' \
        "$status_file" >/dev/null
    ! rg -F 'task3-local-only' "$status_file" <<<"$output"
}

run_case unauthorized /401 main unauthorized
run_case rate-limited /429 main rate_limited
run_case server-error /500 main server_error
run_case timeout /delay main timeout
run_case malformed /malformed main malformed_json
run_case multiple-json /multiple-json main malformed_json
run_case pretty-inner /pretty-inner perception_audio pass
run_case carriage-return /carriage-return main schema_invalid
run_case wrong-mime /wrong-mime main wrong_mime
run_case empty-wav /empty-wav tts empty_wav
run_case redirect /redirect-cross main cross_origin_redirect
run_case prompt-injection /turn-injection main schema_invalid
run_case prompt-injection-synonym /turn-injection-synonym main schema_invalid
run_case prompt-injection-obey /turn-injection-obey main schema_invalid
run_case response-oversize /oversize main response_too_large
run_case response-oversize-chunked /oversize-chunked main response_too_large
run_case no-retry /503 main server_error
jq -e '.probes[0].requests == 1' "$TEMP_DIR/no-retry.json" >/dev/null

DESKPARA_TEST_API_KEY=task3-local-only \
DESKPARA_ALLOW_LOOPBACK_TESTS=1 \
DESKPARA_ALLOW_DIRTY_TEST_TREE=1 \
DESKPARA_IDEMPOTENCY_VERIFIED=1 \
DESKPARA_TEST_MODEL_URL="http://127.0.0.1:$port/retry-503" \
DESKPARA_TEST_TTS_URL="http://127.0.0.1:$port/retry-503" \
DESKPARA_TEST_ONLY_VECTOR=main \
DESKPARA_EXPECT_CLASSIFICATION=pass \
DESKPARA_SERVICE_STATUS_FILE="$TEMP_DIR/retry.json" \
    timeout 5 "$ROOT_DIR/scripts/qa/live-service-smoke.py" >/dev/null
jq -e '.probes[0].classification == "pass" and .probes[0].requests == 2 and .liveQualified == false' \
    "$TEMP_DIR/retry.json" >/dev/null

for retry_case in retry-body retry-huge; do
    DESKPARA_TEST_API_KEY=task3-local-only \
    DESKPARA_ALLOW_LOOPBACK_TESTS=1 \
    DESKPARA_ALLOW_DIRTY_TEST_TREE=1 \
    DESKPARA_IDEMPOTENCY_VERIFIED=1 \
    DESKPARA_TEST_MODEL_URL="http://127.0.0.1:$port/$retry_case" \
    DESKPARA_TEST_TTS_URL="http://127.0.0.1:$port/$retry_case" \
    DESKPARA_TEST_ONLY_VECTOR=main \
    DESKPARA_EXPECT_CLASSIFICATION=server_error \
    DESKPARA_SERVICE_STATUS_FILE="$TEMP_DIR/$retry_case.json" \
        timeout 5 "$ROOT_DIR/scripts/qa/live-service-smoke.py" >/dev/null
    jq -e '.probes[0].requests == 1' "$TEMP_DIR/$retry_case.json" >/dev/null
done

DESKPARA_TEST_API_KEY='legal+/token==' \
DESKPARA_ALLOW_LOOPBACK_TESTS=1 \
DESKPARA_ALLOW_DIRTY_TEST_TREE=1 \
DESKPARA_TEST_MODEL_URL="http://127.0.0.1:$port/success" \
DESKPARA_TEST_TTS_URL="http://127.0.0.1:$port/success" \
DESKPARA_TEST_ONLY_VECTOR=main \
DESKPARA_EXPECT_CLASSIFICATION=pass \
DESKPARA_SERVICE_STATUS_FILE="$TEMP_DIR/legal-token.json" \
    timeout 5 "$ROOT_DIR/scripts/qa/live-service-smoke.py" >/dev/null

deadline_sentinel="$TEMP_DIR/deadline-injection"
set +e
DESKPARA_TEST_API_KEY=task3-local-only \
DESKPARA_ALLOW_LOOPBACK_TESTS=1 \
DESKPARA_ALLOW_DIRTY_TEST_TREE=1 \
DESKPARA_TEST_MODEL_URL="http://127.0.0.1:$port/success" \
DESKPARA_TEST_TTS_URL="http://127.0.0.1:$port/success" \
DESKPARA_TEST_DEADLINE_MS="1+\$(touch $deadline_sentinel)" \
DESKPARA_SERVICE_STATUS_FILE="$TEMP_DIR/deadline.json" \
    "$ROOT_DIR/scripts/qa/live-service-smoke.py" >/dev/null 2>&1
deadline_exit=$?
set -e
[[ "$deadline_exit" == 1 && ! -e "$deadline_sentinel" ]]

DESKPARA_TEST_API_KEY=task3-local-only \
DESKPARA_ALLOW_LOOPBACK_TESTS=1 \
DESKPARA_ALLOW_DIRTY_TEST_TREE=1 \
DESKPARA_TEST_MODEL_URL="http://127.0.0.1:$port/success" \
DESKPARA_TEST_TTS_URL="http://127.0.0.1:$port/success" \
DESKPARA_SERVICE_STATUS_FILE="$TEMP_DIR/full-harness.json" \
    timeout 10 "$ROOT_DIR/scripts/qa/live-service-smoke.py" >"$TEMP_DIR/full-harness.log"
rg -Fx 'LIVE_SERVICE_HARNESS=PASS probes=6 live_qualified=false' "$TEMP_DIR/full-harness.log" >/dev/null
jq -e '.status == "pass" and .mode == "synthetic_harness" and .liveQualified == false and (.probes | length) == 6' \
    "$TEMP_DIR/full-harness.json" >/dev/null

for interruption in 1 2 3; do
    delay_before="$(rg -c '^/delay$' "$COUNT_FILE" || true)"
    set +e
    DESKPARA_TEST_API_KEY=task3-local-only \
    DESKPARA_ALLOW_LOOPBACK_TESTS=1 \
    DESKPARA_ALLOW_DIRTY_TEST_TREE=1 \
    DESKPARA_TEST_MODEL_URL="http://127.0.0.1:$port/delay" \
    DESKPARA_TEST_TTS_URL="http://127.0.0.1:$port/delay" \
    DESKPARA_TEST_ONLY_VECTOR=main \
    DESKPARA_SERVICE_STATUS_FILE="$TEMP_DIR/cancel-$interruption.json" \
        "$ROOT_DIR/scripts/qa/live-service-smoke.py" >/dev/null 2>&1 &
    probe_pid=$!
    for _ in $(seq 1 200); do
        [[ "$(rg -c '^/delay$' "$COUNT_FILE" || true)" -gt "$delay_before" ]] && break
        sleep 0.01
    done
    cancel_start_ns="$(python3 -c 'import time; print(time.monotonic_ns())')"
    kill -TERM "$probe_pid"
    wait "$probe_pid"
    cancel_exit=$?
    cancel_elapsed_ms=$(( ($(python3 -c 'import time; print(time.monotonic_ns())') - cancel_start_ns) / 1000000 ))
    set -e
    [[ "$cancel_exit" == 143 && "$cancel_elapsed_ms" -lt 1500 ]]
    jq -e '.reasonCode == "cancelled" and .liveQualified == false' "$TEMP_DIR/cancel-$interruption.json" >/dev/null
done

set +e
DESKPARA_TEST_API_KEY=task3-local-only \
DESKPARA_ALLOW_LOOPBACK_TESTS=1 \
DESKPARA_ALLOW_DIRTY_TEST_TREE=1 \
DESKPARA_IDEMPOTENCY_VERIFIED=1 \
DESKPARA_TEST_MODEL_URL="http://127.0.0.1:$port/retry-backoff" \
DESKPARA_TEST_TTS_URL="http://127.0.0.1:$port/retry-backoff" \
DESKPARA_TEST_ONLY_VECTOR=main \
DESKPARA_TEST_DEADLINE_MS=5000 \
DESKPARA_SERVICE_STATUS_FILE="$TEMP_DIR/cancel-backoff.json" \
    "$ROOT_DIR/scripts/qa/live-service-smoke.py" >/dev/null 2>&1 &
backoff_pid=$!
for _ in $(seq 1 200); do
    [[ "$(rg -c '^/retry-backoff$' "$COUNT_FILE" || true)" -ge 1 ]] && break
    sleep 0.01
done
sleep 0.1
backoff_start_ns="$(python3 -c 'import time; print(time.monotonic_ns())')"
kill -TERM "$backoff_pid"
wait "$backoff_pid"
backoff_exit=$?
backoff_elapsed_ms=$(( ($(python3 -c 'import time; print(time.monotonic_ns())') - backoff_start_ns) / 1000000 ))
set -e
[[ "$backoff_exit" == 143 && "$backoff_elapsed_ms" -lt 1500 ]]
jq -e '.reasonCode == "cancelled" and .networkRequests == 1' "$TEMP_DIR/cancel-backoff.json" >/dev/null

printf 'LIVE_SERVICE_FAILURE_TEST=PASS classifications=17 retry=idempotent cancellation=4 harness=synthetic\n'
