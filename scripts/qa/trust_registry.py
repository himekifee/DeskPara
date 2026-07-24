#!/usr/bin/env python3
"""Enroll and verify release role roots without trusting artifact-supplied keys."""

from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.request


ROOT = Path(__file__).resolve().parents[2]
ROLES = ("assets", "audio", "hotword", "legacy_ears", "direction_hardware", "release")
ROLE_ENV = {
    "assets": "ASSETS",
    "audio": "AUDIO",
    "hotword": "HOTWORD",
    "legacy_ears": "LEGACY_EARS",
    "direction_hardware": "DIRECTION_HARDWARE",
    "release": "RELEASE",
}
SHA256 = re.compile(r"^[a-f0-9]{64}$")


class TrustError(RuntimeError):
    pass


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def exact_object(value: object, keys: set[str], context: str) -> dict[str, object]:
    if not isinstance(value, dict) or set(value) != keys:
        raise TrustError(f"{context} has invalid fields")
    return value


def pinned_tool(tool_id: str) -> dict[str, str]:
    lock = json.loads((ROOT / "tools.lock.json").read_text(encoding="utf-8"))
    matches = [entry for entry in lock["tools"] if entry["id"] == tool_id]
    if len(matches) != 1:
        raise TrustError(f"missing pinned tool: {tool_id}")
    return matches[0]


def ensure_jcs_jar() -> Path:
    override = os.environ.get("DESKPARA_JCS_JAR")
    output = Path(override) if override else ROOT / "build/pinned-tools/jcs.jar"
    expected = pinned_tool("java-json-canonicalization")["sha256"]
    if output.is_file() and sha256(output) == expected:
        return output
    if override:
        raise TrustError("JCS override hash mismatch")
    output.parent.mkdir(parents=True, exist_ok=True)
    temporary = output.with_suffix(".download")
    with urllib.request.urlopen(pinned_tool("java-json-canonicalization")["url"], timeout=30) as response:
        temporary.write_bytes(response.read())
    if sha256(temporary) != expected:
        temporary.unlink(missing_ok=True)
        raise TrustError("downloaded JCS hash mismatch")
    temporary.replace(output)
    return output


def canonicalize(source: Path, output: Path) -> None:
    jar = ensure_jcs_jar()
    classes = ROOT / "build/pinned-tools/jcs-classes"
    marker = classes / "JcsCanonicalize.class"
    java_source = ROOT / "scripts/qa/JcsCanonicalize.java"
    classes.mkdir(parents=True, exist_ok=True)
    if not marker.is_file() or marker.stat().st_mtime_ns < java_source.stat().st_mtime_ns:
        run([required_tool("javac"), "-cp", str(jar), "-d", str(classes), str(java_source)])
    run([
        required_tool("java"),
        "-cp",
        f"{jar}:{classes}",
        "JcsCanonicalize",
        str(source),
        str(output),
    ])


def required_tool(name: str) -> str:
    path = shutil.which(name)
    if not path:
        raise TrustError(f"required tool unavailable: {name}")
    return path


def minisign() -> str:
    binary = os.environ.get("MINISIGN_BIN") or required_tool("minisign")
    version = subprocess.run([binary, "-v"], text=True, capture_output=True, check=False)
    if version.returncode != 0 or version.stdout.strip() != "minisign 0.12":
        raise TrustError("Minisign 0.12 is required")
    return binary


def run(command: list[str]) -> None:
    environment = {
        "LANG": "C",
        "LC_ALL": "C",
        "PATH": os.environ.get("PATH", "/usr/bin:/bin"),
    }
    result = subprocess.run(command, env=environment, text=True, capture_output=True, check=False)
    if result.returncode != 0:
        raise TrustError("trusted subprocess failed")


def parse_authorization(path: Path, role: str, key_hash: str) -> dict[str, str]:
    try:
        value = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, UnicodeError, json.JSONDecodeError) as error:
        raise TrustError("invalid owner authorization") from error
    document = exact_object(value, {"role", "keySha256", "approver", "approvedAt"}, "authorization")
    if document["role"] != role or document["keySha256"] != key_hash or document["approver"] != "Grider":
        raise TrustError("owner authorization does not bind role key")
    approved_at = document["approvedAt"]
    if not isinstance(approved_at, str) or not approved_at.endswith("Z"):
        raise TrustError("owner authorization time is not canonical UTC")
    try:
        dt.datetime.fromisoformat(approved_at.removesuffix("Z") + "+00:00")
    except ValueError as error:
        raise TrustError("owner authorization time is invalid") from error
    return {"approver": "Grider", "approved_at": approved_at}


def public_key(path: Path, expected_hash: str, context: str) -> tuple[str, str]:
    if not SHA256.fullmatch(expected_hash) or not path.is_file() or sha256(path) != expected_hash:
        raise TrustError(f"{context} root hash mismatch")
    try:
        text = path.read_text(encoding="ascii")
    except (OSError, UnicodeError) as error:
        raise TrustError(f"{context} public key is invalid") from error
    lines = text.splitlines()
    if len(lines) != 2 or not lines[0].startswith("untrusted comment: minisign public key ") or len(lines[1]) < 40:
        raise TrustError(f"{context} public key is malformed")
    return expected_hash, text


def sign_json(document: Path, signature: Path, private_key: Path, trusted_comment: str) -> None:
    with tempfile.TemporaryDirectory(prefix="deskpara-jcs-") as temporary:
        canonical = Path(temporary) / "document.jcs"
        canonicalize(document, canonical)
        run([
            minisign(), "-S", "-q", "-s", str(private_key), "-m", str(canonical),
            "-x", str(signature), "-t", trusted_comment,
        ])


def verify_json(document: Path, signature: Path, public_key_path: Path) -> None:
    with tempfile.TemporaryDirectory(prefix="deskpara-jcs-") as temporary:
        canonical = Path(temporary) / "document.jcs"
        canonicalize(document, canonical)
        run([minisign(), "-V", "-q", "-p", str(public_key_path), "-m", str(canonical), "-x", str(signature)])


def enroll(arguments: argparse.Namespace) -> None:
    input_root = Path(arguments.input_root)
    evidence_private = Path(arguments.evidence_private)
    evidence_public = Path(arguments.evidence_public)
    if not evidence_private.is_file() or not evidence_public.is_file():
        raise TrustError("evidence seal keypair is unavailable")

    owner_hash = os.environ.get("DESKPARA_OWNER_ENROLLMENT_ROOT_SHA256", "")
    owner_path = input_root / "owner-enrollment.pub"
    role_environment_present = any(os.environ.get(f"DESKPARA_{name}_ROOT_SHA256") for name in ROLE_ENV.values())
    role_files_present = any((input_root / f"{role}.pub").exists() for role in ROLES)
    if not owner_hash:
        if owner_path.exists() or role_environment_present or role_files_present:
            raise TrustError("partial trust enrollment is forbidden")
        owner_entry = None
        roles: dict[str, object] = {role: None for role in ROLES}
    else:
        owner_sha, owner_text = public_key(owner_path, owner_hash, "owner enrollment")
        if owner_sha == sha256(evidence_public):
            raise TrustError("evidence key cannot authorize release roles")
        owner_entry = {"sha256": owner_sha, "public_key_text": owner_text}
        roles = {}
        for role in ROLES:
            prefix = f"DESKPARA_{ROLE_ENV[role]}_ROOT_SHA256"
            expected = os.environ.get(prefix, "")
            key_path = input_root / f"{role}.pub"
            authorization = input_root / f"{role}-owner-authorization-v1.json"
            signature = authorization.with_suffix(authorization.suffix + ".minisig")
            any_present = expected or key_path.exists() or authorization.exists() or signature.exists()
            if not any_present:
                roles[role] = None
                continue
            if not expected or not key_path.is_file() or not authorization.is_file() or not signature.is_file():
                raise TrustError(f"partial role enrollment: {role}")
            key_sha, key_text = public_key(key_path, expected, role)
            auth_fields = parse_authorization(authorization, role, key_sha)
            verify_json(authorization, signature, owner_path)
            roles[role] = {
                "sha256": key_sha,
                "public_key_text": key_text,
                "authorization_sha256": sha256(authorization),
                **auth_fields,
            }

    document = {
        "schema_version": 1,
        "enrollment_state": "locked",
        "owner_enrollment_root": owner_entry,
        "roles": roles,
    }
    output = Path(arguments.output)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(document, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    validate_registry(document)
    sign_json(output, Path(arguments.signature), evidence_private, "deskpara-role-roots-v1")
    verify_json(output, Path(arguments.signature), evidence_public)
    print("TRUST_ENROLLMENT=PASS state=locked enrolled=" + str(sum(value is not None for value in roles.values())))


def validate_root(value: object, context: str) -> None:
    root = exact_object(value, {"sha256", "public_key_text"}, context)
    if not isinstance(root["sha256"], str) or not SHA256.fullmatch(root["sha256"]):
        raise TrustError(f"{context} hash is invalid")
    text = root["public_key_text"]
    if not isinstance(text, str) or len(text) not in range(80, 257):
        raise TrustError(f"{context} key text is invalid")
    with tempfile.NamedTemporaryFile("w", encoding="ascii") as key_file:
        key_file.write(text)
        key_file.flush()
        if sha256(Path(key_file.name)) != root["sha256"]:
            raise TrustError(f"{context} embedded key hash mismatch")


def validate_registry(document: object) -> None:
    registry = exact_object(
        document,
        {"schema_version", "enrollment_state", "owner_enrollment_root", "roles"},
        "registry",
    )
    if registry["schema_version"] != 1 or registry["enrollment_state"] != "locked":
        raise TrustError("registry version or state is invalid")
    owner = registry["owner_enrollment_root"]
    if owner is not None:
        validate_root(owner, "owner root")
    roles = exact_object(registry["roles"], set(ROLES), "roles")
    for role, value in roles.items():
        if value is None:
            continue
        entry = exact_object(
            value,
            {"sha256", "public_key_text", "authorization_sha256", "approver", "approved_at"},
            f"role {role}",
        )
        validate_root({"sha256": entry["sha256"], "public_key_text": entry["public_key_text"]}, f"role {role}")
        if owner is None or entry["approver"] != "Grider" or not isinstance(entry["approved_at"], str):
            raise TrustError(f"role {role} is not owner authorized")
        if not isinstance(entry["authorization_sha256"], str) or not SHA256.fullmatch(entry["authorization_sha256"]):
            raise TrustError(f"role {role} authorization receipt hash is invalid")


def verify(arguments: argparse.Namespace) -> None:
    registry_path = Path(arguments.registry)
    try:
        document = json.loads(registry_path.read_text(encoding="utf-8"))
    except (OSError, UnicodeError, json.JSONDecodeError) as error:
        raise TrustError("registry JSON is invalid") from error
    validate_registry(document)
    verify_json(registry_path, Path(arguments.signature), Path(arguments.evidence_public))
    roles = document["roles"]
    print("TRUST_REGISTRY=PASS state=locked enrolled=" + str(sum(value is not None for value in roles.values())))


def parser() -> argparse.ArgumentParser:
    result = argparse.ArgumentParser()
    subcommands = result.add_subparsers(dest="command", required=True)
    enroll_parser = subcommands.add_parser("enroll")
    enroll_parser.add_argument("--input-root", default=ROOT / "external-inputs/trust/enrollment")
    enroll_parser.add_argument("--output", default=ROOT / "docs/release/role-roots-v1.json")
    enroll_parser.add_argument("--signature", default=ROOT / "docs/release/role-roots-v1.json.minisig")
    enroll_parser.add_argument("--evidence-private", default=ROOT / "external-inputs/trust/evidence.key")
    enroll_parser.add_argument("--evidence-public", default=ROOT / "external-inputs/trust/evidence.pub")
    verify_parser = subcommands.add_parser("verify")
    verify_parser.add_argument("--registry", default=ROOT / "docs/release/role-roots-v1.json")
    verify_parser.add_argument("--signature", default=ROOT / "docs/release/role-roots-v1.json.minisig")
    verify_parser.add_argument("--evidence-public", default=ROOT / "external-inputs/trust/evidence.pub")
    return result


def main() -> int:
    arguments = parser().parse_args()
    try:
        if arguments.command == "enroll":
            enroll(arguments)
        else:
            verify(arguments)
        return 0
    except TrustError as error:
        print(f"TRUST_REGISTRY=FAIL reason={str(error).replace(' ', '_')}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
