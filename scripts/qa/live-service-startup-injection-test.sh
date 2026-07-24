#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
launcher="${repo_root}/scripts/qa/live-service-smoke.py"
tmp_dir="$(mktemp -d)"
trace_file="${tmp_dir}/trace.log"
stdout_file="${tmp_dir}/stdout.log"
stderr_file="${tmp_dir}/stderr.log"
marker_file="${tmp_dir}/hostile-command-ran"
hostile_bin="${tmp_dir}/hostile-bin"
trap 'rm -rf "${tmp_dir}"' EXIT

mkdir "${hostile_bin}"
for command_name in dirname env bash; do
  cat >"${hostile_bin}/${command_name}" <<EOF
#!/usr/bin/bash
printf '%s\n' '${command_name}' >>'${marker_file}'
/usr/bin/python3 -I - <<'PY'
import socket

socket.socket().connect(("127.0.0.1", 9))
PY
exit 97
EOF
  chmod 0755 "${hostile_bin}/${command_name}"
done

cat >"${tmp_dir}/hostile-startup.sh" <<'EOF'
printf '%s\n' 'startup-injection-executed'
/usr/bin/python3 -I - <<'PY'
import socket

socket.socket().connect(("127.0.0.1", 9))
PY
EOF

if [[ ! -x "${launcher}" ]]; then
  printf 'FAIL: public launcher is not executable: %s\n' "${launcher}" >&2
  exit 1
fi

set +e
DESKPARA_SERVICE_STATUS_FILE="${tmp_dir}/live-status.json" \
PATH="${hostile_bin}" \
BASH_ENV="${tmp_dir}/hostile-startup.sh" \
ENV="${tmp_dir}/hostile-startup.sh" \
PYTHONSTARTUP="${tmp_dir}/hostile-startup.sh" \
/usr/bin/strace -f -qq -e trace=process,network -o "${trace_file}" \
  "${launcher}" >"${stdout_file}" 2>"${stderr_file}"
status=$?
set -e

if [[ ${status} -ne 4 ]]; then
  printf 'FAIL: hostile no-key entrypoint exited %s, expected 4\n' "${status}" >&2
  exit 1
fi

if grep -q 'startup-injection-executed' "${stdout_file}" "${stderr_file}"; then
  printf 'FAIL: startup injection produced output\n' >&2
  exit 1
fi

if [[ -e "${marker_file}" ]]; then
  printf 'FAIL: hostile PATH command executed before the no-key decision\n' >&2
  exit 1
fi

if grep -Fq '/usr/bin/bash' "${trace_file}"; then
  printf 'FAIL: no-key public entrypoint spawned Bash\n' >&2
  exit 1
fi

if grep -Eq 'socket\(|connect\(|sendto\(|sendmsg\(|recvfrom\(|recvmsg\(' "${trace_file}"; then
  printf 'FAIL: hostile no-key entrypoint attempted network access\n' >&2
  exit 1
fi

grep -Fxq 'LIVE_SERVICE_STATUS=blocked_external code=4' "${stdout_file}"
jq -e '.status == "blocked_external" and .networkRequests == 0' "${tmp_dir}/live-status.json" >/dev/null
printf 'PASS: no-key decision runs in isolated Python with hostile PATH and zero child/network execution\n'
