#!/usr/bin/env bash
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
#
set -Eeuo pipefail
IFS=$'\n\t'
ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"

fail() { printf 'License verification self-test error: %s\n' "$1" >&2; exit 1; }

if [[ "${1:-}" == '--self-test' ]]; then
  WORK="$(mktemp -d "${TMPDIR:-/tmp}/easy-redis-licenses.XXXXXX")"
  trap 'rm -rf -- "$WORK"' EXIT
  POLICY="$ROOT_DIR/config/license-allowlist.json"
  cat >"$WORK/bom.json" <<'JSON'
{
  "bomFormat": "CycloneDX",
  "specVersion": "1.6",
  "metadata": {"component": {"group": "test", "name": "root", "version": "1", "licenses": [{"license": {"id": "Apache-2.0"}}]}},
  "components": [
    {"group": "test", "name": "choice", "version": "1", "licenses": [{"expression": "MIT OR GPL-3.0-only"}]},
    {"group": "test", "name": "parentheses", "version": "1", "licenses": [{"expression": "GPL-3.0-only OR (EPL-2.0 AND Apache-2.0)"}]},
    {"group": "test", "name": "legacy-exception", "version": "1", "licenses": [{"expression": "GPL-2.0-with-classpath-exception"}]},
    {"group": "test", "name": "spdx-exception", "version": "1", "licenses": [{"expression": "GPL-2.0-only WITH Classpath-exception-2.0"}]}
  ]
}
JSON
  "$ROOT_DIR/scripts/verify-licenses.sh" "$WORK/bom.json" "$POLICY" "$WORK/report.json" >"$WORK/pass.log" || \
    fail "valid alternatives and expressions were rejected"
  grep -q 'PASS license policy: 5/5 components' "$WORK/pass.log" || fail "pass count is incorrect"
  "$ROOT_DIR/scripts/verify-licenses.sh" "$WORK/bom.json" "$POLICY" "$WORK/report-2.json" >/dev/null
  cmp -s "$WORK/report.json" "$WORK/report-2.json" || fail "reports are not deterministic"

  expect_failure() {
    local description=$1
    if "$ROOT_DIR/scripts/verify-licenses.sh" "$WORK/bom.json" "$POLICY" "$WORK/report.json" >/dev/null 2>&1; then
      fail "$description was accepted"
    fi
    node -e 'const r=require(process.argv[1]); if(r.status!=="FAIL"||r.summary.failed<1)process.exit(1)' "$WORK/report.json" || \
      fail "$description did not produce a failed report"
  }
  component() {
    node -e 'const fs=require("fs");const b=JSON.parse(fs.readFileSync(process.argv[1]));b.components=[JSON.parse(process.argv[2])];fs.writeFileSync(process.argv[1],JSON.stringify(b))' \
      "$WORK/bom.json" "$1"
  }
  component '{"group":"test","name":"missing","version":"1"}'
  expect_failure "missing licenses"
  component '{"group":"test","name":"copyleft","version":"1","licenses":[{"license":{"id":"GPL-3.0-only"}}]}'
  expect_failure "unapproved copyleft"
  component '{"group":"test","name":"conjunction","version":"1","licenses":[{"expression":"Apache-2.0 AND GPL-3.0-only"}]}'
  expect_failure "partially allowed conjunction"
  component '{"group":"test","name":"malformed","version":"1","licenses":[{"expression":"Apache-2.0 OR"}]}'
  expect_failure "malformed expression"
  component '{"group":"test","name":"unknown","version":"1","licenses":[{"license":{"id":"NOASSERTION"}}]}'
  expect_failure "NOASSERTION"
  component '{"group":"test","name":"name-only","version":"1","licenses":[{"license":{"name":"Apache License, Version 2.0"}}]}'
  expect_failure "unresolved license name"
  component '{"group":"test","name":"bad-exception","version":"1","licenses":[{"expression":"Apache-2.0 WITH Classpath-exception-2.0"}]}'
  expect_failure "exception applied to an unapproved base expression"
  printf '{"bomFormat":"CycloneDX","specVersion":"1.6","metadata":{"component":{"group":"test","name":"root","version":"1","licenses":[{"license":{"id":"Apache-2.0"}}]}},"components":[]}' >"$WORK/bom.json"
  if "$ROOT_DIR/scripts/verify-licenses.sh" "$WORK/bom.json" "$POLICY" "$WORK/report.json" >/dev/null 2>&1; then
    fail "empty SBOM was accepted"
  fi
  printf 'stale PASS report' >"$WORK/report.json"
  if "$ROOT_DIR/scripts/verify-licenses.sh" "$WORK/missing.json" "$POLICY" "$WORK/report.json" >/dev/null 2>&1; then
    fail "missing SBOM was accepted"
  fi
  [[ ! -e "$WORK/report.json" ]] || fail "missing input retained a stale report"
  printf '{"schemaVersion":1,"allowedLicenses":[],"allowedExceptions":{}}' >"$WORK/bad-policy.json"
  if "$ROOT_DIR/scripts/verify-licenses.sh" "$WORK/bom.json" "$WORK/bad-policy.json" "$WORK/report.json" >/dev/null 2>&1; then
    fail "empty policy was accepted"
  fi
  printf 'PASS: license policy expression evaluation and fail-closed fixtures\n'
  exit 0
fi

command -v node >/dev/null 2>&1 || { printf 'Node.js is required for license verification\n' >&2; exit 1; }
SBOM=${1:-"$ROOT_DIR/target/easy-redis-sbom.json"}
POLICY=${2:-"$ROOT_DIR/config/license-allowlist.json"}
REPORT=${3:-"$ROOT_DIR/target/licenses/license-compliance.json"}
exec node "$ROOT_DIR/scripts/verify-licenses.js" "$SBOM" "$POLICY" "$REPORT"
