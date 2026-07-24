#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
vector_root="${repo_root}/docs/protocols/service-v1"
manifest="${vector_root}/service-vectors-v1.json"
canonical_root="${repo_root}/docs/protocols"

if (( $# != 0 )); then
  printf 'schema integration gate accepts no options\n' >&2
  exit 2
fi

semantic_sha256() {
  jq -S -c '
    walk(
      if type == "object" then
        del(."$id", .title, .description, ."$comment", .examples, .default)
      else
        .
      end
    )
  ' "$1" | sha256sum | cut -d' ' -f1
}

fail_reconciliation() {
  printf 'SCHEMA_INTEGRATION=FAIL %s\n' "$1" >&2
  printf 'Reconcile the provisional snapshot with canonical Task-2 schemas, regenerate via scripts/qa/generate-service-vectors.sh, rerun Task-3 QA, and reseal evidence.\n' >&2
  exit 1
}

missing_count=0
while IFS=$'\t' read -r name snapshot_path expected_raw canonical_name; do
  snapshot="${vector_root}/${snapshot_path}"
  canonical="${canonical_root}/${canonical_name}"
  [[ -f "${snapshot}" ]] || fail_reconciliation "missing provisional ${name} schema"
  actual_raw="$(sha256sum "${snapshot}" | cut -d' ' -f1)"
  [[ "${actual_raw}" == "${expected_raw}" ]] || \
    fail_reconciliation "provisional ${name} raw hash does not match the vector manifest"
  if [[ ! -f "${canonical}" ]]; then
    missing_count=$((missing_count + 1))
    continue
  fi
  [[ "$(semantic_sha256 "${snapshot}")" == "$(semantic_sha256 "${canonical}")" ]] || \
    fail_reconciliation "canonical ${name} schema differs semantically from the provisional snapshot"
done < <(jq -er '
  .provisionalSchemaSnapshot as $snapshot |
  [
    ["TurnResponse", $snapshot.turnResponsePath, $snapshot.turnResponseSha256, $snapshot.turnResponseCanonicalPath],
    ["PerceptionResult", $snapshot.perceptionResultPath, $snapshot.perceptionResultSha256, $snapshot.perceptionResultCanonicalPath]
  ][] | @tsv
' "${manifest}")

if (( missing_count == 0 )); then
  printf 'SCHEMA_INTEGRATION=PASS canonical=2 semantic_match=true\n'
  exit 0
fi
if (( missing_count == 2 )); then
  printf 'SCHEMA_INTEGRATION=DEFERRED canonical=0 reason=parallel_task_2\n'
  exit 0
fi
fail_reconciliation "canonical schema set is incomplete (${missing_count}/2 missing)"
