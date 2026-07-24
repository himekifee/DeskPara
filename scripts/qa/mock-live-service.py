#!/usr/bin/python3 -I
# /// script
# requires-python = ">=3.11"
# dependencies = []
# ///

# How to run:
#   scripts/qa/mock-live-service.py

from __future__ import annotations

import os
from pathlib import Path


def main() -> None:
    repo_root = Path(__file__).resolve().parents[2]
    os.chdir(repo_root)
    os.execve(
        "/usr/bin/python3",
        ["/usr/bin/python3", "-m", "scripts.qa.mock_live_service.server"],
        dict(os.environ),
    )


if __name__ == "__main__":
    main()
