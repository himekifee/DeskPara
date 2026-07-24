#!/usr/bin/env python3
from __future__ import annotations

import hashlib
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile

SCRIPT = Path(__file__).with_name("trust_registry.py")
SPEC = importlib.util.spec_from_file_location("trust_registry", SCRIPT)
assert SPEC is not None and SPEC.loader is not None
trust_registry = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(trust_registry)


def keypair(root: Path, name: str) -> tuple[Path, Path]:
    public = root / f"{name}.pub"
    private = root / f"{name}.key"
    subprocess.run(
        [trust_registry.minisign(), "-G", "-W", "-p", str(public), "-s", str(private)],
        check=True,
        text=True,
        capture_output=True,
    )
    return public, private


def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run_enroll(root: Path, evidence: tuple[Path, Path], environment: dict[str, str]) -> subprocess.CompletedProcess[str]:
    output = root / "registry.json"
    signature = root / "registry.json.minisig"
    command = [
        sys.executable,
        "-I",
        str(SCRIPT),
        "enroll",
        "--input-root",
        str(root / "inputs"),
        "--output",
        str(output),
        "--signature",
        str(signature),
        "--evidence-private",
        str(evidence[1]),
        "--evidence-public",
        str(evidence[0]),
    ]
    clean = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "DESKPARA_JCS_JAR": str(trust_registry.ensure_jcs_jar())}
    clean.update(environment)
    return subprocess.run(command, text=True, capture_output=True, env=clean, check=False)


def valid_authorization(inputs: Path, role: str, role_public: Path, owner_private: Path) -> None:
    authorization = inputs / f"{role}-owner-authorization-v1.json"
    authorization.write_text(
        json.dumps(
            {
                "role": role,
                "keySha256": digest(role_public),
                "approver": "Grider",
                "approvedAt": "2026-07-24T00:00:00Z",
            },
            separators=(",", ":"),
        ),
        encoding="utf-8",
    )
    trust_registry.sign_json(
        authorization,
        authorization.with_suffix(authorization.suffix + ".minisig"),
        owner_private,
        "synthetic-owner-authorization",
    )


def main() -> int:
    with tempfile.TemporaryDirectory(prefix="deskpara-trust-test-") as temporary:
        root = Path(temporary)
        inputs = root / "inputs"
        inputs.mkdir()
        evidence = keypair(root, "evidence")

        empty = run_enroll(root, evidence, {})
        assert empty.returncode == 0, empty.stderr
        assert all(value is None for value in json.loads((root / "registry.json").read_text())["roles"].values())

        owner = keypair(root, "owner")
        assets = keypair(root, "assets")
        (inputs / "owner-enrollment.pub").write_bytes(owner[0].read_bytes())
        (inputs / "assets.pub").write_bytes(assets[0].read_bytes())
        valid_authorization(inputs, "assets", inputs / "assets.pub", owner[1])
        enrolled = run_enroll(
            root,
            evidence,
            {
                "DESKPARA_OWNER_ENROLLMENT_ROOT_SHA256": digest(inputs / "owner-enrollment.pub"),
                "DESKPARA_ASSETS_ROOT_SHA256": digest(inputs / "assets.pub"),
            },
        )
        assert enrolled.returncode == 0, enrolled.stderr
        registry = json.loads((root / "registry.json").read_text())
        assert registry["roles"]["assets"]["approver"] == "Grider"
        assert registry["roles"]["audio"] is None

        (inputs / "owner-enrollment.pub").write_bytes(evidence[0].read_bytes())
        evidence_only = run_enroll(
            root,
            evidence,
            {"DESKPARA_OWNER_ENROLLMENT_ROOT_SHA256": digest(inputs / "owner-enrollment.pub")},
        )
        assert evidence_only.returncode != 0
        assert "evidence_key_cannot_authorize" in evidence_only.stderr

        (inputs / "owner-enrollment.pub").write_bytes(owner[0].read_bytes())
        authorization = inputs / "assets-owner-authorization-v1.json"
        document = json.loads(authorization.read_text())
        document["role"] = "audio"
        authorization.write_text(json.dumps(document, separators=(",", ":")), encoding="utf-8")
        wrong_role = run_enroll(
            root,
            evidence,
            {
                "DESKPARA_OWNER_ENROLLMENT_ROOT_SHA256": digest(inputs / "owner-enrollment.pub"),
                "DESKPARA_ASSETS_ROOT_SHA256": digest(inputs / "assets.pub"),
            },
        )
        assert wrong_role.returncode != 0
        assert "does_not_bind_role_key" in wrong_role.stderr

    print("TRUST_REGISTRY_TEST=PASS")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
