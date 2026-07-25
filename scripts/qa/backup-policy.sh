#!/usr/bin/env bash
set -euo pipefail

readonly api="${1:?API level is required}"
case "$api" in
    34|37) ;;
    *)
        printf 'BACKUP_POLICY=FAIL reason=unsupported_api api=%s\n' "$api" >&2
        exit 2
        ;;
esac

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly adb_bin="${ADB_BIN:-adb}"
readonly target_package="ai.deskpara.waterbar.debug"
readonly control_package="ai.deskpara.waterbar.backupprobe"
readonly transport="com.android.localtransport/.LocalTransport"
readonly target_apk="$ROOT_DIR/app/build/outputs/apk/debug/app-debug.apk"
readonly control_apk="$ROOT_DIR/test/backup-probe/build/outputs/apk/debug/backup-probe-debug.apk"
readonly sentinel_path="files/backup-policy-sentinel"
temporary="$(mktemp -d)"
readonly temporary

serial="${BACKUP_POLICY_SERIAL:-}"

adb_for() {
    "$adb_bin" -s "$serial" "$@"
}

cleanup() {
    if [[ -n "$serial" ]]; then
        adb_for uninstall "$target_package" >/dev/null 2>&1 || true
        adb_for uninstall "$control_package" >/dev/null 2>&1 || true
        adb_for shell bmgr enable true >/dev/null 2>&1 || true
        adb_for shell settings put secure backup_auto_restore 1 >/dev/null 2>&1 || true
    fi
    rm -rf "$temporary"
}
trap cleanup EXIT

static_policy() {
    rg -Fq 'android:allowBackup="false"' "$ROOT_DIR/app/src/main/AndroidManifest.xml"
    rg -Fq 'android:fullBackupContent="false"' "$ROOT_DIR/app/src/main/AndroidManifest.xml"
    rg -Fq '<exclude domain="root" path="." />' "$ROOT_DIR/app/src/main/res/xml/data_extraction_rules.xml"
    rg -Fq 'android:allowBackup="true"' "$ROOT_DIR/test/backup-probe/src/main/AndroidManifest.xml"
}

select_device() {
    local candidate candidate_api
    if [[ -n "$serial" ]]; then
        candidate_api="$(adb_for shell getprop ro.build.version.sdk | tr -d '\r')"
        [[ "$candidate_api" == "$api" ]] || {
            printf 'BACKUP_POLICY=blocked_external api=%s reason=requested_device_api_mismatch observed=%s\n' "$api" "$candidate_api"
            exit 3
        }
        return
    fi
    while IFS= read -r candidate; do
        [[ -n "$candidate" ]] || continue
        candidate_api="$("$adb_bin" -s "$candidate" shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r')"
        if [[ "$candidate_api" == "$api" ]]; then
            serial="$candidate"
            return
        fi
    done < <("$adb_bin" devices | awk 'NR > 1 && $2 == "device" {print $1}')
    printf 'BACKUP_POLICY=blocked_external api=%s reason=no_matching_adb_device\n' "$api"
    exit 3
}

require_output() {
    local output="$1"
    local pattern="$2"
    local reason="$3"
    if ! grep -Eq "$pattern" <<<"$output"; then
        printf 'BACKUP_POLICY=FAIL api=%s reason=%s\n' "$api" "$reason" >&2
        exit 1
    fi
}

select_transport() {
    local transports selected
    transports="$(adb_for shell bmgr list transports 2>&1 | tr -d '\r')"
    if ! grep -Fq "$transport" <<<"$transports"; then
        if [[ "$(adb_for shell getprop ro.kernel.qemu | tr -d '\r')" != "1" ]]; then
            static_policy
            printf 'BACKUP_POLICY=blocked_external api=%s reason=physical_device_has_no_localtransport static_policy=pass\n' "$api"
            exit 3
        fi
        printf 'BACKUP_POLICY=FAIL api=%s reason=localtransport_missing\n' "$api" >&2
        exit 1
    fi
    selected="$(adb_for shell bmgr transport "$transport" 2>&1 | tr -d '\r')"
    require_output "$selected" 'Selected transport|formerly' 'transport_selection_output'
}

install_clean() {
    adb_for uninstall "$target_package" >/dev/null 2>&1 || true
    adb_for uninstall "$control_package" >/dev/null 2>&1 || true
    adb_for install -t "$target_apk" >/dev/null
    adb_for install -t "$control_apk" >/dev/null
    adb_for shell am start -W -n "$control_package/.BackupProbeActivity" >/dev/null
    adb_for shell input keyevent HOME >/dev/null
}

seed() {
    local package="$1"
    local value="$2"
    adb_for shell run-as "$package" mkdir -p files
    printf '%s' "$value" | adb_for shell run-as "$package" tee "$sentinel_path" >/dev/null
}

read_sentinel() {
    local package="$1"
    adb_for exec-out run-as "$package" cat "$sentinel_path" 2>/dev/null || true
}

assert_value() {
    local package="$1"
    local expected="$2"
    local reason="$3"
    local actual
    actual="$(read_sentinel "$package")"
    if [[ "$actual" != "$expected" ]]; then
        printf 'BACKUP_POLICY=FAIL api=%s reason=%s\n' "$api" "$reason" >&2
        exit 1
    fi
}

assert_absent() {
    local package="$1"
    local reason="$2"
    if adb_for shell run-as "$package" test -e "$sentinel_path" >/dev/null 2>&1; then
        printf 'BACKUP_POLICY=FAIL api=%s reason=%s\n' "$api" "$reason" >&2
        exit 1
    fi
}

backup_packages() {
    local output
    output="$(adb_for shell bmgr backupnow "$control_package" "$target_package" 2>&1 | tr -d '\r')"
    require_output "$output" "$control_package.*(Success|result: 0)|Package $control_package with result: Success" 'control_backup_output'
    require_output "$output" "Package $target_package with result: Backup is not allowed" 'target_backup_exclusion_output'
}

restore_token() {
    local deadline sets token
    deadline=$((SECONDS + 30))
    while ((SECONDS <= deadline)); do
        sets="$(adb_for shell bmgr list sets 2>&1 | tr -d '\r')"
        token="$(awk 'match($1, /^(0x)?[0-9A-Fa-f]+$/) {print $1; exit}' <<<"$sets")"
        if [[ -n "$token" ]]; then
            printf '%s' "$token"
            return
        fi
        sleep 1
    done
    printf 'BACKUP_POLICY=FAIL api=%s reason=restore_token_timeout\n' "$api" >&2
    exit 1
}

wipe_packages() {
    adb_for shell bmgr wipe "$transport" "$target_package" >/dev/null 2>&1 || true
    adb_for shell bmgr wipe "$transport" "$control_package" >/dev/null 2>&1 || true
    adb_for shell pm clear "$target_package" >/dev/null 2>&1 || true
    adb_for shell pm clear "$control_package" >/dev/null 2>&1 || true
}

static_policy
[[ -f "$target_apk" && -f "$control_apk" ]] || {
    printf 'BACKUP_POLICY=FAIL api=%s reason=debug_apk_missing\n' "$api" >&2
    exit 1
}
select_device
select_transport
adb_for shell bmgr enable true >/dev/null
adb_for shell settings put secure backup_auto_restore 1 >/dev/null
wipe_packages

# Cycle A proves normal automatic restore for the control and complete target exclusion.
install_clean
seed "$control_package" A
seed "$target_package" A
backup_packages
token_a="$(restore_token)"
readonly token_a
adb_for uninstall "$target_package" >/dev/null
adb_for uninstall "$control_package" >/dev/null
adb_for install -t "$target_apk" >/dev/null
adb_for install -t "$control_apk" >/dev/null
assert_value "$control_package" A 'cycle_a_control_restore_missing'
assert_absent "$target_package" 'cycle_a_target_restored'

# Cycle B is independent and must produce a distinct restore set before explicit restore.
wipe_packages
install_clean
seed "$control_package" B
seed "$target_package" B
backup_packages
token_b="$(restore_token)"
readonly token_b
if [[ "$token_b" == "$token_a" ]]; then
    printf 'BACKUP_POLICY=FAIL api=%s reason=cycle_b_distinct_token_missing token=%s\n' "$api" "$token_b" >&2
    exit 1
fi

adb_for shell bmgr enable false >/dev/null
adb_for shell settings put secure backup_auto_restore 0 >/dev/null
adb_for uninstall "$target_package" >/dev/null
adb_for uninstall "$control_package" >/dev/null
adb_for install -t "$target_apk" >/dev/null
adb_for install -t "$control_apk" >/dev/null
assert_absent "$control_package" 'cycle_b_disabled_control_auto_restore'
assert_absent "$target_package" 'cycle_b_disabled_target_auto_restore'

adb_for shell bmgr enable true >/dev/null
adb_for shell settings put secure backup_auto_restore 1 >/dev/null
select_transport
restore_output="$(adb_for shell bmgr restore "$token_b" "$control_package" "$target_package" 2>&1 | tr -d '\r')"
require_output "$restore_output" 'restore|Restore|finished|Finished' 'cycle_b_explicit_restore_output'
assert_value "$control_package" B 'cycle_b_control_restore_missing'
assert_absent "$target_package" 'cycle_b_target_restored'

printf 'BACKUP_POLICY=PASS api=%s token_a=%s token_b=%s control_restored=true target_absent=true\n' \
    "$api" "$token_a" "$token_b"
