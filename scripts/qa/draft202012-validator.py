#!/usr/bin/env python3
# /// script
# requires-python = ">=3.14"
# dependencies = ["jsonschema==4.26.0"]
# ///
# How to run: python3 scripts/qa/draft202012-validator.py SCHEMA INSTANCE

from __future__ import annotations

import importlib.metadata
import json
import sys
from pathlib import Path
from typing import NoReturn, TypeAlias

from jsonschema import Draft202012Validator

JsonValue: TypeAlias = None | bool | int | float | str | list["JsonValue"] | dict[str, "JsonValue"]
PINNED_JSONSCHEMA_VERSION = "4.26.0"


class NonFiniteJsonNumberError(ValueError):
    pass


def reject_non_finite(value: str) -> NoReturn:
    raise NonFiniteJsonNumberError(value)


def load_json(path: Path) -> JsonValue:
    with path.open(encoding="utf-8") as source:
        return json.load(source, parse_constant=reject_non_finite)


def main(arguments: list[str]) -> int:
    if len(arguments) != 3:
        return 2
    if importlib.metadata.version("jsonschema") != PINNED_JSONSCHEMA_VERSION:
        return 2

    try:
        schema = load_json(Path(arguments[1]))
        instance = load_json(Path(arguments[2]))
    except (json.JSONDecodeError, NonFiniteJsonNumberError, OSError):
        return 1

    Draft202012Validator.check_schema(schema)
    return 0 if Draft202012Validator(schema).is_valid(instance) else 1


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
