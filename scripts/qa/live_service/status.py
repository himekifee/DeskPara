from __future__ import annotations

import json
import os
from pathlib import Path

from .models import JsonValue


def write_status(path: Path, payload: dict[str, JsonValue]) -> None:
    path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    temporary = path.with_name(f".{path.name}.{os.getpid()}.tmp")
    descriptor = os.open(temporary, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(descriptor, "w", encoding="utf-8") as status_file:
        _ = status_file.write(
            f"{json.dumps(payload, ensure_ascii=False, separators=(',', ':'))}\n"
        )
    os.replace(temporary, path)
