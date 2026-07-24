from __future__ import annotations

import hashlib
import json
import tempfile
from pathlib import Path
from typing import ClassVar

from pydantic import BaseModel, ConfigDict

from .media import (
    COMBINED_MEDIA_MAX_BYTES,
    classify_audio,
    classify_image,
    classify_video,
    validate_compact_json,
)
from .models import ContractError, JsonValue
from .vectors import generate_vectors, read_json_object


class FrozenModel(BaseModel):
    model_config: ClassVar[ConfigDict] = ConfigDict(
        strict=True, frozen=True, extra="forbid"
    )


class VectorRow(FrozenModel):
    kind: str
    path: str
    sha256: str
    bytes: int


class SnapshotManifest(FrozenModel):
    turnResponsePath: str
    turnResponseSha256: str
    perceptionResultPath: str
    perceptionResultSha256: str
    turnResponseCanonicalPath: str
    perceptionResultCanonicalPath: str
    semanticHashAlgorithm: str
    mismatchPolicy: str


class ServiceManifest(FrozenModel):
    schemaVersion: int
    canonicalModelBase: str
    derivedModelUrl: str
    configuredDefaultTtsUrl: str
    serialization: str
    provisionalSchemaSnapshot: SnapshotManifest
    vectors: list[VectorRow]


class MediaFixture(FrozenModel):
    path: str
    mediaType: str
    spdx: str
    sha256: str
    bytes: int
    generation: str


class MediaLicense(FrozenModel):
    spdx: str
    file: str


class MediaProvenance(FrozenModel):
    schemaVersion: int
    classification: str
    containsUserContent: bool
    containsProviderContent: bool
    license: MediaLicense
    fixtures: list[MediaFixture]


def sha256_file(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def semantic_value(value: JsonValue) -> JsonValue:
    if isinstance(value, dict):
        ignored = {"$id", "title", "description", "$comment", "examples", "default"}
        return {
            key: semantic_value(child)
            for key, child in value.items()
            if key not in ignored
        }
    if isinstance(value, list):
        return [semantic_value(child) for child in value]
    return value


def semantic_sha256(path: Path) -> str:
    normalized = semantic_value(read_json_object(path))
    encoded = json.dumps(
        normalized,
        ensure_ascii=False,
        sort_keys=True,
        separators=(",", ":"),
    ).encode("utf-8")
    return hashlib.sha256(encoded + b"\n").hexdigest()


def verify_schema_integration(repo_root: Path, manifest: ServiceManifest) -> str:
    vector_root = repo_root / "docs/protocols/service-v1"
    canonical_root = repo_root / "docs/protocols"
    snapshot = manifest.provisionalSchemaSnapshot
    specifications = (
        (
            vector_root / snapshot.turnResponsePath,
            snapshot.turnResponseSha256,
            canonical_root / snapshot.turnResponseCanonicalPath,
        ),
        (
            vector_root / snapshot.perceptionResultPath,
            snapshot.perceptionResultSha256,
            canonical_root / snapshot.perceptionResultCanonicalPath,
        ),
    )
    missing = 0
    for provisional, expected_hash, canonical in specifications:
        if sha256_file(provisional) != expected_hash:
            raise ContractError("provisional schema hash mismatch")
        if not canonical.is_file():
            missing += 1
            continue
        if semantic_sha256(provisional) != semantic_sha256(canonical):
            raise ContractError("canonical schema semantic mismatch")
    if missing == 0:
        return "pass"
    if missing == 2:
        return "deferred"
    raise ContractError("canonical schema set is incomplete")


def compare_generated_vectors(repo_root: Path, vector_root: Path) -> ServiceManifest:
    manifest_path = vector_root / "service-vectors-v1.json"
    manifest = ServiceManifest.model_validate_json(manifest_path.read_bytes())
    with tempfile.TemporaryDirectory(prefix="task3-offline-vectors-") as temporary:
        generated = Path(temporary)
        generate_vectors(repo_root, generated)
        if manifest_path.read_bytes() != (generated / manifest_path.name).read_bytes():
            raise ContractError("generated service manifest mismatch")
        for vector in manifest.vectors:
            checked = vector_root / vector.path
            candidate = generated / vector.path
            if checked.read_bytes() != candidate.read_bytes():
                raise ContractError(f"generated vector mismatch: {vector.path}")
            if (
                checked.stat().st_size != vector.bytes
                or sha256_file(checked) != vector.sha256
            ):
                raise ContractError(f"frozen vector mismatch: {vector.path}")
            if not validate_compact_json(checked):
                raise ContractError(f"noncanonical vector: {vector.path}")
    return manifest


def verify_media(vector_root: Path) -> None:
    media_root = vector_root / "fixtures/media"
    provenance = MediaProvenance.model_validate_json(
        (media_root / "media-provenance-v1.json").read_bytes()
    )
    for fixture in provenance.fixtures:
        path = media_root / fixture.path
        if path.stat().st_size != fixture.bytes or sha256_file(path) != fixture.sha256:
            raise ContractError(f"media fixture mismatch: {fixture.path}")
    audio = media_root / "synthetic-silence.wav"
    image = media_root / "synthetic-image.jpg"
    video = media_root / "synthetic-video.mp4"
    if not classify_audio(audio):
        raise ContractError("audio fixture is unsupported")
    if not classify_image(image):
        raise ContractError("image fixture is unsupported")
    if not classify_video(video, combined=False):
        raise ContractError("standalone video fixture is unsupported")
    if not classify_video(video, combined=True):
        raise ContractError("combined video fixture is unsupported")
    if audio.stat().st_size + video.stat().st_size > COMBINED_MEDIA_MAX_BYTES:
        raise ContractError("combined media fixture is too large")


def verify_contract_inputs(repo_root: Path) -> None:
    vector_root = repo_root / "docs/protocols/service-v1"
    manifest = compare_generated_vectors(repo_root, vector_root)
    _ = verify_schema_integration(repo_root, manifest)
    verify_media(vector_root)
