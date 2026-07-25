#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
source_root="${repo_root}/docs/protocols/service-v1"
tmp_dir="$(mktemp -d)"
test_repo="${tmp_dir}/repo"
gate="${test_repo}/scripts/qa/check-service-schema-integration.sh"
canonical_dir="${test_repo}/docs/protocols"
snapshot_dir="${test_repo}/docs/protocols/service-v1/provisional-schema-snapshot"
canonical_source_dir="${TASK2_CANONICAL_SCHEMA_DIR:-${snapshot_dir}}"
trap 'rm -rf "${tmp_dir}"' EXIT

mkdir -p "${test_repo}/scripts/qa" "${snapshot_dir}" "${tmp_dir}/bypass"
cp "${repo_root}/scripts/qa/check-service-schema-integration.sh" "${gate}"
cp "${source_root}/service-vectors-v1.json" "${test_repo}/docs/protocols/service-v1/service-vectors-v1.json"
cp "${source_root}/provisional-schema-snapshot/turn-response-v1.schema.json" \
  "${snapshot_dir}/turn-response-v1.schema.json"
cp "${source_root}/provisional-schema-snapshot/perception-result-v1.schema.json" \
  "${snapshot_dir}/perception-result-v1.schema.json"
chmod 0755 "${gate}"

if [[ -n "${TASK2_CANONICAL_SCHEMA_DIR:-}" ]]; then
  cmp "${snapshot_dir}/turn-response-v1.schema.json" \
    "${canonical_source_dir}/turn-response-v1.schema.json"
  cmp "${snapshot_dir}/perception-result-v1.schema.json" \
    "${canonical_source_dir}/perception-result-v1.schema.json"
fi
cp "${canonical_source_dir}/turn-response-v1.schema.json" "${canonical_dir}/turn-response-v1.schema.json"
cp "${canonical_source_dir}/perception-result-v1.schema.json" \
  "${canonical_dir}/perception-result-v1.schema.json"
SERVICE_CANONICAL_SCHEMA_DIR='' "${gate}" | grep -Fxq \
  'SCHEMA_INTEGRATION=PASS canonical=2 semantic_match=true'

cp "${snapshot_dir}/turn-response-v1.schema.json" "${tmp_dir}/bypass/turn-response-v1.schema.json"
cp "${snapshot_dir}/perception-result-v1.schema.json" "${tmp_dir}/bypass/perception-result-v1.schema.json"
jq '.properties.reply.type = "integer"' \
  "${canonical_dir}/turn-response-v1.schema.json" >"${canonical_dir}/turn-response-v1.schema.json.tmp"
mv "${canonical_dir}/turn-response-v1.schema.json.tmp" "${canonical_dir}/turn-response-v1.schema.json"

set +e
empty_override_output="$(SERVICE_CANONICAL_SCHEMA_DIR='' "${gate}" 2>&1)"
empty_override_status=$?
bypass_output="$(SERVICE_CANONICAL_SCHEMA_DIR="${tmp_dir}/bypass" "${gate}" 2>&1)"
bypass_status=$?
set -e
if [[ ${empty_override_status} -eq 0 || ${bypass_status} -eq 0 ]]; then
  printf 'FAIL: canonical schema mismatch was bypassed by environment influence\n' >&2
  exit 1
fi
grep -Fq 'regenerate' <<<"${empty_override_output}"
grep -Fq 'reseal' <<<"${bypass_output}"

cp "${snapshot_dir}/turn-response-v1.schema.json" "${canonical_dir}/turn-response-v1.schema.json"
rm "${canonical_dir}/perception-result-v1.schema.json"
set +e
"${gate}" >/dev/null 2>&1
partial_status=$?
set -e
if [[ ${partial_status} -eq 0 ]]; then
  printf 'FAIL: partial fixed canonical schema set was accepted\n' >&2
  exit 1
fi

rm "${canonical_dir}/turn-response-v1.schema.json"
"${gate}" | grep -Fxq 'SCHEMA_INTEGRATION=DEFERRED canonical=0 reason=parallel_task_2'
printf 'PASS: public schema preflight uses fixed repository canonical paths and strict presence policy\n'
