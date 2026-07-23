#!/usr/bin/env bash
set -euo pipefail

readonly unsigned_apk="${1:?unsigned APK path is required}"
readonly output_dir="${2:?output directory is required}"
readonly sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"

[[ -n "$sdk_root" && -f "$unsigned_apk" ]]
readonly apksigner="$sdk_root/build-tools/36.0.0/apksigner"
[[ -x "$apksigner" ]]

mkdir -p "$output_dir"
readonly preserved_unsigned="$output_dir/app-release-unsigned.apk"
readonly qa_signed="$output_dir/app-release-qa-signed.apk"
readonly qa_keystore="$output_dir/qa-ephemeral.jks"
readonly metadata="$output_dir/qa-candidate.json"
password="$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')"

cp "$unsigned_apk" "$preserved_unsigned"
cp "$unsigned_apk" "$qa_signed"
keytool -genkeypair -noprompt \
    -alias qa-ephemeral \
    -keyalg RSA \
    -keysize 3072 \
    -validity 2 \
    -dname "CN=DeskPara Ephemeral QA" \
    -keystore "$qa_keystore" \
    -storepass "$password" \
    -keypass "$password" >/dev/null 2>&1
"$apksigner" sign \
    --ks "$qa_keystore" \
    --ks-key-alias qa-ephemeral \
    --ks-pass "pass:$password" \
    --key-pass "pass:$password" \
    --out "$qa_signed.signed" \
    "$qa_signed"
mv "$qa_signed.signed" "$qa_signed"
"$apksigner" verify "$qa_signed"

unsigned_sha="$(sha256sum "$preserved_unsigned" | cut -d' ' -f1)"
signed_sha="$(sha256sum "$qa_signed" | cut -d' ' -f1)"
cert_sha="$("$apksigner" verify --print-certs "$qa_signed" | rg 'Signer #1 certificate SHA-256 digest:' | cut -d: -f2- | tr -d ' ')"
jq -n \
    --arg unsignedSha256 "$unsigned_sha" \
    --arg qaSignedSha256 "$signed_sha" \
    --arg qaCertificateSha256 "$cert_sha" \
    '{schemaVersion:1, unsignedSha256:$unsignedSha256, qaSignedSha256:$qaSignedSha256, qaCertificateSha256:$qaCertificateSha256, signingKey:"ephemeral-not-preserved"}' \
    >"$metadata"

rm "$qa_keystore"
unset password
printf 'QA_CANDIDATE=PASS %s\n' "$metadata"
