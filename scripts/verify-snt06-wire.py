"""Validate Sentinel's invented wire fixtures against the pinned GMIE schemas."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess

from jsonschema import Draft202012Validator, FormatChecker
from referencing import Registry, Resource

GMIE = "06a498ffc26ff93a6edbe96d84d56aad005d46cc"
SCHEMA_ROOT = "docs/contracts/schemas"
FIXTURES = Path(__file__).resolve().parents[1] / "src/test/resources/gmie"


def sha256(content):
    return hashlib.sha256(content).hexdigest()


def verify(upstream):
    def pinned(path):
        return subprocess.check_output(["git", "-C", str(upstream), "show", f"{GMIE}:{path}"])

    names = ("gmie-intelligence-v1.json", "constituent-intelligence-v1.json", "gmie-intelligence-v2.json")
    schemas = {name: pinned(f"{SCHEMA_ROOT}/{name}") for name in names}
    registry = Registry().with_resources(
        (name, Resource.from_contents(json.loads(wire))) for name, wire in schemas.items()
    )
    for wire in schemas.values():
        Draft202012Validator.check_schema(json.loads(wire))
    v1 = FIXTURES / "constituent-intelligence-v1.json"
    if v1.read_bytes() != pinned("docs/contracts/examples/constituent-intelligence-v1.json"):
        raise ValueError("The upstream v1 example must retain its published bytes")
    examples = {
        "constituent-intelligence-v1.json": v1,
        "gmie-intelligence-v2.json": FIXTURES / "constituent-intelligence-v2-metadata.json",
    }
    for name, fixture in examples.items():
        Draft202012Validator(
            json.loads(schemas[name]), registry=registry, format_checker=FormatChecker()
        ).validate(json.loads(fixture.read_bytes()))
    return {
        "gmieRevision": GMIE,
        "schemaSha256": {name: sha256(wire) for name, wire in schemas.items()},
        "fixtureSha256": {file.name: sha256(file.read_bytes()) for file in examples.values()},
        "validatedFixtures": len(examples),
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("gmie_checkout", type=Path)
    print(json.dumps(verify(parser.parse_args().gmie_checkout), indent=2))
