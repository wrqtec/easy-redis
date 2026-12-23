#!/usr/bin/env python3
#
# Copyright 2026 easy-redis contributors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     https://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""Require an exact, versioned OpenVEX assessment for every raw Trivy finding."""

import argparse
import json
import re
import sys
from pathlib import Path

CONTEXT = "https://openvex.dev/ns/v0.2.0"
JUSTIFICATIONS = {
    "component_not_present",
    "vulnerable_code_not_present",
    "vulnerable_code_not_in_execute_path",
    "vulnerable_code_cannot_be_controlled_by_adversary",
    "inline_mitigations_already_exist",
}
MAVEN_PURL = re.compile(
    r"pkg:maven/(?P<group>[A-Za-z0-9_.-]+)/(?P<artifact>[A-Za-z0-9_.-]+)"
    r"@(?P<version>[A-Za-z0-9_.+:-]+)"
)
SARIF_MAVEN = re.compile(
    r"(?P<group>[A-Za-z0-9_.-]+):(?P<artifact>[A-Za-z0-9_.-]+)"
    r"@(?P<version>[^\s]+)\s*$"
)


class ValidationError(Exception):
    pass


def load_json(path):
    try:
        return json.loads(Path(path).read_text(encoding="utf-8-sig"))
    except (OSError, json.JSONDecodeError) as error:
        raise ValidationError(f"cannot read JSON {path}: {error}") from error


def require(condition, message):
    if not condition:
        raise ValidationError(message)


def vex_pairs(document):
    require(document.get("@context") == CONTEXT, f"@context must be {CONTEXT}")
    for field in ("@id", "author", "timestamp"):
        require(isinstance(document.get(field), str) and document[field], f"missing {field}")
    require(isinstance(document.get("version"), int) and document["version"] > 0,
            "version must be a positive integer")
    statements = document.get("statements")
    require(isinstance(statements, list) and statements, "statements must be non-empty")
    pairs = set()
    vulnerability_names = set()
    for index, statement in enumerate(statements):
        label = f"statements[{index}]"
        require(isinstance(statement, dict), f"{label} must be an object")
        vulnerability = statement.get("vulnerability", {})
        name = vulnerability.get("name") if isinstance(vulnerability, dict) else None
        require(isinstance(name, str) and name, f"{label} has no vulnerability name")
        require(name not in vulnerability_names, f"duplicate statement for {name}")
        vulnerability_names.add(name)
        require(statement.get("status") == "not_affected",
                f"{name}: only reviewed not_affected statements are accepted")
        require(statement.get("justification") in JUSTIFICATIONS,
                f"{name}: invalid or missing justification")
        require(isinstance(statement.get("impact_statement"), str)
                and statement["impact_statement"].strip(),
                f"{name}: impact_statement must explain the source evidence and scope")
        products = statement.get("products")
        require(isinstance(products, list) and products, f"{name}: products must be non-empty")
        for product in products:
            purl = product.get("@id") if isinstance(product, dict) else None
            require(isinstance(purl, str) and MAVEN_PURL.fullmatch(purl),
                    f"{name}: product must be an exact, unqualified Maven PURL")
            pair = (name, purl)
            require(pair not in pairs, f"duplicate VEX pair: {name} {purl}")
            pairs.add(pair)
    return pairs


def sarif_pairs(path):
    document = load_json(path)
    pairs = set()
    for run in document.get("runs", []):
        for result in run.get("results", []):
            name = result.get("ruleId")
            try:
                text = result["locations"][0]["message"]["text"]
            except (KeyError, IndexError, TypeError) as error:
                raise ValidationError(f"{path}: {name or 'finding'} has no package location") from error
            match = SARIF_MAVEN.search(text)
            require(match, f"{path}: cannot identify Maven package for {name}: {text}")
            purl = f"pkg:maven/{match['group']}/{match['artifact']}@{match['version']}"
            pairs.add((name, purl))
    return pairs


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("vex", help="OpenVEX JSON document")
    parser.add_argument("--raw", action="append", required=True,
                        help="unfiltered Trivy SARIF; may be repeated")
    parser.add_argument("--filtered", action="append", default=[],
                        help="VEX-filtered Trivy SARIF which must have no findings")
    args = parser.parse_args()
    try:
        assessed = vex_pairs(load_json(args.vex))
        raw = set()
        for report in args.raw:
            raw.update(sarif_pairs(report))
        unassessed = sorted(raw - assessed)
        stale = sorted(assessed - raw)
        for name, purl in unassessed:
            print(f"FAIL unassessed raw finding: {name} {purl}", file=sys.stderr)
        for name, purl in stale:
            print(f"FAIL stale VEX statement: {name} {purl}", file=sys.stderr)
        require(not unassessed and not stale,
                f"raw/VEX mismatch: {len(unassessed)} unassessed, {len(stale)} stale")
        for report in args.filtered:
            remaining = sorted(sarif_pairs(report))
            for name, purl in remaining:
                print(f"FAIL finding remains after VEX: {name} {purl}", file=sys.stderr)
            require(not remaining, f"{report}: VEX-filtered report is not empty")
    except ValidationError as error:
        print(f"FAIL OpenVEX validation: {error}", file=sys.stderr)
        return 1
    print(f"PASS OpenVEX: {len(assessed)} exact raw component findings assessed; "
          f"{len(args.filtered)} filtered reports contain no findings")
    return 0


if __name__ == "__main__":
    sys.exit(main())
