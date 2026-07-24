#!/usr/bin/env python3
from __future__ import annotations

import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile


SCRIPT = Path(__file__).with_name("production_admission.py")
SPEC = importlib.util.spec_from_file_location("production_admission", SCRIPT)
assert SPEC is not None and SPEC.loader is not None
admission = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(admission)
trust = admission.trust_registry


def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def keypair(root: Path, name: str) -> tuple[Path, Path]:
    public = root / f"{name}.pub"
    private = root / f"{name}.key"
    subprocess.run(
        [trust.minisign(), "-G", "-W", "-p", str(public), "-s", str(private)],
        check=True,
        text=True,
        capture_output=True,
    )
    return public, private


def root_entry(public: Path) -> dict[str, str]:
    return {"sha256": digest(public), "public_key_text": public.read_text(encoding="ascii")}


def role_entry(public: Path) -> dict[str, str]:
    return {
        **root_entry(public),
        "authorization_sha256": "0" * 64,
        "approver": "Grider",
        "approved_at": "2026-07-24T00:00:00Z",
    }


def canonical_document(path: Path, document: object) -> None:
    source = path.with_suffix(path.suffix + ".source")
    source.write_text(json.dumps(document, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    trust.canonicalize(source, path)
    source.unlink()


def file_entries(root: Path, paths: list[str]) -> list[dict[str, object]]:
    return [
        {"path": relative, "sha256": digest(root / relative), "size_bytes": (root / relative).stat().st_size}
        for relative in sorted(paths)
    ]


def provenance() -> dict[str, str]:
    return {
        "license_id": "LicenseRef-DeskPara-Commissioned",
        "rights_holder": "DeskPara Synthetic Test",
        "approved_by": "Grider",
        "content_classification": "licensed_non_user",
    }


def asset_package(root: Path, signing_key: Path) -> Path:
    package = root / "assets-pack"
    source = admission.ROOT / "feature/stage/src/main/assets/character/placeholder_v1"
    shutil.copytree(source, package / "character")
    paths = [path.relative_to(package).as_posix() for path in (package / "character").rglob("*") if path.is_file()]
    document = {
        "schema_version": 1,
        "classification": "production_character_non_user",
        "provenance": provenance(),
        "runtime_manifest": "character/manifest.json",
        "files": file_entries(package, paths),
    }
    manifest = package / "production-assets-v1.json"
    canonical_document(manifest, document)
    trust.sign_json(manifest, manifest.with_suffix(manifest.suffix + ".minisig"), signing_key, "synthetic-assets")
    return package


def audio_package(root: Path, signing_key: Path) -> Path:
    package = root / "audio-pack"
    destination = package / "demo/production"
    destination.mkdir(parents=True)
    source = admission.ROOT / "app/src/main/assets/demo"
    shutil.copyfile(source / "opening-placeholder.wav", destination / "opening.wav")
    shutil.copyfile(source / "fallback-placeholder.wav", destination / "fallback.wav")
    paths = ["demo/production/fallback.wav", "demo/production/opening.wav"]
    document = {
        "schema_version": 1,
        "classification": "production_fallback_audio_non_user",
        "provenance": provenance(),
        "voice_approval": {
            "voice_id": "deskpara_catgirl",
            "system_tts": False,
            "consent_record_sha256": "1" * 64,
        },
        "files": file_entries(package, paths),
    }
    manifest = package / "production-audio-v1.json"
    canonical_document(manifest, document)
    trust.sign_json(manifest, manifest.with_suffix(manifest.suffix + ".minisig"), signing_key, "synthetic-audio")
    return package


def invoke(
    kind: str,
    input_root: Path | None,
    output: Path,
    registry: Path,
    registry_signature: Path,
    evidence_public: Path,
    required: bool = False,
) -> subprocess.CompletedProcess[str]:
    command = [
        sys.executable,
        "-I",
        str(SCRIPT),
        kind,
        "--output-root",
        str(output),
        "--required",
        str(required).lower(),
        "--registry",
        str(registry),
        "--registry-signature",
        str(registry_signature),
        "--evidence-public",
        str(evidence_public),
    ]
    if input_root:
        command.extend(["--input-root", str(input_root)])
    environment = {
        "PATH": os.environ.get("PATH", "/usr/bin:/bin"),
        "DESKPARA_JCS_JAR": str(trust.ensure_jcs_jar()),
    }
    return subprocess.run(command, text=True, capture_output=True, env=environment, check=False)


def main() -> int:
    with tempfile.TemporaryDirectory(prefix="deskpara-admission-test-") as temporary:
        root = Path(temporary)
        evidence = keypair(root, "evidence")
        owner = keypair(root, "owner")
        assets = keypair(root, "assets")
        audio = keypair(root, "audio")
        registry = root / "role-roots-v1.json"
        registry_signature = registry.with_suffix(registry.suffix + ".minisig")
        registry_document = {
            "schema_version": 1,
            "enrollment_state": "locked",
            "owner_enrollment_root": root_entry(owner[0]),
            "roles": {
                "assets": role_entry(assets[0]),
                "audio": role_entry(audio[0]),
                "hotword": None,
                "legacy_ears": None,
                "direction_hardware": None,
                "release": None,
            },
        }
        registry.write_text(json.dumps(registry_document, indent=2) + "\n", encoding="utf-8")
        trust.sign_json(registry, registry_signature, evidence[1], "synthetic-registry")

        optional = invoke("assets", None, root / "output-optional", registry, registry_signature, evidence[0])
        assert optional.returncode == 0 and '"status":"blocked_external"' in optional.stdout
        required = invoke("assets", None, root / "output-required", registry, registry_signature, evidence[0], True)
        assert required.returncode != 0 and "input_is_missing" in required.stderr

        assets_pack = asset_package(root, assets[1])
        audio_pack = audio_package(root, audio[1])
        accepted_assets = invoke("assets", assets_pack, root / "output-assets", registry, registry_signature, evidence[0])
        assert accepted_assets.returncode == 0, accepted_assets.stderr
        assert (root / "output-assets/character/production_v1/manifest.json").is_file()
        accepted_audio = invoke("audio", audio_pack, root / "output-audio", registry, registry_signature, evidence[0])
        assert accepted_audio.returncode == 0, accepted_audio.stderr
        assert (root / "output-audio/demo/production/fallback.wav").is_file()

        manifest = assets_pack / "production-assets-v1.json"
        manifest.write_bytes(manifest.read_bytes() + b"\n")
        noncanonical = invoke("assets", assets_pack, root / "output-noncanonical", registry, registry_signature, evidence[0])
        assert noncanonical.returncode != 0 and "not_canonical_JCS" in noncanonical.stderr

        audio_manifest = audio_pack / "production-audio-v1.json"
        audio_document = json.loads(audio_manifest.read_text())
        audio_document["voice_approval"]["system_tts"] = True
        canonical_document(audio_manifest, audio_document)
        trust.sign_json(
            audio_manifest,
            audio_manifest.with_suffix(audio_manifest.suffix + ".minisig"),
            audio[1],
            "synthetic-audio",
        )
        system_voice = invoke("audio", audio_pack, root / "output-system", registry, registry_signature, evidence[0])
        assert system_voice.returncode != 0 and "system_TTS" in system_voice.stderr

        rogue = audio_pack / "unreferenced.wav"
        rogue.write_bytes((audio_pack / "demo/production/fallback.wav").read_bytes())
        unreferenced = invoke("audio", audio_pack, root / "output-unreferenced", registry, registry_signature, evidence[0])
        assert unreferenced.returncode != 0 and "unreferenced_files" in unreferenced.stderr

    print("PRODUCTION_ADMISSION_TEST=PASS")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
