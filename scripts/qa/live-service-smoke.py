#!/usr/bin/python3 -I
# /// script
# requires-python = ">=3.12"
# dependencies = ["pydantic==2.13.4"]
# ///

# How to run:
#   scripts/qa/live-service-smoke.py [--live|--offline]

from __future__ import annotations

import os
import sys
from pathlib import Path


def main() -> int:
    repo_root = Path(__file__).resolve().parents[2]
    mode = sys.argv[1] if len(sys.argv) > 1 else "--live"
    if mode == "--live" and not os.environ.get("DESKPARA_TEST_API_KEY"):
        sys.path.insert(0, str(repo_root))
        from scripts.qa.live_service.status import write_status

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
                "status": "blocked_external",
                "mode": "live",
                "reasonCode": "missing_rotated_credential",
                "networkRequests": 0,
                "liveQualified": False,
            },
        )
        _ = sys.stdout.write("LIVE_SERVICE_STATUS=blocked_external code=4\n")
        return 4
    sys.path.insert(0, str(repo_root))
    from scripts.qa.live_service.runner import run

    return run(repo_root, sys.argv[1:])


if __name__ == "__main__":
    raise SystemExit(main())
