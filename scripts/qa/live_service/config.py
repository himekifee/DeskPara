from __future__ import annotations

import os
import re
import subprocess
from pathlib import Path

from .models import ContractError, JsonValue, ServiceConfig

DEFAULT_MODEL_URL = "https://llm.whitemirrors.ai/v1/chat/completions"
DEFAULT_TTS_URL = "https://deskpara.whitemirrors.ai/api/v1/tts"
CREDENTIAL = re.compile(r"^[A-Za-z0-9._~+/-]+=*$")
LOOPBACK_URL = re.compile(r"^http://(127\.0\.0\.1|localhost):[0-9]+/[^@?#]*$")
GIT_ENV = {
    "GIT_CONFIG_NOSYSTEM": "1",
    "GIT_MASTER": "1",
    "HOME": "/nonexistent",
    "LANG": "C.UTF-8",
    "LC_ALL": "C.UTF-8",
    "PATH": "/usr/bin:/bin",
    "XDG_CONFIG_HOME": "/nonexistent",
}


def failed_status(reason: str) -> dict[str, JsonValue]:
    return {
        "schemaVersion": 1,
        "status": "failed",
        "mode": "live",
        "reasonCode": reason,
        "networkRequests": 0,
        "liveQualified": False,
    }


def git_command(
    repo_root: Path, arguments: tuple[str, ...]
) -> subprocess.CompletedProcess[bytes]:
    return subprocess.run(
        ("/usr/bin/git", "-C", str(repo_root), *arguments),
        check=False,
        capture_output=True,
        timeout=30,
        env=GIT_ENV,
    )


def worktree_is_clean(repo_root: Path) -> bool:
    unstaged = git_command(repo_root, ("diff", "--quiet", "--ignore-submodules", "--"))
    staged = git_command(
        repo_root,
        ("diff", "--cached", "--quiet", "--ignore-submodules", "--"),
    )
    untracked = git_command(repo_root, ("ls-files", "--others", "--exclude-standard"))
    return unstaged.returncode == 0 and staged.returncode == 0 and not untracked.stdout


def parse_deadline(loopback: bool) -> tuple[int, int]:
    configured = os.environ.get("DESKPARA_TEST_DEADLINE_MS")
    if not loopback or configured is None:
        return 8000, 5000
    if not re.fullmatch(r"[1-9][0-9]{0,4}", configured):
        raise ContractError("invalid_test_deadline")
    value = int(configured)
    if value > 10_000:
        raise ContractError("invalid_test_deadline")
    return value, value


def load_config(repo_root: Path) -> ServiceConfig:
    model_credential = os.environ["DESKPARA_TEST_API_KEY"]
    tts_credential = os.environ.get("DESKPARA_TEST_TTS_API_KEY", "")
    if not CREDENTIAL.fullmatch(model_credential) or (
        tts_credential and not CREDENTIAL.fullmatch(tts_credential)
    ):
        raise ContractError("invalid_configuration")
    loopback = os.environ.get("DESKPARA_ALLOW_LOOPBACK_TESTS", "0") == "1"
    model_url = DEFAULT_MODEL_URL
    tts_url = DEFAULT_TTS_URL
    if loopback:
        model_url = os.environ.get("DESKPARA_TEST_MODEL_URL", "")
        tts_url = os.environ.get("DESKPARA_TEST_TTS_URL", "")
        if not LOOPBACK_URL.fullmatch(model_url) or not LOOPBACK_URL.fullmatch(tts_url):
            raise ContractError("invalid_test_endpoint")
    allow_dirty = os.environ.get("DESKPARA_ALLOW_DIRTY_TEST_TREE", "0") == "1"
    if not loopback and allow_dirty:
        raise ContractError("invalid_configuration")
    if not (loopback and allow_dirty) and not worktree_is_clean(repo_root):
        raise ContractError("dirty_worktree")
    only_vector = os.environ.get("DESKPARA_TEST_ONLY_VECTOR")
    if only_vector and not loopback:
        raise ContractError("invalid_configuration")
    model_deadline, tts_deadline = parse_deadline(loopback)
    status_file = Path(
        os.environ.get(
            "DESKPARA_SERVICE_STATUS_FILE",
            str(
                repo_root / ".omo/evidence/task-3-ai-water-bar-android/live-status.json"
            ),
        )
    )
    return ServiceConfig(
        repo_root,
        repo_root / "docs/protocols/service-v1",
        status_file,
        model_url,
        tts_url,
        model_credential,
        tts_credential,
        loopback,
        model_deadline,
        tts_deadline,
        only_vector,
        os.environ.get("DESKPARA_EXPECT_CLASSIFICATION"),
        os.environ.get("DESKPARA_IDEMPOTENCY_VERIFIED", "0") == "1",
    )
