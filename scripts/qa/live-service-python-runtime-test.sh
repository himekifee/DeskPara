#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
internal="${repo_root}/scripts/qa/live-service-smoke-$(printf '%s' internal).sh"
removed_runtime_pattern='live-service-smoke-'"internal"'\.sh'
removed_capability_pattern='DESKPARA_'"LAUNCH"'_(FD|TOKEN)'
obsolete_http="${repo_root}/scripts/qa/service-$(printf '%s' http)-lib.sh"
obsolete_http_pattern='service-'"http"'-lib\.sh'
runtime_function_pattern='^(header_value|remaining_seconds|perform_curl|same_origin|run_probe|validate_turn_result|validate_perception_result|classify_json_response|classify_wav_response)\(\)'
temporary="$(mktemp -d /tmp/opencode/task3-python-runtime-XXXXXX)"
trap 'rm -rf "${temporary}"' EXIT

if [[ -e "${internal}" ]]; then
  printf 'FAIL: Bash runtime implementation still exists: %s\n' "${internal}" >&2
  exit 1
fi

if [[ -e "${obsolete_http}" ]]; then
  printf 'FAIL: obsolete shell HTTP runtime still exists: %s\n' "${obsolete_http}" >&2
  exit 1
fi

if rg -n "${removed_runtime_pattern}|${removed_capability_pattern}|${obsolete_http_pattern}" \
  --glob '!live-service-python-runtime-test.sh' \
  "${repo_root}/scripts/qa" "${repo_root}/docs/protocols/services-v1.md"; then
  printf 'FAIL: removed Bash runtime boundary is still referenced\n' >&2
  exit 1
fi

if rg -n "${runtime_function_pattern}" --glob '*.sh' \
  --glob '!live-service-python-runtime-test.sh' "${repo_root}/scripts/qa"; then
  printf 'FAIL: shell response or HTTP runtime function remains\n' >&2
  exit 1
fi

/usr/bin/python3 -I - "${repo_root}" <<'PY'
import ast
import pathlib
import sys

root = pathlib.Path(sys.argv[1])
runtime_files = [root / "scripts/qa/live-service-smoke.py"]
runtime_files.extend(sorted((root / "scripts/qa/live_service").glob("*.py")))
for runtime_file in runtime_files:
    source = runtime_file.read_text(encoding="utf-8")
    tree = ast.parse(source, filename=str(runtime_file))
    for node in ast.walk(tree):
        if isinstance(node, ast.Constant) and isinstance(node.value, str):
            if "bash" in node.value.lower() or "live-service-smoke-internal" in node.value:
                raise SystemExit(f"forbidden runtime shell reference: {runtime_file}:{node.lineno}")
PY

DESKPARA_SERVICE_STATUS_FILE="${temporary}/status.json" \
  strace -f -e trace=process -o "${temporary}/process.trace" \
  "${repo_root}/scripts/qa/live-service-smoke.py" --offline >/dev/null
if rg 'execve\("[^"]*bash"' "${temporary}/process.trace"; then
  printf 'FAIL: Python smoke orchestration launched Bash\n' >&2
  exit 1
fi

printf 'PASS: public smoke orchestration has no Bash HTTP/runtime implementation or reference\n'
