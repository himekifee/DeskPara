#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly VALIDATOR="$ROOT_DIR/scripts/qa/contract-validator.jq"
readonly DRAFT_VALIDATOR="$ROOT_DIR/scripts/qa/draft202012-validator.py"
readonly FIXTURE_ROOT="$ROOT_DIR/core/contracts/src/test/resources/contracts"
readonly MANIFEST="$FIXTURE_ROOT/fixture-manifest.json"
readonly REPORT_DIR="$ROOT_DIR/core/contracts/build/reports/contracts"
readonly TURN_SCHEMA="${TURN_SCHEMA_OVERRIDE:-$ROOT_DIR/docs/protocols/turn-response-v1.schema.json}"
readonly PERCEPTION_SCHEMA="$ROOT_DIR/docs/protocols/perception-result-v1.schema.json"

[[ "$(python3 -c "import importlib.metadata; print(importlib.metadata.version('jsonschema'))")" == "4.26.0" ]]

jq -e '
  .type == "object" and .additionalProperties == false and
  (.required | sort) == (["reply", "mood", "end", "speak", "ear_action", "magic_audio", "next_input"] | sort) and
  (.properties | keys | sort) == (["reply", "mood", "end", "speak", "ear_action", "magic_audio", "next_input"] | sort) and
  (.properties.reply | keys) == ["type"] and .properties.reply.type == "string" and
  ."$defs".nextInput.additionalProperties == false and
  (."$defs".nextInput.required | sort) == (["mic_seconds", "camera", "camera_seconds", "prompt"] | sort) and
  ."$defs".nextInput.properties.mic_seconds.maximum == 15 and
  ."$defs".nextInput.properties.camera_seconds.maximum == 10 and
  ."$defs".nextInput.properties.prompt.minLength == 1 and
  ."$defs".nextInput.properties.prompt.maxLength == 800
' "$TURN_SCHEMA" >/dev/null

jq -e '
  .type == "object" and .additionalProperties == false and
  (.required | sort) == (["status", "observation", "confidence"] | sort) and
  (.properties | keys | sort) == (["status", "observation", "confidence"] | sort) and
  .properties.observation.maxLength == 500 and
  .properties.confidence.minimum == 0 and .properties.confidence.maximum == 1
' "$PERCEPTION_SCHEMA" >/dev/null

mkdir -p "$REPORT_DIR"
parity_rows="$(mktemp "$REPORT_DIR/schema-parity.XXXXXX.tsv")"
trap 'rm -f "$parity_rows"' EXIT
valid_count=0
invalid_count=0
fallback_count=0
while IFS=$'\t' read -r relative_path contract expected case_name; do
    fixture="$FIXTURE_ROOT/$relative_path"
    if [[ "$contract" == "turn" ]]; then
        schema="$TURN_SCHEMA"
    else
        schema="$PERCEPTION_SCHEMA"
    fi
    set +e
    jq -e --arg contract "$contract" -f "$VALIDATOR" "$fixture" >/dev/null 2>&1
    jq_exit=$?
    python3 "$DRAFT_VALIDATOR" "$schema" "$fixture" >/dev/null 2>&1
    draft_exit=$?
    set -e
    if [[ "$jq_exit" -eq 0 ]]; then jq_valid=true; else jq_valid=false; fi
    if [[ "$draft_exit" -eq 0 ]]; then draft_valid=true; else draft_valid=false; fi
    if [[ "$expected" == "valid" && "$jq_valid" == true && "$draft_valid" == true ]]; then
        valid_count=$((valid_count + 1))
    elif [[ "$expected" == "invalid" && "$jq_valid" == false && "$draft_valid" == false ]]; then
        invalid_count=$((invalid_count + 1))
    else
        printf 'SCHEMA_PARITY=FAIL case=%s expected=%s draft=%s jq=%s\n' \
            "$case_name" "$expected" "$draft_valid" "$jq_valid" >&2
        exit 1
    fi
    printf '%s\t%s\t%s\t%s\t%s\n' \
        "$relative_path" "$contract" "$expected" "$draft_valid" "$jq_valid" >> "$parity_rows"
    if [[ "$relative_path" == fallback/* ]]; then
        fallback_count=$((fallback_count + 1))
    fi
done < <(jq -r '.fixtures[] | [.path, .contract, .expected, .case] | @tsv' "$MANIFEST")

jq -e --arg contract turn -f "$VALIDATOR" \
    "$ROOT_DIR/docs/protocols/fixtures/turn-terminal-valid.json" >/dev/null
set +e
jq -e --arg contract turn -f "$VALIDATOR" \
    "$ROOT_DIR/docs/protocols/fixtures/turn-illegal-mood.json" >/dev/null 2>&1
illegal_mood_exit=$?
set -e
[[ "$illegal_mood_exit" -ne 0 ]]

jq -Rn '
  [inputs | split("\t") | {
    path: .[0],
    contract: .[1],
    expected: .[2],
    draft202012Valid: (.[3] == "true"),
    jqValid: (.[4] == "true")
  }] |
  {schemaVersion: 1, validator: "jsonschema-4.26.0-Draft202012Validator", fixtures: .}
' < "$parity_rows" > "$REPORT_DIR/schema-parity-report.json.tmp"
mv "$REPORT_DIR/schema-parity-report.json.tmp" "$REPORT_DIR/schema-parity-report.json"

jq -n \
    --argjson valid "$valid_count" \
    --argjson invalid "$invalid_count" \
    --argjson fallback "$fallback_count" \
    '{schemaVersion:1,status:"pass",draft202012Validator:"jsonschema-4.26.0",validAccepted:$valid,invalidRejected:$invalid,fallbacksValidated:$fallback,contentClassification:"synthetic_non_user"}' \
    > "$REPORT_DIR/schema-validation-report.json"

jq -n \
    --arg opening "$(sha256sum "$FIXTURE_ROOT/fallback/turn-opening.json" | cut -d' ' -f1)" \
    --arg terminal "$(sha256sum "$FIXTURE_ROOT/fallback/turn-terminal.json" | cut -d' ' -f1)" \
    --arg perception "$(sha256sum "$FIXTURE_ROOT/fallback/perception-failed.json" | cut -d' ' -f1)" \
    '{schemaVersion:1,status:"pass",validationPath:"draft202012_jq_kotlin_parity_v2",contentClassification:"synthetic_non_user",fixtures:[{case:"opening",sha256:$opening},{case:"terminal",sha256:$terminal},{case:"perception_failed",sha256:$perception}]}' \
    > "$REPORT_DIR/fallback-validation-report.json"

printf 'SCHEMA_VALIDATION=PASS validator=jsonschema-4.26.0 valid=%s invalid=%s fallbacks=%s\n' \
    "$valid_count" "$invalid_count" "$fallback_count"
