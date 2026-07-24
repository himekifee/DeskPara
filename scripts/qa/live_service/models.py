from __future__ import annotations

from dataclasses import dataclass
from enum import StrEnum
from pathlib import Path
from typing import override

type JsonValue = (
    None | bool | int | float | str | list[JsonValue] | dict[str, JsonValue]
)


class ResultKind(StrEnum):
    TURN = "turn"
    PERCEPTION = "perception"
    WAV = "wav"


class Classification(StrEnum):
    PASS = "pass"
    TIMEOUT = "timeout"
    RESPONSE_TOO_LARGE = "response_too_large"
    TRANSPORT_AMBIGUOUS = "transport_ambiguous"
    UNAUTHORIZED = "unauthorized"
    RATE_LIMITED = "rate_limited"
    SERVER_ERROR = "server_error"
    CROSS_ORIGIN_REDIRECT = "cross_origin_redirect"
    REDIRECT_REJECTED = "redirect_rejected"
    HTTP_STATUS = "http_status"
    WRONG_MIME = "wrong_mime"
    MALFORMED_JSON = "malformed_json"
    SCHEMA_INVALID = "schema_invalid"
    EMPTY_WAV = "empty_wav"
    MALFORMED_WAV = "malformed_wav"


@dataclass(frozen=True, slots=True)
class ProbeSpec:
    kind: str
    filename: str
    accept: str
    result_kind: ResultKind


@dataclass(frozen=True, slots=True)
class ProbeResult:
    kind: str
    classification: Classification
    requests: int
    elapsed_ms: int


@dataclass(frozen=True, slots=True)
class HttpRequest:
    url: str
    body: bytes
    accept: str
    credential: str
    request_id: str
    idempotency: bool
    timeout_seconds: float


@dataclass(frozen=True, slots=True)
class HttpResponse:
    status: int
    headers: tuple[tuple[str, str], ...]
    body: bytes


@dataclass(frozen=True, slots=True)
class ProbeInput:
    spec: ProbeSpec
    url: str
    body: bytes
    credential: str
    deadline_ms: int
    idempotency_verified: bool


@dataclass(frozen=True, slots=True)
class ServiceConfig:
    repo_root: Path
    vector_root: Path
    status_file: Path
    model_url: str
    tts_url: str
    model_credential: str
    tts_credential: str
    loopback: bool
    deadline_model_ms: int
    deadline_tts_ms: int
    only_vector: str | None
    expected_classification: str | None
    idempotency_verified: bool


@dataclass(frozen=True, slots=True)
class ContractError(Exception):
    reason: str

    @override
    def __str__(self) -> str:
        return self.reason


@dataclass(frozen=True, slots=True)
class Cancelled(Exception):
    network_requests: int

    @override
    def __str__(self) -> str:
        return f"cancelled after {self.network_requests} network requests"


class HttpTimeout(Exception):
    pass


class ResponseTooLarge(Exception):
    pass


class TransportFailure(Exception):
    pass


PROBE_SPECS = (
    ProbeSpec("main", "main-request.json", "application/json", ResultKind.TURN),
    ProbeSpec(
        "perception_audio",
        "perception-audio-request.json",
        "application/json",
        ResultKind.PERCEPTION,
    ),
    ProbeSpec(
        "perception_image",
        "perception-image-request.json",
        "application/json",
        ResultKind.PERCEPTION,
    ),
    ProbeSpec(
        "perception_video",
        "perception-video-request.json",
        "application/json",
        ResultKind.PERCEPTION,
    ),
    ProbeSpec(
        "perception_audio_video",
        "perception-audio-video-request.json",
        "application/json",
        ResultKind.PERCEPTION,
    ),
    ProbeSpec("tts", "tts-request.json", "audio/wav", ResultKind.WAV),
)
