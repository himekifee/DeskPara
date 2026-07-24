#!/usr/bin/env bash
set -euo pipefail

readonly model_dir="${1:-}"
readonly require_model="${2:-false}"
readonly manifest_name="manifest-v1.json"
readonly max_native_and_model_bytes=$((50 * 1024 * 1024))
readonly sherpa_arm64_native_bytes=31304688
readonly max_installed_bytes=$((80 * 1024 * 1024))
readonly base_installed_bytes=66239408
readonly combined_model_budget=$((max_native_and_model_bytes - sherpa_arm64_native_bytes))
readonly installed_model_budget=$((max_installed_bytes - base_installed_bytes))
readonly max_model_bytes=$((combined_model_budget < installed_model_budget ? combined_model_budget : installed_model_budget))

if [[ -z "$model_dir" || ! -d "$model_dir" ]]; then
    if [[ "$require_model" == "true" ]]; then
        printf 'HOTWORD_MODEL=FAIL reason=missing_required_model\n' >&2
        exit 1
    fi
    printf 'HOTWORD_MODEL=blocked_external reason=model_pack_not_injected\n'
    exit 0
fi

readonly manifest="$model_dir/$manifest_name"
[[ -f "$manifest" ]] || { printf 'HOTWORD_MODEL=FAIL reason=missing_manifest\n' >&2; exit 1; }

jq -e '
  (keys | sort) == (["architecture","decoder","encoder","engine","files","joiner","keywords","license_file","phrase","schema_version","tokens"] | sort) and
  .schema_version == 1 and
  .engine == "sherpa-onnx-v1.13.4" and
  .architecture == "arm64-v8a" and
  .phrase == "猫娘猫娘" and
  ([.encoder,.decoder,.joiner,.tokens,.keywords,.license_file] | all(type == "string" and test("^[A-Za-z0-9._-]+$"))) and
  (.files | type == "array" and length == 6) and
  (.files | all((keys | sort) == ["path","sha256"] and (.path | test("^[A-Za-z0-9._-]+$")) and (.sha256 | test("^[0-9a-f]{64}$")))) and
  ([.files[].path] | sort) == ([.encoder,.decoder,.joiner,.tokens,.keywords,.license_file] | sort)
' "$manifest" >/dev/null || { printf 'HOTWORD_MODEL=FAIL reason=invalid_manifest\n' >&2; exit 1; }

license_file="$(jq -r '.license_file' "$manifest")"
readonly license_file
[[ -s "$model_dir/$license_file" ]] || { printf 'HOTWORD_MODEL=FAIL reason=missing_license\n' >&2; exit 1; }

total_bytes=0
while IFS=$'\t' read -r relative_path expected_sha; do
    readonly_file="$model_dir/$relative_path"
    [[ -f "$readonly_file" && ! -L "$readonly_file" ]] || {
        printf 'HOTWORD_MODEL=FAIL reason=missing_or_linked_file file=%s\n' "$relative_path" >&2
        exit 1
    }
    actual_sha="$(sha256sum "$readonly_file" | cut -d' ' -f1)"
    [[ "$actual_sha" == "$expected_sha" ]] || {
        printf 'HOTWORD_MODEL=FAIL reason=hash_mismatch file=%s\n' "$relative_path" >&2
        exit 1
    }
    file_bytes="$(stat -c '%s' "$readonly_file")"
    total_bytes=$((total_bytes + file_bytes))
done < <(jq -r '.files[] | [.path,.sha256] | @tsv' "$manifest")

(( total_bytes <= max_model_bytes )) || {
    printf 'HOTWORD_MODEL=FAIL reason=size_budget model_bytes=%d max_model_bytes=%d\n' "$total_bytes" "$max_model_bytes" >&2
    exit 1
}

printf 'HOTWORD_MODEL=PASS model_bytes=%d native_bytes=%d combined_bytes=%d installed_bytes=%d\n' \
    "$total_bytes" "$sherpa_arm64_native_bytes" "$((total_bytes + sherpa_arm64_native_bytes))" \
    "$((total_bytes + base_installed_bytes))"
