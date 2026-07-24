from __future__ import annotations

import http.client
import ssl
import time
import urllib.parse
from typing import final

from .media import RESPONSE_MAX_BYTES, classify_wav_response
from .models import (
    Classification,
    HttpRequest,
    HttpResponse,
    HttpTimeout,
    ProbeInput,
    ProbeResult,
    ResponseTooLarge,
    ResultKind,
    TransportFailure,
)
from .schema import classify_json_response

RETRY_STATUSES = {408, 429, 502, 503, 504}


@final
class RunState:
    __slots__: tuple[str, ...] = ("network_requests",)
    network_requests: int

    def __init__(self) -> None:
        self.network_requests = 0


def default_port(parsed: urllib.parse.ParseResult) -> int:
    if parsed.port is not None:
        return parsed.port
    return 443 if parsed.scheme == "https" else 80


def same_origin(source: str, destination: str) -> bool:
    source_url = urllib.parse.urlparse(source)
    target_url = urllib.parse.urlparse(urllib.parse.urljoin(source, destination))
    return (
        source_url.scheme,
        source_url.hostname,
        default_port(source_url),
    ) == (
        target_url.scheme,
        target_url.hostname,
        default_port(target_url),
    )


def perform_http(request: HttpRequest) -> HttpResponse:
    parsed = urllib.parse.urlparse(request.url)
    if parsed.hostname is None:
        raise TransportFailure
    path = parsed.path or "/"
    if parsed.query:
        path = f"{path}?{parsed.query}"
    connections: dict[str, http.client.HTTPConnection] = {
        "https": http.client.HTTPSConnection(
            parsed.hostname,
            default_port(parsed),
            timeout=request.timeout_seconds,
            context=ssl.create_default_context(
                cafile="/etc/ssl/certs/ca-certificates.crt"
            ),
        ),
        "http": http.client.HTTPConnection(
            parsed.hostname,
            default_port(parsed),
            timeout=request.timeout_seconds,
        ),
    }
    connection = connections.get(parsed.scheme)
    if connection is None:
        raise TransportFailure
    headers = {
        "Accept": request.accept,
        "Content-Type": "application/json",
        "X-Request-ID": request.request_id,
    }
    if request.credential:
        headers["Authorization"] = f"Bearer {request.credential}"
    if request.idempotency:
        headers["Idempotency-Key"] = request.request_id
    try:
        connection.request("POST", path, body=request.body, headers=headers)
        response = connection.getresponse()
        body = response.read(RESPONSE_MAX_BYTES + 1)
        if len(body) > RESPONSE_MAX_BYTES:
            raise ResponseTooLarge
        return HttpResponse(response.status, tuple(response.getheaders()), body)
    except TimeoutError as error:
        raise HttpTimeout from error
    except (http.client.HTTPException, OSError) as error:
        raise TransportFailure from error
    finally:
        connection.close()


def header_value(response: HttpResponse, wanted: str) -> str | None:
    found: str | None = None
    for name, value in response.headers:
        if name.lower() == wanted.lower():
            found = value
    return found


def classify_response(
    response: HttpResponse,
    probe: ProbeInput,
    started_ns: int,
) -> Classification:
    if response.status == 401:
        return Classification.UNAUTHORIZED
    if response.status == 429:
        return Classification.RATE_LIMITED
    if 500 <= response.status <= 599:
        return Classification.SERVER_ERROR
    if 300 <= response.status <= 399:
        location = header_value(response, "Location")
        if location is not None and not same_origin(probe.url, location):
            return Classification.CROSS_ORIGIN_REDIRECT
        return Classification.REDIRECT_REJECTED
    if not 200 <= response.status <= 299:
        return Classification.HTTP_STATUS
    content_type = (
        (header_value(response, "Content-Type") or "").split(";", maxsplit=1)[0].lower()
    )
    if content_type != probe.spec.accept and not (
        probe.spec.accept == "audio/wav" and content_type == "audio/x-wav"
    ):
        return Classification.WRONG_MIME
    validation_deadline = (
        probe.deadline_ms if probe.spec.result_kind is ResultKind.WAV else 10_000
    )
    if (time.monotonic_ns() - started_ns) // 1_000_000 >= validation_deadline:
        return Classification.TIMEOUT
    if probe.spec.result_kind is ResultKind.WAV:
        return classify_wav_response(response.body)
    return classify_json_response(response.body, probe.spec.result_kind)


def remaining_seconds(started_ns: int, deadline_ms: int) -> float:
    remaining_ms = deadline_ms - (time.monotonic_ns() - started_ns) // 1_000_000
    if remaining_ms <= 0:
        raise HttpTimeout
    return remaining_ms / 1000


def execute_attempt(
    probe: ProbeInput,
    state: RunState,
    started_ns: int,
) -> HttpResponse:
    state.network_requests += 1
    request = HttpRequest(
        probe.url,
        probe.body,
        probe.spec.accept,
        probe.credential,
        f"task3-synthetic-{probe.spec.kind}",
        probe.idempotency_verified and probe.spec.kind != "tts",
        remaining_seconds(started_ns, probe.deadline_ms),
    )
    return perform_http(request)


def run_probe(probe: ProbeInput, state: RunState) -> ProbeResult:
    started_ns = time.monotonic_ns()
    initial_requests = state.network_requests
    try:
        response = execute_attempt(probe, state, started_ns)
        can_retry = (
            probe.idempotency_verified
            and probe.spec.kind != "tts"
            and response.status in RETRY_STATUSES
            and not response.body
        )
        if can_retry:
            retry_after = header_value(response, "Retry-After") or ""
            if (
                retry_after.isascii()
                and retry_after.isdigit()
                and len(retry_after) <= 5
            ):
                delay_seconds = int(retry_after)
                remaining_ms = (
                    probe.deadline_ms - (time.monotonic_ns() - started_ns) // 1_000_000
                )
                if delay_seconds * 1000 + 500 < remaining_ms:
                    if delay_seconds:
                        time.sleep(delay_seconds)
                    response = execute_attempt(probe, state, started_ns)
        classification = classify_response(response, probe, started_ns)
    except HttpTimeout:
        classification = Classification.TIMEOUT
    except ResponseTooLarge:
        classification = Classification.RESPONSE_TOO_LARGE
    except TransportFailure:
        classification = Classification.TRANSPORT_AMBIGUOUS
    return ProbeResult(
        probe.spec.kind,
        classification,
        state.network_requests - initial_requests,
        (time.monotonic_ns() - started_ns) // 1_000_000,
    )
