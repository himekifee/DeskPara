#!/usr/bin/env bash
set -euo pipefail

readonly mode="${1:?mode is required}"
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly ROOT_DIR
readonly EVIDENCE_FILE="${EVIDENCE_FILE:-$ROOT_DIR/.omo/evidence/task-1-ai-water-bar-android.json}"
readonly VALIDATOR="$ROOT_DIR/scripts/qa/evidence-validator.jq"
readonly TOOL_DIR="$ROOT_DIR/build/pinned-tools"
readonly PRIVATE_KEY="$ROOT_DIR/external-inputs/trust/evidence.key"
readonly PUBLIC_KEY="$ROOT_DIR/external-inputs/trust/evidence.pub"

validate() {
  jq -e -f "$VALIDATOR" "$EVIDENCE_FILE" >/dev/null
  printf 'EVIDENCE_SCHEMA=PASS %s\n' "$EVIDENCE_FILE"
}

fetch_tool() {
  local tool_id="$1"
  local output="$2"
  local url expected actual
  url="$(jq -er --arg id "$tool_id" '.tools[] | select(.id == $id) | .url' "$ROOT_DIR/tools.lock.json")"
  expected="$(jq -er --arg id "$tool_id" '.tools[] | select(.id == $id) | .sha256' "$ROOT_DIR/tools.lock.json")"
  curl --fail --location --silent --show-error "$url" --output "$output"
  actual="$(sha256sum "$output" | cut -d' ' -f1)"
  [[ "$actual" == "$expected" ]]
}

seal() {
  local source_revision tested_tree trusted_comment
  validate
  [[ -f "$PRIVATE_KEY" && -f "$PUBLIC_KEY" ]]
  source_revision="$(jq -er '.sourceRevision' "$EVIDENCE_FILE")"
  tested_tree="$(jq -er '.testedTree' "$EVIDENCE_FILE")"
  trusted_comment="commit=$source_revision tree=$tested_tree"
  rm -rf "$TOOL_DIR/minisign" "$TOOL_DIR/jcs-classes"
  mkdir -p "$TOOL_DIR/minisign" "$TOOL_DIR/jcs-classes"
  fetch_tool "minisign" "$TOOL_DIR/minisign.tar.gz"
  fetch_tool "java-json-canonicalization" "$TOOL_DIR/jcs.jar"
  tar -xzf "$TOOL_DIR/minisign.tar.gz" -C "$TOOL_DIR/minisign"
  javac -cp "$TOOL_DIR/jcs.jar" -d "$TOOL_DIR/jcs-classes" "$ROOT_DIR/scripts/qa/JcsCanonicalize.java"
  canonical_file="$EVIDENCE_FILE.jcs"
  signature_file="$EVIDENCE_FILE.minisig"
  java -cp "$TOOL_DIR/jcs.jar:$TOOL_DIR/jcs-classes" JcsCanonicalize "$EVIDENCE_FILE" "$canonical_file"
  minisign_bin="$TOOL_DIR/minisign/minisign-linux/x86_64/minisign"
  "$minisign_bin" -S -s "$PRIVATE_KEY" -m "$canonical_file" -x "$signature_file" -t "$trusted_comment" -q
  "$minisign_bin" -Vm "$canonical_file" -x "$signature_file" -p "$PUBLIC_KEY" -q
  printf 'EVIDENCE_SIGNATURE=PASS %s\n' "$signature_file"
}

case "$mode" in
    validate) validate ;;
    seal) seal ;;
    *)
        printf 'unknown evidence mode: %s\n' "$mode" >&2
        exit 2
        ;;
esac
