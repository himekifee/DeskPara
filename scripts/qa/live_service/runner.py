from __future__ import annotations

import os
import signal
import sys
from pathlib import Path
from types import FrameType

from .config import failed_status, load_config
from .http_probe import RunState, run_probe
from .media import classify_audio, classify_image, classify_video
from .models import (
    PROBE_SPECS,
    Cancelled,
    Classification,
    ContractError,
    JsonValue,
    ProbeInput,
    ProbeResult,
    ServiceConfig,
)
from .preflight import verify_contract_inputs
from .status import write_status


def probe_payload(
    results: list[ProbeResult], config: ServiceConfig
) -> dict[str, JsonValue]:
    failures = sum(
        1 for result in results if result.classification is not Classification.PASS
    )
    complete = len(results) == 6 and failures == 0
    return {
        "schemaVersion": 1,
        "status": "pass" if complete else "failed",
        "mode": "synthetic_harness" if config.loopback else "live",
        "networkRequests": sum(result.requests for result in results),
        "liveQualified": complete and not config.loopback,
        "probes": [
            {
                "kind": result.kind,
                "classification": result.classification.value,
                "requests": result.requests,
                "elapsedMs": result.elapsed_ms,
            }
            for result in results
        ],
    }


def run_live(config: ServiceConfig) -> int:
    verify_contract_inputs(config.repo_root)
    state = RunState()

    def cancel(_signal: int, _frame: FrameType | None) -> None:
        raise Cancelled(state.network_requests)

    for signal_number in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
        _ = signal.signal(signal_number, cancel)
    results: list[ProbeResult] = []
    try:
        for spec in PROBE_SPECS:
            if config.only_vector and spec.kind != config.only_vector:
                continue
            is_tts = spec.kind == "tts"
            probe = ProbeInput(
                spec,
                config.tts_url if is_tts else config.model_url,
                (config.vector_root / "fixtures/requests" / spec.filename).read_bytes(),
                config.tts_credential if is_tts else config.model_credential,
                config.deadline_tts_ms if is_tts else config.deadline_model_ms,
                config.idempotency_verified,
            )
            results.append(run_probe(probe, state))
    except Cancelled as cancelled:
        write_status(
            config.status_file,
            {
                "schemaVersion": 1,
                "status": "failed",
                "mode": "live",
                "reasonCode": "cancelled",
                "networkRequests": cancelled.network_requests,
                "liveQualified": False,
            },
        )
        return 143
    payload = probe_payload(results, config)
    write_status(config.status_file, payload)
    if config.expected_classification is not None:
        if (
            len(results) == 1
            and results[0].classification.value == config.expected_classification
        ):
            print(
                f"LIVE_SERVICE_HARNESS=PASS classification={config.expected_classification}"
            )
            return 0
        return 1
    failures = sum(
        1 for result in results if result.classification is not Classification.PASS
    )
    if config.loopback and not failures and len(results) == 6:
        print("LIVE_SERVICE_HARNESS=PASS probes=6 live_qualified=false")
        return 0
    if not config.loopback and not failures and len(results) == 6:
        print("LIVE_SERVICE_STATUS=PASS probes=6")
        return 0
    print(f"LIVE_SERVICE_STATUS=FAIL probes={len(results)} failures={failures}")
    return 1


def classify_mode(mode: str, arguments: list[str]) -> int:
    if not arguments:
        print(f"{mode.removeprefix('--')} path is required", file=sys.stderr)
        return 1
    path = Path(arguments[0])
    if mode == "--classify-audio":
        valid = classify_audio(path)
        label = "audio"
    elif mode == "--classify-image":
        valid = classify_image(path)
        label = "image"
    else:
        valid = classify_video(
            path, combined=len(arguments) > 1 and arguments[1] == "combined"
        )
        label = "video"
    print("pass" if valid else f"unsupported_{label}")
    return 0 if valid else 1


def run(repo_root: Path, arguments: list[str]) -> int:
    mode = arguments[0] if arguments else "--live"
    if mode == "--offline":
        verify_contract_inputs(repo_root)
        status_file = Path(
            os.environ.get(
                "DESKPARA_SERVICE_STATUS_FILE",
                str(
                    repo_root
                    / ".omo/evidence/task-3-ai-water-bar-android/live-status.json"
                ),
            )
        )
        write_status(
            status_file,
            {
                "schemaVersion": 1,
                "status": "pass",
                "mode": "offline",
                "networkRequests": 0,
                "hashMatch": True,
            },
        )
        print("LIVE_SERVICE_OFFLINE=PASS vectors=6")
        return 0
    if mode.startswith("--classify-"):
        return classify_mode(mode, arguments[1:])
    if mode != "--live":
        print(f"unknown live-service mode: {mode}", file=sys.stderr)
        return 2
    try:
        return run_live(load_config(repo_root))
    except ContractError as error:
        reason = str(error)
        status_file = Path(
            os.environ.get(
                "DESKPARA_SERVICE_STATUS_FILE",
                str(
                    repo_root
                    / ".omo/evidence/task-3-ai-water-bar-android/live-status.json"
                ),
            )
        )
        if reason == "dirty_worktree":
            write_status(status_file, failed_status(reason))
            print("LIVE_SERVICE_STATUS=FAIL classification=dirty_worktree")
        elif reason == "invalid_test_endpoint":
            print("LIVE_SERVICE_STATUS=FAIL classification=invalid_test_endpoint")
        elif reason == "invalid_test_deadline":
            print("LIVE_SERVICE_STATUS=FAIL classification=invalid_test_deadline")
        else:
            write_status(status_file, failed_status(reason))
            print("LIVE_SERVICE_STATUS=FAIL classification=invalid_configuration")
        return 1
