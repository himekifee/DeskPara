#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly mode="${1:---source-only}"
readonly shellcheck_bin="${SHELLCHECK_BIN:-shellcheck}"
readonly gitleaks_bin="${GITLEAKS_BIN:-gitleaks}"

case "$mode" in
    --source-only) ;;
    --audit-plan)
        plan_path="${2:?plan path is required}"
        [[ -f "$ROOT_DIR/$plan_path" ]]
        ;;
    *)
        printf 'unknown release gate mode: %s\n' "$mode" >&2
        exit 2
        ;;
esac

bash "$ROOT_DIR/scripts/qa/foundation-contract.sh"
bash "$ROOT_DIR/scripts/qa/verify-tools-lock.sh"
bash "$ROOT_DIR/scripts/qa/verify-module-graph.sh"

mapfile -t shell_scripts < <(rg --files "$ROOT_DIR/scripts" -g '*.sh' | sort)
"$shellcheck_bin" "${shell_scripts[@]}"

if [[ -d "$ROOT_DIR/.git" ]]; then
    "$gitleaks_bin" dir --redact "$ROOT_DIR"
    "$gitleaks_bin" git --redact "$ROOT_DIR"
fi

python3 -I "$ROOT_DIR/scripts/qa/dependency_policy_test.py"

for policy_mode in licenses sbom; do
    bash "$ROOT_DIR/scripts/qa/dependency-policy.sh" "$policy_mode"
done

printf 'RELEASE_SOURCE_GATES=PASS\n'
