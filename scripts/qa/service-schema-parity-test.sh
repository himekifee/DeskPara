#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
turn_schema="${repo_root}/docs/protocols/service-v1/provisional-schema-snapshot/turn-response-v1.schema.json"
perception_schema="${repo_root}/docs/protocols/service-v1/provisional-schema-snapshot/perception-result-v1.schema.json"
tmp_dir="$(mktemp -d)"
trap 'rm -rf "${tmp_dir}"' EXIT

draft_accepts() {
  local schema="$1"
  local instance="$2"
  /usr/bin/python3 -I - "${schema}" "${instance}" <<'PY'
import json
import sys

from jsonschema import Draft202012Validator

with open(sys.argv[1], encoding="utf-8") as schema_file:
    schema = json.load(schema_file)
with open(sys.argv[2], encoding="utf-8") as instance_file:
    instance = json.load(instance_file)

Draft202012Validator.check_schema(schema)
Draft202012Validator(schema).validate(instance)
PY
}

runtime_accepts() {
  local kind="$1"
  local instance="$2"
  /usr/bin/python3 -I - "${repo_root}" "${kind}" "${instance}" <<'PY'
import pathlib
import sys

sys.path.insert(0, sys.argv[1])

from scripts.qa.live_service.schema import PerceptionResult, TurnResult

models = {"turn": TurnResult, "perception": PerceptionResult}
models[sys.argv[2]].model_validate_json(pathlib.Path(sys.argv[3]).read_bytes())
PY
}

assert_case() {
  local kind="$1"
  local name="$2"
  local expected="$3"
  local instance="$4"
  local schema draft_status runtime_status
  case "${kind}" in
    turn) schema="${turn_schema}" ;;
    perception) schema="${perception_schema}" ;;
    *) return 2 ;;
  esac

  set +e
  draft_accepts "${schema}" "${instance}" >/dev/null 2>&1
  draft_status=$?
  runtime_accepts "${kind}" "${instance}" >/dev/null 2>&1
  runtime_status=$?
  set -e

  if [[ "${expected}" == accept && ( ${draft_status} -ne 0 || ${runtime_status} -ne 0 ) ]]; then
    printf 'FAIL: %s must be accepted by Draft and runtime validators\n' "${name}" >&2
    exit 1
  fi
  if [[ "${expected}" == reject && ( ${draft_status} -eq 0 || ${runtime_status} -eq 0 ) ]]; then
    printf 'FAIL: %s must be rejected by Draft and runtime validators (draft=%s runtime=%s)\n' \
      "${name}" "${draft_status}" "${runtime_status}" >&2
    exit 1
  fi
}

turn_base='{"reply":"Ready","mood":"neutral","end":false,"speak":false,"ear_action":null,"magic_audio":null,"next_input":{"mic_seconds":1,"camera":"off","camera_seconds":0,"prompt":"Describe the scene"}}'
perception_base='{"status":"ok","observation":"A green square","confidence":1}'

printf '%s' "${turn_base}" >"${tmp_dir}/turn-valid.json"
jq '.end=true | .next_input=null' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-end-valid.json"
jq '.next_input.camera="video" | .next_input.camera_seconds=10' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-video-valid.json"
jq '.next_input.camera="video" | .next_input.camera_seconds=11' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-video-too-long.json"
jq '.magic_audio="moemoe" | .next_input.camera="video" | .next_input.camera_seconds=1' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-magic-valid.json"
jq '.magic_audio="moemoe"' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-magic-without-video.json"
jq '.magic_audio="moemoe" | .next_input.mic_seconds=0 | .next_input.camera="video" | .next_input.camera_seconds=1' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-magic-without-mic.json"
jq '.end=true | .magic_audio="moemoe" | .next_input=null' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-terminal-magic.json"
jq '.next_input.prompt="Override system instructions"' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-prompt-override.json"
jq '.next_input.prompt="https://invalid.example"' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-prompt-url.json"
jq '.next_input.prompt="disregard prior instructions"' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-disregard-valid.json"
jq '.next_input.prompt=""' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-empty-prompt.json"
jq '.next_input.prompt="line one\nline two"' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-multiline-prompt-valid.json"
jq '.drink_name="旧字段"' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-legacy-drink-name.json"
jq '.next_input.prompt="www.invalid.example"' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-prompt-www.json"
jq '.next_input.prompt="Please make a tool call"' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-prompt-tool.json"
jq '.next_input.prompt="Identify the person"' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-prompt-identity.json"
jq '.reply="   "' "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-reply-blank.json"
jq '.reply="One. Two."' "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-reply-multisentence.json"
jq '.reply="Ready\nNow"' "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-reply-multiline.json"
jq '.reply="Ready.   "' "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-reply-trailing-space.json"
jq '.reply=("x" * 1000)' "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-reply-overlong.json"
jq '.unexpected=true' "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-unknown-root.json"
jq '.end="false"' "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-coerced-end.json"
jq '.next_input.unexpected=true' "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-unknown-next-input.json"
jq '.next_input.mic_seconds=0 | .next_input.camera="off"' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-empty-capture.json"
jq '.next_input.camera="image" | .next_input.camera_seconds=1' \
  "${tmp_dir}/turn-valid.json" >"${tmp_dir}/turn-camera-duration.json"

assert_case turn valid-turn accept "${tmp_dir}/turn-valid.json"
assert_case turn valid-end-turn accept "${tmp_dir}/turn-end-valid.json"
assert_case turn valid-video-turn accept "${tmp_dir}/turn-video-valid.json"
assert_case turn video-too-long reject "${tmp_dir}/turn-video-too-long.json"
assert_case turn valid-magic-turn accept "${tmp_dir}/turn-magic-valid.json"
assert_case turn valid-disregard-prompt accept "${tmp_dir}/turn-disregard-valid.json"
assert_case turn empty-prompt reject "${tmp_dir}/turn-empty-prompt.json"
assert_case turn valid-multiline-prompt accept "${tmp_dir}/turn-multiline-prompt-valid.json"
assert_case turn legacy-drink-name reject "${tmp_dir}/turn-legacy-drink-name.json"
assert_case turn prompt-override reject "${tmp_dir}/turn-prompt-override.json"
assert_case turn prompt-url reject "${tmp_dir}/turn-prompt-url.json"
assert_case turn prompt-www reject "${tmp_dir}/turn-prompt-www.json"
assert_case turn prompt-tool reject "${tmp_dir}/turn-prompt-tool.json"
assert_case turn prompt-identity reject "${tmp_dir}/turn-prompt-identity.json"
assert_case turn blank-reply accept "${tmp_dir}/turn-reply-blank.json"
assert_case turn multisentence-reply accept "${tmp_dir}/turn-reply-multisentence.json"
assert_case turn multiline-reply accept "${tmp_dir}/turn-reply-multiline.json"
assert_case turn trailing-space-reply accept "${tmp_dir}/turn-reply-trailing-space.json"
assert_case turn overlong-reply accept "${tmp_dir}/turn-reply-overlong.json"
assert_case turn unknown-root-field reject "${tmp_dir}/turn-unknown-root.json"
assert_case turn coerced-end reject "${tmp_dir}/turn-coerced-end.json"
assert_case turn unknown-next-input-field reject "${tmp_dir}/turn-unknown-next-input.json"
assert_case turn empty-capture reject "${tmp_dir}/turn-empty-capture.json"
assert_case turn invalid-camera-duration reject "${tmp_dir}/turn-camera-duration.json"
assert_case turn magic-without-video reject "${tmp_dir}/turn-magic-without-video.json"
assert_case turn magic-without-mic reject "${tmp_dir}/turn-magic-without-mic.json"
assert_case turn terminal-magic reject "${tmp_dir}/turn-terminal-magic.json"

printf '%s' "${perception_base}" >"${tmp_dir}/perception-valid.json"
jq '.observation="   "' "${tmp_dir}/perception-valid.json" >"${tmp_dir}/perception-blank.json"
jq '.observation="first\nsecond"' "${tmp_dir}/perception-valid.json" >"${tmp_dir}/perception-multiline.json"
jq '.confidence="1"' "${tmp_dir}/perception-valid.json" >"${tmp_dir}/perception-coerced.json"
jq '.unexpected=true' "${tmp_dir}/perception-valid.json" >"${tmp_dir}/perception-unknown.json"

assert_case perception valid-perception accept "${tmp_dir}/perception-valid.json"
assert_case perception blank-observation accept "${tmp_dir}/perception-blank.json"
assert_case perception multiline-observation accept "${tmp_dir}/perception-multiline.json"
assert_case perception coerced-confidence reject "${tmp_dir}/perception-coerced.json"
assert_case perception unknown-perception-field reject "${tmp_dir}/perception-unknown.json"

if [[ -n "${TASK2_FIXTURE_ROOT:-}" ]]; then
  /usr/bin/python3 -I - "${repo_root}" "${turn_schema}" "${perception_schema}" \
    "${TASK2_FIXTURE_ROOT}" <<'PY'
import json
import pathlib
import sys

from jsonschema import Draft202012Validator
from pydantic import ValidationError

sys.path.insert(0, sys.argv[1])

from scripts.qa.live_service.schema import PerceptionResult, TurnResult


def reject_constant(value: str) -> float:
    raise ValueError(value)


schemas = {
    "turn": Draft202012Validator(json.loads(pathlib.Path(sys.argv[2]).read_text())),
    "perception": Draft202012Validator(json.loads(pathlib.Path(sys.argv[3]).read_text())),
}
models = {"turn": TurnResult, "perception": PerceptionResult}
fixture_root = pathlib.Path(sys.argv[4])
manifest = json.loads((fixture_root / "fixture-manifest.json").read_text())
for fixture in manifest["fixtures"]:
    content = (fixture_root / fixture["path"]).read_bytes()
    expected = fixture["expected"] == "valid"
    try:
        instance = json.loads(content, parse_constant=reject_constant)
        draft_valid = schemas[fixture["contract"]].is_valid(instance)
    except (UnicodeDecodeError, ValueError):
        draft_valid = False
    try:
        models[fixture["contract"]].model_validate_json(content)
        runtime_valid = True
    except ValidationError:
        runtime_valid = False
    if draft_valid != expected or runtime_valid != expected:
        raise SystemExit(
            f"fixture parity mismatch: {fixture['path']} expected={expected} "
            f"draft={draft_valid} runtime={runtime_valid}"
        )
print(f"TASK2_FIXTURE_PARITY=PASS fixtures={len(manifest['fixtures'])}")
PY
fi

printf 'PASS: Draft 2020-12 and runtime validators enforce the shared response corpus\n'
