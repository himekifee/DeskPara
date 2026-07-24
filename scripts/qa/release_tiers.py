#!/usr/bin/env python3
from __future__ import annotations

import argparse
import json
from pathlib import Path
import sys


ROOT = Path(__file__).resolve().parents[2]
POLICY = ROOT / "docs/release/release-tier-policy-v1.json"
VALID_STATUS = {"pass", "blocked_external", "failed"}


def load(path: Path) -> object:
    return json.loads(path.read_text(encoding="utf-8"))


def validate_policy(policy: object) -> dict[str, object]:
    if not isinstance(policy, dict) or set(policy) != {
        "schema_version", "tiers", "evidence_classes_forbidden_as_physical", "missing_gate_status"
    }:
        raise ValueError("invalid policy fields")
    if policy["schema_version"] != 1 or policy["missing_gate_status"] != "blocked_external":
        raise ValueError("invalid policy version")
    expected_tiers = {"android_complete", "appliance_apk_ready", "embodied_p0_accepted"}
    if not isinstance(policy["tiers"], dict) or set(policy["tiers"]) != expected_tiers:
        raise ValueError("invalid tier set")
    if set(policy["evidence_classes_forbidden_as_physical"]) != {"unit", "fake", "emulator"}:
        raise ValueError("fake evidence policy drift")
    return policy


def evaluate(policy: dict[str, object], gates: object) -> dict[str, object]:
    if not isinstance(gates, dict) or any(status not in VALID_STATUS for status in gates.values()):
        raise ValueError("invalid gate status input")
    results: dict[str, object] = {}
    for tier, requirements in policy["tiers"].items():
        statuses = []
        missing = []
        for requirement in requirements:
            if requirement in results:
                status = results[requirement]["status"]
            else:
                status = gates.get(requirement, "blocked_external")
            statuses.append(status)
            if status != "pass":
                missing.append(requirement)
        status = "pass" if all(value == "pass" for value in statuses) else (
            "failed" if "failed" in statuses else "blocked_external"
        )
        results[tier] = {"status": status, "missing_or_failed": missing}
    return {"schema_version": 1, "tiers": results}


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--policy", type=Path, default=POLICY)
    parser.add_argument("--gates", type=Path, required=True)
    parser.add_argument("--output", type=Path)
    arguments = parser.parse_args()
    try:
        result = evaluate(validate_policy(load(arguments.policy)), load(arguments.gates))
    except (OSError, UnicodeError, json.JSONDecodeError, ValueError) as error:
        print(f"RELEASE_TIERS=FAIL reason={str(error).replace(' ', '_')}", file=sys.stderr)
        return 1
    encoded = json.dumps(result, separators=(",", ":")) + "\n"
    if arguments.output:
        arguments.output.parent.mkdir(parents=True, exist_ok=True)
        arguments.output.write_text(encoded, encoding="utf-8")
    else:
        sys.stdout.write(encoded)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
