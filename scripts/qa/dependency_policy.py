#!/usr/bin/env python3
"""Generate deterministic resolved dependency license inventory and CycloneDX SBOM."""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import hashlib
import json
import os
from pathlib import Path
import re
import sys
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[2]
VERIFICATION = ROOT / "gradle/verification-metadata.xml"
LICENSE_OVERRIDES = ROOT / "docs/release/dependency-license-overrides-v1.json"
REPORT_ROOT = ROOT / "build/reports/dependency-policy"
ALLOWED_LICENSES = {
    "Apache-2.0",
    "BSD-2-Clause",
    "BSD-3-Clause",
    "CC0-1.0",
    "CDDL-1.1 OR GPL-2.0-with-classpath-exception",
    "EPL-1.0",
    "EPL-2.0",
    "EDL-1.0",
    "MIT",
    "Unicode-3.0",
    "LicenseRef-Android-SDK",
    "LicenseRef-Public-Domain",
    "Apache-2.0 OR LGPL-2.1-only",
    "GPL-2.0-with-classpath-exception",
}


class PolicyError(RuntimeError):
    pass


@dataclass(frozen=True, order=True)
class Coordinate:
    group: str
    name: str
    version: str

    @property
    def value(self) -> str:
        return f"{self.group}:{self.name}:{self.version}"

    @property
    def purl(self) -> str:
        return f"pkg:maven/{self.group}/{self.name}@{self.version}"

    @property
    def repository_path(self) -> str:
        return f"{self.group.replace('.', '/')}/{self.name}/{self.version}/{self.name}-{self.version}.pom"


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def locked_coordinates() -> list[Coordinate]:
    result: set[Coordinate] = set()
    lockfiles = sorted(ROOT.glob("**/gradle.lockfile"))
    if not lockfiles:
        raise PolicyError("dependency lockfiles are missing")
    for lockfile in lockfiles:
        if "build" in lockfile.relative_to(ROOT).parts:
            continue
        for line in lockfile.read_text(encoding="utf-8").splitlines():
            if not line or line.startswith("#") or "=" not in line:
                continue
            coordinate = line.split("=", 1)[0]
            if coordinate == "empty":
                continue
            fields = coordinate.split(":")
            if len(fields) != 3 or not all(fields):
                raise PolicyError("malformed locked coordinate")
            result.add(Coordinate(*fields))
    return sorted(result)


def verified_artifacts() -> dict[Coordinate, dict[str, str]]:
    try:
        tree = ET.parse(VERIFICATION)
    except (OSError, ET.ParseError) as error:
        raise PolicyError("dependency verification metadata is invalid") from error
    namespace = {"v": "https://schema.gradle.org/dependency-verification"}
    result: dict[Coordinate, dict[str, str]] = {}
    for component in tree.findall(".//v:component", namespace):
        coordinate = Coordinate(component.attrib["group"], component.attrib["name"], component.attrib["version"])
        artifacts: dict[str, str] = {}
        for artifact in component.findall("v:artifact", namespace):
            values = [item.attrib.get("value", "") for item in artifact.findall("v:sha256", namespace)]
            if len(values) != 1 or not re.fullmatch(r"[a-f0-9]{64}", values[0]):
                raise PolicyError("artifact does not have exactly one SHA-256")
            artifacts[artifact.attrib["name"]] = values[0]
        if artifacts:
            result[coordinate] = artifacts
    return result


def repositories() -> list[str]:
    lock = json.loads((ROOT / "tools.lock.json").read_text(encoding="utf-8"))
    values = [entry["url"].rstrip("/") for entry in lock["repositories"] if entry["id"] != "gradlePluginPortal"]
    if not values or any(not value.startswith("https://") for value in values):
        raise PolicyError("repository policy is invalid")
    return values


class PomResolver:
    def __init__(self, verification: dict[Coordinate, dict[str, str]]) -> None:
        self.verification = verification
        gradle_home = Path(os.environ.get("GRADLE_USER_HOME", str(Path.home() / ".gradle")))
        self.cache = gradle_home / "caches/modules-2/files-2.1"
        self.downloads = REPORT_ROOT / "poms"
        self.downloads.mkdir(parents=True, exist_ok=True)
        self.memo: dict[Coordinate, Path] = {}

    def resolve(self, coordinate: Coordinate) -> Path:
        if coordinate in self.memo:
            return self.memo[coordinate]
        artifact_name = f"{coordinate.name}-{coordinate.version}.pom"
        expected = self.verification.get(coordinate, {}).get(artifact_name)
        candidates = sorted((self.cache / coordinate.group / coordinate.name / coordinate.version).glob(f"*/{artifact_name}"))
        for candidate in candidates:
            if expected is None or sha256(candidate) == expected:
                self.memo[coordinate] = candidate
                return candidate
        output = self.downloads / coordinate.group / coordinate.name / coordinate.version / artifact_name
        if output.is_file() and (expected is None or sha256(output) == expected):
            self.memo[coordinate] = output
            return output
        output.parent.mkdir(parents=True, exist_ok=True)
        for repository in repositories():
            try:
                with urllib.request.urlopen(f"{repository}/{coordinate.repository_path}", timeout=20) as response:
                    data = response.read()
            except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError):
                continue
            temporary = output.with_suffix(".download")
            temporary.write_bytes(data)
            if expected is not None and sha256(temporary) != expected:
                temporary.unlink(missing_ok=True)
                raise PolicyError(f"POM hash mismatch: {coordinate.value}")
            temporary.replace(output)
            self.memo[coordinate] = output
            return output
        raise PolicyError(f"POM unavailable: {coordinate.value}")


def text(element: ET.Element | None, name: str) -> str:
    if element is None:
        return ""
    child = next((item for item in element if item.tag.rsplit("}", 1)[-1] == name), None)
    return (child.text or "").strip() if child is not None else ""


def normalize_license(name: str, url: str) -> str:
    value = f"{name} {url}".lower()
    if "apache" in value and ("2.0" in value or "license-2.0" in value):
        return "Apache-2.0"
    if "eclipse public license" in value and "2.0" in value:
        return "EPL-2.0"
    if "eclipse public license" in value and "1.0" in value:
        return "EPL-1.0"
    if ("eclipse distribution license" in value or "edl" in value) and "1.0" in value:
        return "EDL-1.0"
    if "mit" in value:
        return "MIT"
    if "bouncy castle licence" in value:
        return "MIT"
    if "cc0" in value or "creativecommons.org/publicdomain/zero/1.0" in value:
        return "CC0-1.0"
    if "cddl" in value and "gplv2" in value and "classpath exception" in value:
        return "CDDL-1.1 OR GPL-2.0-with-classpath-exception"
    if "lgpl" in value and "2.1" in value:
        return "LGPL-2.1-only"
    if "general public license" in value and "classpath exception" in value and ("version 2" in value or "gpl2" in value):
        return "GPL-2.0-with-classpath-exception"
    if "unicode" in value and ("3.0" in value or "license.txt" in value):
        return "Unicode-3.0"
    if "android software development kit license agreement" in value:
        return "LicenseRef-Android-SDK"
    if "public domain" in value:
        return "LicenseRef-Public-Domain"
    if "bsd" in value and ("2-clause" in value or "simplified" in value):
        return "BSD-2-Clause"
    if "bsd" in value:
        return "BSD-3-Clause"
    raise PolicyError(f"unrecognized dependency license: {name}")


def pom_licenses(coordinate: Coordinate, resolver: PomResolver, seen: set[Coordinate] | None = None) -> set[str]:
    seen = set() if seen is None else seen
    if coordinate in seen:
        raise PolicyError("POM parent cycle")
    seen.add(coordinate)
    path = resolver.resolve(coordinate)
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError as error:
        raise PolicyError(f"invalid POM: {coordinate.value}") from error
    licenses_element = next((item for item in root if item.tag.rsplit("}", 1)[-1] == "licenses"), None)
    licenses: set[str] = set()
    if licenses_element is not None:
        for license_element in licenses_element:
            try:
                licenses.add(normalize_license(text(license_element, "name"), text(license_element, "url")))
            except PolicyError as error:
                raise PolicyError(f"{coordinate.value}: {error}") from error
    if licenses:
        if licenses == {"Apache-2.0", "LGPL-2.1-only"}:
            return {"Apache-2.0 OR LGPL-2.1-only"}
        return licenses
    parent = next((item for item in root if item.tag.rsplit("}", 1)[-1] == "parent"), None)
    if parent is None:
        raise PolicyError(f"license metadata missing: {coordinate.value}")
    parent_coordinate = Coordinate(text(parent, "groupId"), text(parent, "artifactId"), text(parent, "version"))
    if not all((parent_coordinate.group, parent_coordinate.name, parent_coordinate.version)):
        raise PolicyError(f"POM parent is unresolved: {coordinate.value}")
    return pom_licenses(parent_coordinate, resolver, seen)


def license_overrides() -> dict[Coordinate, set[str]]:
    try:
        document = json.loads(LICENSE_OVERRIDES.read_text(encoding="utf-8"))
    except (OSError, UnicodeError, json.JSONDecodeError) as error:
        raise PolicyError("license override registry is invalid") from error
    if not isinstance(document, dict) or set(document) != {"schema_version", "overrides"} or document["schema_version"] != 1:
        raise PolicyError("license override registry fields are invalid")
    result: dict[Coordinate, set[str]] = {}
    for raw in document["overrides"]:
        if not isinstance(raw, dict) or set(raw) != {"coordinate", "spdx", "source_url", "license_text_sha256"}:
            raise PolicyError("license override fields are invalid")
        fields = raw["coordinate"].split(":") if isinstance(raw["coordinate"], str) else []
        if len(fields) != 3 or raw["spdx"] not in ALLOWED_LICENSES:
            raise PolicyError("license override coordinate or SPDX is invalid")
        if not isinstance(raw["source_url"], str) or not raw["source_url"].startswith("https://raw.githubusercontent.com/"):
            raise PolicyError("license override source is not immutable HTTPS")
        expected = raw["license_text_sha256"]
        if not isinstance(expected, str) or not re.fullmatch(r"[a-f0-9]{64}", expected):
            raise PolicyError("license override hash is invalid")
        coordinate = Coordinate(*fields)
        if coordinate in result:
            raise PolicyError("duplicate license override")
        output = REPORT_ROOT / "license-texts" / f"{coordinate.group}-{coordinate.name}-{coordinate.version}.txt"
        output.parent.mkdir(parents=True, exist_ok=True)
        if not output.is_file() or sha256(output) != expected:
            try:
                with urllib.request.urlopen(raw["source_url"], timeout=20) as response:
                    data = response.read()
            except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError) as error:
                raise PolicyError("license override source unavailable") from error
            temporary = output.with_suffix(".download")
            temporary.write_bytes(data)
            if sha256(temporary) != expected:
                temporary.unlink(missing_ok=True)
                raise PolicyError("license override text hash mismatch")
            temporary.replace(output)
        result[coordinate] = {raw["spdx"]}
    return result


def inventory() -> list[dict[str, object]]:
    locked = locked_coordinates()
    verification = verified_artifacts()
    overrides = license_overrides()
    if any(coordinate not in locked for coordinate in overrides):
        raise PolicyError("license override does not match a locked component")
    missing_hashes = [coordinate.value for coordinate in locked if coordinate not in verification]
    if missing_hashes:
        raise PolicyError(f"locked components missing verification hashes: {missing_hashes[0]}")
    resolver = PomResolver(verification)
    result = []
    for coordinate in locked:
        licenses = sorted(overrides.get(coordinate) or pom_licenses(coordinate, resolver))
        if not licenses or any(value not in ALLOWED_LICENSES for value in licenses):
            raise PolicyError(f"unapproved license: {coordinate.value}")
        artifacts = [
            {"name": name, "sha256": digest}
            for name, digest in sorted(verification[coordinate].items())
        ]
        result.append(
            {
                "coordinate": coordinate.value,
                "purl": coordinate.purl,
                "licenses": licenses,
                "artifacts": artifacts,
            }
        )
    return result


def license_report(components: list[dict[str, object]]) -> dict[str, object]:
    return {
        "schema_version": 1,
        "policy": {
            "allowed_spdx": sorted(ALLOWED_LICENSES),
            "forbidden_families": ["AGPL", "GPL-without-classpath-exception", "LGPL-without-approved-dual"],
        },
        "components": components,
    }


def sbom(components: list[dict[str, object]]) -> dict[str, object]:
    entries = []
    for component in components:
        group, name, version = component["coordinate"].split(":")
        unique_hashes = sorted({artifact["sha256"] for artifact in component["artifacts"]})
        entries.append(
            {
                "type": "library",
                "bom-ref": component["purl"],
                "group": group,
                "name": name,
                "version": version,
                "purl": component["purl"],
                "hashes": [{"alg": "SHA-256", "content": value} for value in unique_hashes],
                "licenses": [
                    ({"expression": value} if " OR " in value else
                     {"license": ({"name": value} if value.startswith("LicenseRef-") else {"id": value})})
                    for value in component["licenses"]
                ],
                "properties": [
                    {"name": f"deskpara:artifact:{artifact['name']}:sha256", "value": artifact["sha256"]}
                    for artifact in component["artifacts"]
                ],
            }
        )
    return {
        "bomFormat": "CycloneDX",
        "specVersion": "1.6",
        "version": 1,
        "metadata": {
            "component": {
                "type": "application",
                "bom-ref": "pkg:apk/ai.deskpara.waterbar@0.1.0",
                "name": "ai.deskpara.waterbar",
                "version": "0.1.0",
            }
        },
        "components": entries,
    }


def write_json(path: Path, value: object) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":")) + "\n", encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=("licenses", "sbom", "all"))
    arguments = parser.parse_args()
    try:
        components = inventory()
        if arguments.mode in ("licenses", "all"):
            write_json(REPORT_ROOT / "licenses-v1.json", license_report(components))
        if arguments.mode in ("sbom", "all"):
            write_json(REPORT_ROOT / "bom.cdx.json", sbom(components))
        print(f"DEPENDENCY_POLICY=PASS mode={arguments.mode} components={len(components)}")
        return 0
    except (PolicyError, OSError, UnicodeError, json.JSONDecodeError) as error:
        print(f"DEPENDENCY_POLICY=FAIL reason={str(error).replace(' ', '_')}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
