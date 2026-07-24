#!/usr/bin/env python3
from __future__ import annotations

import importlib.util
import json
from pathlib import Path
import tempfile

SCRIPT = Path(__file__).with_name("release_tiers.py")
SPEC = importlib.util.spec_from_file_location("release_tiers", SCRIPT)
assert SPEC is not None and SPEC.loader is not None
release_tiers = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(release_tiers)


def main() -> int:
    policy = release_tiers.validate_policy(release_tiers.load(release_tiers.POLICY))
    all_gates = {
        requirement: "pass"
        for requirements in policy["tiers"].values()
        for requirement in requirements
        if requirement not in policy["tiers"]
    }
    passed = release_tiers.evaluate(policy, all_gates)
    assert all(tier["status"] == "pass" for tier in passed["tiers"].values())

    missing = dict(all_gates)
    missing.pop("pixel9_functional")
    blocked = release_tiers.evaluate(policy, missing)
    assert blocked["tiers"]["android_complete"]["status"] == "blocked_external"
    assert blocked["tiers"]["appliance_apk_ready"]["status"] == "blocked_external"

    failed = dict(all_gates)
    failed["production_assets"] = "failed"
    rejected = release_tiers.evaluate(policy, failed)
    assert rejected["tiers"]["android_complete"]["status"] == "pass"
    assert rejected["tiers"]["appliance_apk_ready"]["status"] == "failed"
    assert rejected["tiers"]["embodied_p0_accepted"]["status"] == "failed"

    try:
        release_tiers.evaluate(policy, {"pixel9_functional": "fake"})
    except ValueError:
        pass
    else:
        raise AssertionError("fake was accepted as a gate status")

    print("RELEASE_TIERS_TEST=PASS")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
