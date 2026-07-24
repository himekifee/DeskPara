#!/usr/bin/env python3
from __future__ import annotations

import importlib.util
import json
from pathlib import Path
import re
import sys


SCRIPT = Path(__file__).with_name("dependency_policy.py")
SPEC = importlib.util.spec_from_file_location("dependency_policy", SCRIPT)
assert SPEC is not None and SPEC.loader is not None
policy = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = policy
SPEC.loader.exec_module(policy)


def main() -> int:
    components = policy.inventory()
    assert len(components) == len(policy.locked_coordinates())
    assert [item["coordinate"] for item in components] == [item.value for item in policy.locked_coordinates()]
    assert len({item["purl"] for item in components}) == len(components)
    for component in components:
        assert component["licenses"]
        assert component["artifacts"]
        assert all(re.fullmatch(r"[a-f0-9]{64}", artifact["sha256"]) for artifact in component["artifacts"])

    bom = policy.sbom(components)
    assert bom["bomFormat"] == "CycloneDX" and bom["specVersion"] == "1.6"
    assert len(bom["components"]) == len(components)
    assert policy.normalize_license("Apache License v2.0", "") == "Apache-2.0"
    try:
        policy.normalize_license("GNU Affero General Public License", "")
    except policy.PolicyError:
        pass
    else:
        raise AssertionError("AGPL metadata was accepted")

    print(f"DEPENDENCY_POLICY_TEST=PASS components={len(components)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
