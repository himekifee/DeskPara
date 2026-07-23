#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
TEMP_DIR="$(mktemp -d /tmp/opencode/task1-evidence-validator-XXXXXX)"
readonly TEMP_DIR
readonly VALID_FIXTURE="$TEMP_DIR/valid.json"

cleanup() {
    rm -rf "$TEMP_DIR"
}
trap cleanup EXIT

jq -n '
  {
    schemaVersion: 1,
    task: 1,
    plan: "ai-water-bar-android",
    session: "validator-regression",
    sourceRevision: ("a" * 40),
    testedTree: ("b" * 40),
    evidenceClass: "unit",
    runtimeMode: "foundation",
    assetTier: "none",
    endpointOrigin: null,
    deviceFingerprint: null,
    commands: [{
      command: "true",
      exitCode: 0,
      timeoutSeconds: 1,
      outputSha256: ("c" * 64)
    }],
    artifacts: [{path: "artifact.txt", sha256: ("d" * 64)}],
    assertions: [{name: "valid", status: "pass", details: "fixture is valid"}],
    adversarial: (reduce range(0; 9) as $index ({};
      . + {("case" + ($index | tostring)): {status: "pass", details: "covered"}}
    )),
    cleanup: [{resource: "temporary fixture", status: "removed"}],
    signature: {
      canonicalPath: "receipt.json.jcs",
      signaturePath: "receipt.json.minisig",
      publicKeySha256: ("e" * 64),
      verified: true
    }
  }
' >"$VALID_FIXTURE"

run_validator() {
    local fixture="$1"
    EVIDENCE_FILE="$fixture" bash "$ROOT_DIR/scripts/qa/evidence.sh" validate
}

expect_valid() {
    local name="$1"
    local fixture="$2"
    if ! run_validator "$fixture" >"$TEMP_DIR/$name.log" 2>&1; then
        printf 'VALIDATOR_REGRESSION=FAIL expected-valid case=%s\n' "$name" >&2
        cat "$TEMP_DIR/$name.log" >&2
        exit 1
    fi
    printf 'VALIDATOR_CASE=PASS expected-valid case=%s\n' "$name"
}

expect_invalid() {
    local name="$1"
    local filter="$2"
    local fixture="$TEMP_DIR/$name.json"
    jq "$filter" "$VALID_FIXTURE" >"$fixture"
    if run_validator "$fixture" >"$TEMP_DIR/$name.log" 2>&1; then
        printf 'VALIDATOR_REGRESSION=FAIL expected-invalid case=%s\n' "$name" >&2
        exit 1
    fi
    printf 'VALIDATOR_CASE=PASS expected-invalid case=%s\n' "$name"
}

expect_valid valid "$VALID_FIXTURE"
expect_invalid fractional-task '.task = 1.5'
expect_invalid fractional-exit-code '.commands[0].exitCode = 0.5'
expect_invalid fractional-timeout '.commands[0].timeoutSeconds = 1.5'
expect_invalid missing-required-field 'del(.runtimeMode)'
expect_invalid missing-nested-field 'del(.commands[0].timeoutSeconds)'
expect_invalid extra-top-level-field '.unexpected = true'
expect_invalid extra-nested-field '.commands[0].unexpected = true'
expect_invalid malformed-revision-sha '.sourceRevision = "abc"'
expect_invalid malformed-output-sha '.commands[0].outputSha256 = "abc"'
expect_invalid invalid-runtime-enum '.runtimeMode = "invalid"'
expect_invalid invalid-assertion-status '.assertions[0].status = "blocked_downstream"'
expect_invalid invalid-cleanup-status '.cleanup[0].status = "pass"'
expect_invalid empty-commands '.commands = []'
expect_invalid empty-assertions '.assertions = []'
expect_invalid empty-cleanup '.cleanup = []'
expect_invalid insufficient-adversarial '.adversarial |= with_entries(select(.key != "case8"))'
expect_invalid invalid-adversarial-disposition '.adversarial.case0.status = "pending"'
expect_invalid invalid-signature '.signature.verified = false'
expect_invalid zero-timeout '.commands[0].timeoutSeconds = 0'
expect_invalid empty-command '.commands[0].command = ""'
expect_invalid wrong-endpoint-type '.endpointOrigin = 7'

printf 'EVIDENCE_VALIDATOR_REGRESSION=PASS\n'
