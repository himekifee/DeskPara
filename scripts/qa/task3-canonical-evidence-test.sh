#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
evidence_root="${TASK3_EVIDENCE_ROOT:-${repo_root}/.omo/evidence}"
receipt="${evidence_root}/task-3-ai-water-bar-android.json"
canonical="${receipt}.jcs"
signature="${receipt}.minisig"
task_dir="${evidence_root}/task-3-ai-water-bar-android"
expected_revision="${EXPECTED_TASK3_REVISION:?expected revision is required}"
expected_tree="${EXPECTED_TASK3_TREE:?expected tree is required}"
second_invalidation="${task_dir}/rejected-3d51b02/invalidation.json"
legacy_invalidation="${task_dir}/rejected-28b8fbdf/canonical-selection-invalidation.json"
python_boundary_invalidation="${task_dir}/rejected-a438316/invalidation.json"
trust_runtime_invalidation="${task_dir}/rejected-59578a1/invalidation.json"
canonical_reconciliation_invalidation="${task_dir}/rejected-b279c45/invalidation.json"

for required in "${receipt}" "${canonical}" "${signature}" \
  "${second_invalidation}" "${legacy_invalidation}" \
  "${python_boundary_invalidation}" "${trust_runtime_invalidation}" \
  "${canonical_reconciliation_invalidation}"; do
  if [[ ! -s "${required}" ]]; then
    printf 'FAIL: canonical evidence requirement is missing: %s\n' "${required}" >&2
    exit 1
  fi
done

if [[ -e "${task_dir}/receipt.json" || -e "${task_dir}/receipt.json.jcs" || \
      -e "${task_dir}/receipt.json.minisig" ]]; then
  printf 'FAIL: a nested receipt can compete with canonical Task-3 evidence\n' >&2
  exit 1
fi

second_hash="$(sha256sum "${second_invalidation}" | cut -d' ' -f1)"
legacy_hash="$(sha256sum "${legacy_invalidation}" | cut -d' ' -f1)"
python_boundary_hash="$(sha256sum "${python_boundary_invalidation}" | cut -d' ' -f1)"
trust_runtime_hash="$(sha256sum "${trust_runtime_invalidation}" | cut -d' ' -f1)"
canonical_reconciliation_hash="$(sha256sum "${canonical_reconciliation_invalidation}" | cut -d' ' -f1)"
jq -e \
  --arg revision "${expected_revision}" \
  --arg tree "${expected_tree}" \
  --arg secondPath ".omo/evidence/task-3-ai-water-bar-android/rejected-3d51b02/invalidation.json" \
  --arg secondHash "${second_hash}" \
  --arg legacyPath ".omo/evidence/task-3-ai-water-bar-android/rejected-28b8fbdf/canonical-selection-invalidation.json" \
  --arg legacyHash "${legacy_hash}" \
  --arg pythonBoundaryPath ".omo/evidence/task-3-ai-water-bar-android/rejected-a438316/invalidation.json" \
  --arg pythonBoundaryHash "${python_boundary_hash}" \
  --arg trustRuntimePath ".omo/evidence/task-3-ai-water-bar-android/rejected-59578a1/invalidation.json" \
  --arg trustRuntimeHash "${trust_runtime_hash}" \
  --arg canonicalReconciliationPath ".omo/evidence/task-3-ai-water-bar-android/rejected-b279c45/invalidation.json" \
  --arg canonicalReconciliationHash "${canonical_reconciliation_hash}" '
    .sourceRevision == $revision and
    .testedTree == $tree and
    .sourceRevision != "28b8fbdf4ad40fc8864a48dafa1a4f87bf70ad90" and
    .sourceRevision != "3d51b02017ea2f22fe179935e94e0eb23c5e2a9a" and
    .sourceRevision != "a43831634e38671ed5caf4bc17bf00ddefdcba08" and
    .sourceRevision != "59578a1f56de0624805393a07d4613f85530d22d" and
    .sourceRevision != "b279c45505134c29b2ca262953feee7debe537f6" and
    any(.artifacts[]; .path == $secondPath and .sha256 == $secondHash) and
    any(.artifacts[]; .path == $legacyPath and .sha256 == $legacyHash) and
    any(.artifacts[]; .path == $pythonBoundaryPath and .sha256 == $pythonBoundaryHash) and
    any(.artifacts[]; .path == $trustRuntimePath and .sha256 == $trustRuntimeHash) and
    any(.artifacts[]; .path == $canonicalReconciliationPath and .sha256 == $canonicalReconciliationHash) and
    .signature.canonicalPath == ".omo/evidence/task-3-ai-water-bar-android.json.jcs" and
    .signature.signaturePath == ".omo/evidence/task-3-ai-water-bar-android.json.minisig" and
    .signature.verified == true
  ' "${receipt}" >/dev/null

printf 'PASS: canonical Task-3 evidence uniquely selects the bound final replacement\n'
