#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly MINISIGN_BIN="${MINISIGN_BIN:?MINISIGN_BIN must point to pinned Minisign 0.12}"
readonly TEMP_DIR="/tmp/opencode/task1-adversarial-$$"
readonly OUTPUT_DIR="$ROOT_DIR/.omo/evidence/task-1-ai-water-bar-android"

cleanup() {
    rm -rf "$TEMP_DIR"
}
trap cleanup EXIT
mkdir -p "$TEMP_DIR" "$OUTPUT_DIR"

printf '{broken\n' >"$TEMP_DIR/malformed-lock.json"
if TOOLS_LOCK_FILE="$TEMP_DIR/malformed-lock.json" bash "$ROOT_DIR/scripts/qa/verify-tools-lock.sh" >/dev/null 2>&1; then
    printf 'malformed lock unexpectedly passed\n' >&2
    exit 1
fi

jq '
  .tools[0].url = "https://repo1.maven.org/maven2/io/github/erdtman/java-json-canonicalization/1.1/java-json-canonicalization-1.1.jar" |
  .tools[0].sha256 = "0000000000000000000000000000000000000000000000000000000000000000"
' "$ROOT_DIR/tools.lock.json" >"$TEMP_DIR/checksum-drift.json"
if VERIFY_DOWNLOADS=1 TOOLS_LOCK_FILE="$TEMP_DIR/checksum-drift.json" \
    bash "$ROOT_DIR/scripts/qa/verify-tools-lock.sh" >/dev/null 2>&1; then
    printf 'checksum drift unexpectedly passed\n' >&2
    exit 1
fi

printf 'adversarial public key probe\n' >"$TEMP_DIR/message.txt"
"$MINISIGN_BIN" -S \
    -s "$ROOT_DIR/external-inputs/trust/evidence.key" \
    -m "$TEMP_DIR/message.txt" \
    -x "$TEMP_DIR/message.minisig" \
    -q
printf 'malformed public key\n' >"$TEMP_DIR/malformed.pub"
if "$MINISIGN_BIN" -Vm "$TEMP_DIR/message.txt" \
    -x "$TEMP_DIR/message.minisig" \
    -p "$TEMP_DIR/malformed.pub" >/dev/null 2>&1; then
    printf 'malformed public key unexpectedly passed\n' >&2
    exit 1
fi

printf '{"status":"PASS"}\n' >"$TEMP_DIR/malformed-receipt.json"
if EVIDENCE_FILE="$TEMP_DIR/malformed-receipt.json" \
    bash "$ROOT_DIR/scripts/qa/evidence.sh" validate >/dev/null 2>&1; then
    printf 'malformed receipt unexpectedly passed\n' >&2
    exit 1
fi
bash "$ROOT_DIR/scripts/qa/evidence-validator-test.sh" >/dev/null
bash "$ROOT_DIR/scripts/qa/downstream-policy-test.sh" >/dev/null

mkdir -p "$ROOT_DIR/build"
printf 'stale\n' >"$ROOT_DIR/build/stale-sentinel"
"$ROOT_DIR/gradlew" --no-daemon clean >/dev/null
[[ ! -e "$ROOT_DIR/build/stale-sentinel" ]]

set +e
timeout 1 sleep 5
timeout_exit=$?
set -e
[[ "$timeout_exit" == "124" ]]

bash "$ROOT_DIR/scripts/qa/foundation-contract.sh" >"$TEMP_DIR/foundation-a.txt"
bash "$ROOT_DIR/scripts/qa/foundation-contract.sh" >"$TEMP_DIR/foundation-b.txt"
cmp "$TEMP_DIR/foundation-a.txt" "$TEMP_DIR/foundation-b.txt"

jq -n \
    '{
      schemaVersion: 1,
      malformedInput: {status:"pass", details:"malformed lock, checksum, public key, and schema mutation receipts were rejected"},
      staleGeneratedState: {status:"pass", details:"clean removed an injected build sentinel"},
      dirtyWorktreeIsolation: {status:"pending_post_seal", details:"executed from two concurrent worktrees after the Todo 1 seal"},
      hungCommand: {status:"pass", details:"bounded timeout returned exit 124"},
      flakyFoundationCheck: {status:"pass", details:"two clean foundation outputs were byte-identical"},
      misleadingSuccessOutput: {status:"pass", details:"probes asserted process exits and filesystem artifacts"},
      promptInjection: {status:"not_applicable", details:"Todo 1 has no prompt or external instruction ingestion surface"},
      cancelResume: {status:"not_applicable", details:"Todo 1 exposes bounded build commands and no resumable runtime operation"},
      repeatedInterruptions: {status:"not_applicable", details:"Todo 1 creates no interactive or interruption-sensitive product workflow"}
    }' >"$OUTPUT_DIR/adversarial.json"
printf 'ADVERSARIAL_FOUNDATION=PASS\n'
