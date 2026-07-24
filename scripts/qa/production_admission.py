#!/usr/bin/env python3
"""Fail-closed admission for signed production character and fallback audio packs."""

from __future__ import annotations

import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import wave


ROOT = Path(__file__).resolve().parents[2]
TRUST_SCRIPT = Path(__file__).with_name("trust_registry.py")
TRUST_SPEC = importlib.util.spec_from_file_location("trust_registry", TRUST_SCRIPT)
assert TRUST_SPEC is not None and TRUST_SPEC.loader is not None
trust_registry = importlib.util.module_from_spec(TRUST_SPEC)
TRUST_SPEC.loader.exec_module(trust_registry)

REGISTRY = ROOT / "docs/release/role-roots-v1.json"
REGISTRY_SIGNATURE = ROOT / "docs/release/role-roots-v1.json.minisig"
EVIDENCE_PUBLIC = ROOT / "external-inputs/trust/evidence.pub"
PLACEHOLDER_MANIFEST = ROOT / "feature/stage/src/main/assets/character/placeholder_v1/manifest.json"
FACE_MASK = ROOT / "feature/stage/src/test/resources/visual/face_mask_v1.png"
ALLOWED_LICENSES = {"CC0-1.0", "CC-BY-4.0", "LicenseRef-DeskPara-Commissioned"}
SAFE_PATH = re.compile(r"^[a-z0-9_]+(?:/[a-z0-9_.-]+)+$")
SHA256 = re.compile(r"^[a-f0-9]{64}$")
MAX_SOURCE_BYTES = 60 * 1024 * 1024
MAX_DECODED_ACTIVE_BYTES = 96 * 1024 * 1024
MAX_AUDIO_BYTES = 12 * 1024 * 1024


class AdmissionError(RuntimeError):
    pass


def strict_object(pairs: list[tuple[str, object]]) -> dict[str, object]:
    result: dict[str, object] = {}
    for key, value in pairs:
        if key in result:
            raise AdmissionError("duplicate JSON key")
        result[key] = value
    return result


def load_json(path: Path) -> object:
    try:
        return json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=strict_object)
    except (OSError, UnicodeError, json.JSONDecodeError) as error:
        raise AdmissionError("invalid JSON") from error


def exact(value: object, keys: set[str], context: str) -> dict[str, object]:
    if not isinstance(value, dict) or set(value) != keys:
        raise AdmissionError(f"{context} fields are invalid")
    return value


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def require_canonical_json(path: Path) -> None:
    with tempfile.TemporaryDirectory(prefix="deskpara-admission-jcs-") as temporary:
        canonical = Path(temporary) / "canonical.json"
        trust_registry.canonicalize(path, canonical)
        if path.read_bytes() != canonical.read_bytes():
            raise AdmissionError("manifest is not canonical JCS")


def load_role(registry_path: Path, signature: Path, evidence_public: Path, role: str) -> dict[str, object] | None:
    trust_registry.verify_json(registry_path, signature, evidence_public)
    document = load_json(registry_path)
    trust_registry.validate_registry(document)
    assert isinstance(document, dict)
    roles = document["roles"]
    assert isinstance(roles, dict)
    value = roles[role]
    return value if isinstance(value, dict) else None


def public_key_file(role: dict[str, object], temporary: Path) -> Path:
    key = temporary / "role.pub"
    text = role.get("public_key_text")
    expected = role.get("sha256")
    if not isinstance(text, str) or not isinstance(expected, str):
        raise AdmissionError("registry role key is malformed")
    key.write_text(text, encoding="ascii")
    if sha256(key) != expected:
        raise AdmissionError("registry role key hash mismatch")
    return key


def validate_manifest_files(root: Path, document: dict[str, object], manifest_names: set[str]) -> dict[str, Path]:
    files = document.get("files")
    if not isinstance(files, list) or not files:
        raise AdmissionError("manifest has no files")
    admitted: dict[str, Path] = {}
    previous = ""
    for raw in files:
        entry = exact(raw, {"path", "sha256", "size_bytes"}, "file")
        path = entry["path"]
        expected_hash = entry["sha256"]
        size = entry["size_bytes"]
        if not isinstance(path, str) or not SAFE_PATH.fullmatch(path) or path <= previous or path in admitted:
            raise AdmissionError("file path is unsafe or unsorted")
        if not isinstance(expected_hash, str) or not SHA256.fullmatch(expected_hash):
            raise AdmissionError("file hash is invalid")
        if not isinstance(size, int) or isinstance(size, bool) or size < 1:
            raise AdmissionError("file size is invalid")
        candidate = root / path
        if candidate.is_symlink() or not candidate.is_file() or not candidate.resolve().is_relative_to(root.resolve()):
            raise AdmissionError("manifest file is missing or escapes input root")
        if candidate.stat().st_size != size or sha256(candidate) != expected_hash:
            raise AdmissionError("manifest file bytes do not match")
        admitted[path] = candidate
        previous = path
    actual = {
        path.relative_to(root).as_posix()
        for path in root.rglob("*")
        if path.is_file() and path.relative_to(root).as_posix() not in manifest_names
    }
    if actual != set(admitted):
        raise AdmissionError("candidate contains missing or unreferenced files")
    return admitted


def validate_provenance(value: object) -> None:
    provenance = exact(
        value,
        {"license_id", "rights_holder", "approved_by", "content_classification"},
        "provenance",
    )
    if provenance["license_id"] not in ALLOWED_LICENSES or provenance["approved_by"] != "Grider":
        raise AdmissionError("provenance is not approved")
    if provenance["content_classification"] != "licensed_non_user":
        raise AdmissionError("content classification is invalid")
    rights_holder = provenance["rights_holder"]
    if not isinstance(rights_holder, str) or not re.fullmatch(r"[A-Za-z0-9 ._-]{2,120}", rights_holder):
        raise AdmissionError("rights holder is invalid")


def identify_png(path: Path) -> tuple[int, int, str]:
    identify = shutil.which("identify")
    if not identify:
        raise AdmissionError("ImageMagick identify is unavailable")
    result = subprocess.run(
        [identify, "-quiet", "-format", "%m\t%z\t%[channels]\t%[colorspace]\t%w\t%h", str(path)],
        text=True,
        capture_output=True,
        check=False,
        env={"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "LANG": "C", "LC_ALL": "C"},
    )
    if result.returncode != 0:
        raise AdmissionError("PNG identification failed")
    fields = result.stdout.split("\t")
    if len(fields) != 6 or fields[0] != "PNG" or fields[1] != "8" or fields[3].lower() != "srgb":
        raise AdmissionError("PNG must be 8-bit sRGB")
    if "a" not in fields[2].lower() and "/background/" not in f"/{path.as_posix()}":
        raise AdmissionError("dynamic PNG is missing alpha")
    return int(fields[4]), int(fields[5]), fields[2].lower()


def validate_character_manifest(path: Path, admitted: dict[str, Path]) -> tuple[dict[str, object], dict[str, tuple[int, int]]]:
    document = load_json(path)
    reference = load_json(PLACEHOLDER_MANIFEST)
    manifest = exact(document, {"version", "canvas", "layers", "recipes", "static_fallback"}, "character manifest")
    expected = exact(reference, {"version", "canvas", "layers", "recipes", "static_fallback"}, "reference manifest")
    if manifest["version"] != 1 or manifest["canvas"] != {"width": 2856, "height": 1280, "fps": 12}:
        raise AdmissionError("character canvas is invalid")
    if manifest["static_fallback"] != "idle" or set(manifest["recipes"]) != set(expected["recipes"]):
        raise AdmissionError("character recipe set is incomplete")
    layers = manifest["layers"]
    expected_layers = expected["layers"]
    if not isinstance(layers, list) or not isinstance(expected_layers, list) or len(layers) != len(expected_layers):
        raise AdmissionError("character layer set is incomplete")
    dimensions: dict[str, tuple[int, int]] = {}
    referenced: set[str] = set()
    for layer, reference_layer in zip(layers, expected_layers, strict=True):
        current = exact(layer, {"id", "z", "origin", "size", "pivot", "default", "sequences"}, "layer")
        baseline = exact(reference_layer, {"id", "z", "origin", "size", "pivot", "default", "sequences"}, "reference layer")
        for fixed in ("id", "z", "origin", "size", "pivot"):
            if current[fixed] != baseline[fixed]:
                raise AdmissionError("layer geometry or order drift")
        if set(current["sequences"]) != set(baseline["sequences"]):
            raise AdmissionError("layer sequence matrix is incomplete")
        size = current["size"]
        assert isinstance(size, dict)
        width, height = size["width"], size["height"]
        if not isinstance(width, int) or not isinstance(height, int):
            raise AdmissionError("layer dimensions are invalid")
        sequences = current["sequences"]
        assert isinstance(sequences, dict)
        for sequence in sequences.values():
            item = exact(sequence, {"frames", "durations_ms", "loop"}, "sequence")
            frames = item["frames"]
            durations = item["durations_ms"]
            if not isinstance(frames, list) or not frames or not isinstance(durations, list) or len(frames) != len(durations):
                raise AdmissionError("sequence frames are invalid")
            for frame in frames:
                if not isinstance(frame, str) or not re.fullmatch(r"[a-z][a-z0-9_]*/[a-z][a-z0-9_]*__[a-z0-9_]+__[0-9]{3}\.png", frame):
                    raise AdmissionError("frame name is invalid")
                referenced.add("character/" + frame)
                dimensions["character/" + frame] = (width, height)
            if any(not isinstance(value, int) or isinstance(value, bool) or value not in range(40, 10_001) for value in durations):
                raise AdmissionError("frame duration is invalid")
        if current["default"] not in referenced and "character/" + str(current["default"]) not in referenced:
            raise AdmissionError("default frame is not referenced")
    if set(manifest["recipes"]) != set(expected["recipes"]):
        raise AdmissionError("recipe set drift")
    layer_ids = {layer["id"] for layer in layers}
    for recipe_name, recipe in manifest["recipes"].items():
        item = exact(recipe, {"layers"}, "recipe")
        selections = item["layers"]
        if not isinstance(selections, dict) or set(selections) != layer_ids:
            raise AdmissionError("recipe layer mapping is incomplete")
        for layer in layers:
            if selections[layer["id"]] not in layer["sequences"]:
                raise AdmissionError("recipe selects unknown sequence")
    if set(admitted) - {"character/manifest.json"} != referenced:
        raise AdmissionError("runtime manifest and admitted PNG set differ")
    return manifest, dimensions


def validate_transparent_seams(root: Path, manifest: dict[str, object]) -> None:
    convert = shutil.which("convert")
    if not convert or not FACE_MASK.is_file():
        raise AdmissionError("visual seam tool or mask is unavailable")
    command = [convert, "-size", "2856x1280", "xc:none"]
    layers = manifest["layers"]
    assert isinstance(layers, list)
    for layer in layers:
        default = layer["default"]
        origin = layer["origin"]
        command.extend([
            str(root / "character" / default),
            "-geometry",
            f"+{origin['x']}+{origin['y']}",
            "-composite",
        ])
    with tempfile.TemporaryDirectory(prefix="deskpara-seam-") as temporary:
        composite = Path(temporary) / "composite.png"
        command.append(str(composite))
        environment = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "LANG": "C", "LC_ALL": "C"}
        rendered = subprocess.run(command, env=environment, text=True, capture_output=True, check=False)
        if rendered.returncode != 0:
            raise AdmissionError("character composite failed")
        alpha = subprocess.run(
            [
                convert,
                str(composite),
                "-crop",
                "1000x900+928+180",
                "+repage",
                "-alpha",
                "extract",
                str(FACE_MASK),
                "-alpha",
                "extract",
                "-compose",
                "Multiply",
                "-composite",
                "-format",
                "%[fx:mean]",
                "info:",
            ],
            env=environment,
            text=True,
            capture_output=True,
            check=False,
        )
        mask = subprocess.run(
            [convert, str(FACE_MASK), "-alpha", "extract", "-format", "%[fx:mean]", "info:"],
            env=environment,
            text=True,
            capture_output=True,
            check=False,
        )
        if alpha.returncode != 0 or mask.returncode != 0:
            raise AdmissionError("character seam measurement failed")
        coverage = float(alpha.stdout) / float(mask.stdout)
        if coverage < 0.999:
            raise AdmissionError("transparent seam detected in face mask")


def validate_assets(root: Path, document: dict[str, object], admitted: dict[str, Path]) -> None:
    if document["classification"] != "production_character_non_user" or document["runtime_manifest"] != "character/manifest.json":
        raise AdmissionError("asset classification is invalid")
    validate_provenance(document["provenance"])
    if sum(path.stat().st_size for path in admitted.values()) > MAX_SOURCE_BYTES:
        raise AdmissionError("production asset source budget exceeded")
    manifest, dimensions = validate_character_manifest(admitted["character/manifest.json"], admitted)
    for path, expected in dimensions.items():
        width, height, _ = identify_png(admitted[path])
        if (width, height) != expected:
            raise AdmissionError("PNG dimensions do not match layer bounds")
    layers = manifest["layers"]
    assert isinstance(layers, list)
    active_bytes = sum(layer["size"]["width"] * layer["size"]["height"] * 4 for layer in layers)
    if active_bytes > MAX_DECODED_ACTIVE_BYTES:
        raise AdmissionError("decoded active-layer budget exceeded")
    validate_transparent_seams(root, manifest)


def wav_metadata(path: Path) -> tuple[int, int, int, int]:
    try:
        with wave.open(str(path), "rb") as source:
            return source.getnchannels(), source.getframerate(), source.getsampwidth(), source.getnframes()
    except (wave.Error, EOFError, OSError) as error:
        raise AdmissionError("fallback audio is not PCM WAV") from error


def validate_audio(document: dict[str, object], admitted: dict[str, Path]) -> None:
    if document["classification"] != "production_fallback_audio_non_user":
        raise AdmissionError("audio classification is invalid")
    validate_provenance(document["provenance"])
    approval = exact(
        document["voice_approval"],
        {"voice_id", "system_tts", "consent_record_sha256"},
        "voice approval",
    )
    if approval["voice_id"] != "deskpara_catgirl" or approval["system_tts"] is not False:
        raise AdmissionError("fallback voice is unapproved or system TTS")
    consent = approval["consent_record_sha256"]
    if not isinstance(consent, str) or not SHA256.fullmatch(consent):
        raise AdmissionError("voice consent record hash is invalid")
    expected_paths = {"demo/production/opening.wav", "demo/production/fallback.wav"}
    if set(admitted) != expected_paths or sum(path.stat().st_size for path in admitted.values()) > MAX_AUDIO_BYTES:
        raise AdmissionError("fallback audio set or budget is invalid")
    for path in admitted.values():
        channels, rate, width, frames = wav_metadata(path)
        duration = frames / rate if rate else 0
        if channels != 1 or rate != 16_000 or width != 2 or not 0.2 <= duration <= 15:
            raise AdmissionError("fallback WAV format or duration is invalid")


def clean_output(output: Path) -> None:
    resolved = output.resolve()
    generated = (ROOT / "build/generated").resolve()
    temporary = Path(tempfile.gettempdir()).resolve()
    if output.is_symlink() or not (resolved.is_relative_to(generated) or (resolved.is_relative_to(temporary) and "deskpara-admission-test-" in str(resolved))):
        raise AdmissionError("unsafe generated output path")
    if output.exists():
        for child in output.iterdir():
            if child.is_dir() and not child.is_symlink():
                shutil.rmtree(child)
            else:
                child.unlink()
    output.mkdir(parents=True, exist_ok=True)


def copy_admitted(kind: str, root: Path, output: Path, admitted: dict[str, Path]) -> None:
    for relative, source in admitted.items():
        target_relative = relative
        if kind == "assets":
            target_relative = "character/production_v1/" + relative.removeprefix("character/")
        target = output / target_relative
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source, target)


def execute(arguments: argparse.Namespace) -> int:
    required = arguments.required == "true"
    root = Path(arguments.input_root) if arguments.input_root else None
    output = Path(arguments.output_root)
    clean_output(output)
    if root is None or not root.is_dir():
        if required:
            raise AdmissionError(f"required production {arguments.kind} input is missing")
        print(json.dumps({"gate": f"production-{arguments.kind}", "status": "blocked_external", "reason": "input_missing"}, separators=(",", ":")))
        return 0
    role = load_role(Path(arguments.registry), Path(arguments.registry_signature), Path(arguments.evidence_public), arguments.kind)
    if role is None:
        raise AdmissionError(f"{arguments.kind} role is locked null")
    manifest_name = f"production-{arguments.kind}-v1.json"
    manifest = root / manifest_name
    signature = root / f"{manifest_name}.minisig"
    if not manifest.is_file() or not signature.is_file():
        raise AdmissionError("signed admission manifest is missing")
    require_canonical_json(manifest)
    document = load_json(manifest)
    common = {"schema_version", "classification", "provenance", "files"}
    expected_fields = common | ({"runtime_manifest"} if arguments.kind == "assets" else {"voice_approval"})
    document = exact(document, expected_fields, "admission manifest")
    if document["schema_version"] != 1:
        raise AdmissionError("admission manifest version is invalid")
    with tempfile.TemporaryDirectory(prefix="deskpara-role-key-") as temporary:
        trust_registry.verify_json(manifest, signature, public_key_file(role, Path(temporary)))
    admitted = validate_manifest_files(root, document, {manifest_name, f"{manifest_name}.minisig"})
    if arguments.kind == "assets":
        validate_assets(root, document, admitted)
    else:
        validate_audio(document, admitted)
    copy_admitted(arguments.kind, root, output, admitted)
    print(json.dumps({"gate": f"production-{arguments.kind}", "status": "pass", "files": len(admitted)}, separators=(",", ":")))
    return 0


def parser() -> argparse.ArgumentParser:
    result = argparse.ArgumentParser()
    result.add_argument("kind", choices=("assets", "audio"))
    result.add_argument("--input-root", default="")
    result.add_argument("--output-root", required=True)
    result.add_argument("--required", choices=("true", "false"), default="false")
    result.add_argument("--registry", default=REGISTRY)
    result.add_argument("--registry-signature", default=REGISTRY_SIGNATURE)
    result.add_argument("--evidence-public", default=EVIDENCE_PUBLIC)
    return result


def main() -> int:
    try:
        return execute(parser().parse_args())
    except (AdmissionError, trust_registry.TrustError) as error:
        print(f"PRODUCTION_ADMISSION=FAIL reason={str(error).replace(' ', '_')}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
