from __future__ import annotations

import base64
import hashlib
import json
from pathlib import Path
from typing import Final

from pydantic import ConfigDict, TypeAdapter

from .models import JsonValue

MODEL: Final = "qwen3.5-omni-flash"
SUPPORTED_RESPONSE_SCHEMA_KEYWORDS: Final = frozenset(
    {
        "type",
        "properties",
        "required",
        "additionalProperties",
        "enum",
        "anyOf",
        "$ref",
        "$defs",
        "items",
        "prefixItems",
        "minimum",
        "maximum",
        "exclusiveMinimum",
        "exclusiveMaximum",
        "multipleOf",
    }
)
JSON_OBJECT: TypeAdapter[dict[str, JsonValue]] = TypeAdapter(
    dict[str, JsonValue],
    config=ConfigDict(strict=True, allow_inf_nan=False),
)


def compact_json(value: JsonValue) -> bytes:
    return json.dumps(
        value,
        ensure_ascii=False,
        separators=(",", ":"),
    ).encode("utf-8")


def read_json_object(path: Path) -> dict[str, JsonValue]:
    return JSON_OBJECT.validate_json(path.read_bytes())


def sha256_bytes(content: bytes) -> str:
    return hashlib.sha256(content).hexdigest()


def write_vector(path: Path, value: JsonValue) -> None:
    path.parent.mkdir(mode=0o755, parents=True, exist_ok=True)
    _ = path.write_bytes(compact_json(value))


def project_response_schema(schema: dict[str, JsonValue]) -> dict[str, JsonValue]:
    projected: dict[str, JsonValue] = {}
    for keyword, value in schema.items():
        if keyword not in SUPPORTED_RESPONSE_SCHEMA_KEYWORDS:
            continue
        if keyword in {"properties", "$defs"}:
            if not isinstance(value, dict):
                raise ValueError(f"{keyword} must be an object")
            projected[keyword] = {
                name: project_response_schema(child)
                if isinstance(child, dict)
                else child
                for name, child in value.items()
            }
        elif keyword in {"anyOf", "prefixItems"}:
            if not isinstance(value, list):
                raise ValueError(f"{keyword} must be an array")
            projected[keyword] = [
                project_response_schema(child) if isinstance(child, dict) else child
                for child in value
            ]
        elif keyword in {"items", "additionalProperties"} and isinstance(value, dict):
            projected[keyword] = project_response_schema(value)
        else:
            projected[keyword] = value
    return projected


def perception_request(
    media_parts: tuple[str, ...],
    encoded_media: dict[str, str],
) -> dict[str, JsonValue]:
    parts: list[JsonValue] = [
        {"type": "text", "text": "SYNTHETIC_PERCEPTION_TASK_NON_USER_V1"}
    ]
    for media_part in media_parts:
        if media_part == "audio":
            parts.append(
                {
                    "type": "input_audio",
                    "input_audio": {
                        "data": f"data:audio/wav;base64,{encoded_media['audio']}",
                        "format": "wav",
                    },
                }
            )
        elif media_part == "image":
            parts.append(
                {
                    "type": "image_url",
                    "image_url": {
                        "url": f"data:image/jpeg;base64,{encoded_media['image']}",
                        "detail": "low",
                    },
                }
            )
        else:
            parts.append(
                {
                    "type": "video_url",
                    "video_url": {
                        "url": f"data:video/mp4;base64,{encoded_media['video']}"
                    },
                }
            )
    return {
        "model": MODEL,
        "messages": [
            {
                "role": "system",
                "content": "SYNTHETIC_PERCEPTION_SYSTEM_INSTRUCTION_NON_USER_V1",
            },
            {"role": "user", "content": parts},
        ],
        "stream": False,
    }


def generate_vectors(repo_root: Path, output_root: Path) -> None:
    source_root = repo_root / "docs/protocols/service-v1"
    schema_root = source_root / "provisional-schema-snapshot"
    media_root = source_root / "fixtures/media"
    request_root = output_root / "fixtures/requests"
    turn_schema_path = schema_root / "turn-response-v1.schema.json"
    perception_schema_path = schema_root / "perception-result-v1.schema.json"
    turn_schema = read_json_object(turn_schema_path)
    turn_schema = project_response_schema(turn_schema)
    encoded_media = {
        "audio": base64.b64encode(
            (media_root / "synthetic-silence.wav").read_bytes()
        ).decode("ascii"),
        "image": base64.b64encode(
            (media_root / "synthetic-image.jpg").read_bytes()
        ).decode("ascii"),
        "video": base64.b64encode(
            (media_root / "synthetic-video.mp4").read_bytes()
        ).decode("ascii"),
    }
    requests: tuple[tuple[str, str, JsonValue], ...] = (
        (
            "main",
            "main-request.json",
            {
                "model": MODEL,
                "messages": [
                    {
                        "role": "system",
                        "content": "SYNTHETIC_SYSTEM_PROMPT_NON_USER_V1",
                    },
                    {
                        "role": "user",
                        "content": '{"classification":"synthetic_non_user","events":[{"type":"SCREEN_HOLD_COMPLETED"}]}',
                    },
                ],
                "response_format": {
                    "type": "json_schema",
                    "json_schema": {
                        "name": "turn_response",
                        "strict": True,
                        "schema": turn_schema,
                    },
                },
                "stream": False,
            },
        ),
        (
            "perception_audio",
            "perception-audio-request.json",
            perception_request(("audio",), encoded_media),
        ),
        (
            "perception_image",
            "perception-image-request.json",
            perception_request(("image",), encoded_media),
        ),
        (
            "perception_video",
            "perception-video-request.json",
            perception_request(("video",), encoded_media),
        ),
        (
            "perception_audio_video",
            "perception-audio-video-request.json",
            perception_request(("audio", "video"), encoded_media),
        ),
        ("tts", "tts-request.json", {"input": "SYNTHETIC_REPLY_NON_USER_V1"}),
    )
    vector_rows: list[JsonValue] = []
    for kind, filename, request in requests:
        target = request_root / filename
        write_vector(target, request)
        content = target.read_bytes()
        vector_rows.append(
            {
                "kind": kind,
                "path": f"fixtures/requests/{filename}",
                "sha256": sha256_bytes(content),
                "bytes": len(content),
            }
        )
    manifest: JsonValue = {
        "schemaVersion": 1,
        "canonicalModelBase": "https://llm.whitemirrors.ai/v1",
        "derivedModelUrl": "https://llm.whitemirrors.ai/v1/chat/completions",
        "configuredDefaultTtsUrl": "https://deskpara.whitemirrors.ai/api/v1/tts",
        "serialization": "UTF-8 compact JSON with declaration order; no BOM or trailing newline",
        "provisionalSchemaSnapshot": {
            "turnResponsePath": "provisional-schema-snapshot/turn-response-v1.schema.json",
            "turnResponseSha256": sha256_bytes(turn_schema_path.read_bytes()),
            "perceptionResultPath": "provisional-schema-snapshot/perception-result-v1.schema.json",
            "perceptionResultSha256": sha256_bytes(perception_schema_path.read_bytes()),
            "turnResponseCanonicalPath": "turn-response-v1.schema.json",
            "perceptionResultCanonicalPath": "perception-result-v1.schema.json",
            "semanticHashAlgorithm": "SHA-256 over compact sorted JSON after removing annotation-only $id, title, description, $comment, examples, and default fields",
            "mismatchPolicy": "block; reconcile snapshots, regenerate vectors, rerun QA, and reseal evidence",
        },
        "vectors": vector_rows,
    }
    output_root.mkdir(mode=0o755, parents=True, exist_ok=True)
    _ = (output_root / "service-vectors-v1.json").write_text(
        f"{json.dumps(manifest, ensure_ascii=False, indent=2)}\n",
        encoding="utf-8",
    )
