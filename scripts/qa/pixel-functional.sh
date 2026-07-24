#!/usr/bin/env bash
set -euo pipefail

ANDROID_SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
readonly ANDROID_SDK_ROOT
readonly adb_bin="${ANDROID_SDK_ROOT:+$ANDROID_SDK_ROOT/platform-tools/adb}"
serial=""
apk=""
expected_cert=""
origin_unsigned_sha=""
live=false

while (($# > 0)); do
    case "$1" in
        --serial) serial="${2:?serial value required}"; shift 2 ;;
        --apk) apk="${2:?apk value required}"; shift 2 ;;
        --expected-cert) expected_cert="${2:?certificate hash required}"; shift 2 ;;
        --origin-unsigned-sha) origin_unsigned_sha="${2:?unsigned hash required}"; shift 2 ;;
        --live) live=true; shift ;;
        *) printf 'PIXEL_QUALIFICATION=FAIL reason=unknown_argument\n' >&2; exit 2 ;;
    esac
done

if [[ -z "$adb_bin" || ! -x "$adb_bin" ]]; then
    printf 'PIXEL_QUALIFICATION=blocked_external reason=adb_unavailable\n'
    exit 3
fi
if [[ ! "$serial" =~ ^[A-Za-z0-9._:-]+$ ]] || [[ "$($adb_bin -s "$serial" get-state 2>/dev/null || true)" != device ]]; then
    printf 'PIXEL_QUALIFICATION=blocked_external reason=pixel_serial_unavailable\n'
    exit 3
fi

model="$($adb_bin -s "$serial" shell getprop ro.product.model | tr -d '\r')"
readonly model
if [[ "$model" != "Pixel 9 Pro" ]]; then
    printf 'PIXEL_QUALIFICATION=blocked_external reason=wrong_device_model observed_model=%q\n' "$model"
    exit 3
fi
if [[ ! -f "$apk" || ! "$expected_cert" =~ ^[A-Fa-f0-9]{64}$ || ! "$origin_unsigned_sha" =~ ^[a-f0-9]{64}$ ]]; then
    printf 'PIXEL_QUALIFICATION=blocked_external reason=qa_artifact_or_hash_missing\n'
    exit 3
fi
if [[ "$live" == true && -z "${DESKPARA_TEST_API_KEY:-}" ]]; then
    printf 'PIXEL_QUALIFICATION=blocked_external reason=rotated_live_credential_missing\n'
    exit 3
fi

printf 'PIXEL_QUALIFICATION=blocked_external reason=qualification_run_not_recorded model=%q\n' "$model"
exit 3
