--#!/usr/bin/env bash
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

# Validate an SBOM against the pinned official CycloneDX 1.6 JSON Schema.
set -Eeuo pipefail
IFS=$'\n\t'

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
SBOM_FILE="${1:-$ROOT_DIR/target/easy-redis-sbom.json}"
readonly SCHEMA_COMMIT="55343ba19dee1785acf1ce9191540d5fd7b590db"
readonly SCHEMA_SHA256="3e92dddbc30cf7f6a02b80f0942b1a4cfd4fb1c26f1dfc4310afa9d613cafb93"
readonly SPDX_SCHEMA_SHA256="baa9d3bd1ed57b6751b0887edead6b5063ff53ff7429cf85d476c6c94af0166e"
readonly JSF_SCHEMA_SHA256="8bae002c25e723db7ee1f26afde680ae1a2b1a8f6b4b4b0fd65dc3becb090aae"
readonly VALIDATOR_DIR="$ROOT_DIR/build-tools/sbom-validator"

fail() {
  printf 'SBOM validation error: %s\n' "$1" >&2
  exit 1
}

for command_name in curl env node npm mktemp; do
  command -v "$command_name" >/dev/null 2>&1 || \
    fail "required command '$command_name' is not installed."
done
[[ -f "$SBOM_FILE" ]] || fail "file not found: $SBOM_FILE"
[[ -s "$SBOM_FILE" ]] || fail "file is empty: $SBOM_FILE"

work_dir="$(mktemp -d "${TMPDIR:-/tmp}/easy-redis-sbom.XXXXXX")"
trap 'rm -rf -- "$work_dir"' EXIT
schema_file="$work_dir/bom-1.6.schema.json"
schema_base_url="https://raw.githubusercontent.com/CycloneDX/specification/${SCHEMA_COMMIT}/schema"

hash_file() {
  local digest
  if command -v sha256sum >/dev/null 2>&1; then
    digest="$(sha256sum "$1")"
  elif command -v shasum >/dev/null 2>&1; then
    digest="$(shasum -a 256 "$1")"
  else
    fail "sha256sum or shasum is required to authenticate the JSON Schemas."
  fi
  printf '%s\n' "${digest%% *}"
}

download_schema() {
  local name="$1"
  local expected_sha="$2"
  local destination="$work_dir/$name"
  local actual_sha
  curl --proto '=https' --tlsv1.2 --retry 3 --retry-all-errors \
    --fail --silent --show-error --location "$schema_base_url/$name" --output "$destination"
  actual_sha="$(hash_file "$destination")"
  [[ "$actual_sha" == "$expected_sha" ]] || \
    fail "$name SHA-256 mismatch; refusing unverified schema input."
}

download_schema 'bom-1.6.schema.json' "$SCHEMA_SHA256"
download_schema 'spdx.schema.json' "$SPDX_SCHEMA_SHA256"
download_schema 'jsf-0.82.schema.json' "$JSF_SCHEMA_SHA256"

# Do not expose release credentials to npm, Node or third-party validator code.
without_release_credentials() {
  env -u GPG_PRIVATE_KEY -u GPG_PASSPHRASE -u MAVEN_GPG_PASSPHRASE \
    -u CENTRAL_USERNAME -u CENTRAL_PASSWORD "$@"
}

# Basic release invariants supplement (rather than replace) full schema validation.
without_release_credentials env SBOM_TO_CHECK="$SBOM_FILE" \
  EXPECTED_RELEASE_GROUP="${RELEASE_GROUP_ID:-}" node - <<'NODE'
const fs = require('fs');
const file = process.env.SBOM_TO_CHECK;
let bom;
try {
  bom = JSON.parse(fs.readFileSync(file, 'utf8'));
} catch (error) {
  console.error(`SBOM validation error: invalid JSON in ${file}: ${error.message}`);
  process.exit(1);
}
function requireCondition(condition, message) {
  if (!condition) {
    console.error(`SBOM validation error: ${message}`);
    process.exit(1);
  }
}
requireCondition(bom.bomFormat === 'CycloneDX', 'bomFormat must be CycloneDX.');
requireCondition(bom.specVersion === '1.6', 'specVersion must be 1.6.');
requireCondition(Number.isInteger(bom.version) && bom.version > 0,
  'the document version must be a positive integer.');
// serialNumber is optional: the build omits it (includeBomSerialNumber=false) so the
// SBOM stays reproducible; when present it must be a valid UUID URN.
if (bom.serialNumber !== undefined) {
  requireCondition(/^urn:uuid:[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(bom.serialNumber || ''),
    'serialNumber must be a UUID URN when present.');
}
requireCondition(bom.metadata && typeof bom.metadata === 'object',
  'metadata must be an object.');
requireCondition(bom.metadata.component && typeof bom.metadata.component === 'object',
  'metadata.component must identify the aggregated project.');
requireCondition(Array.isArray(bom.components) && bom.components.length > 0,
  'components must be a non-empty array.');
const refs = new Set();
for (const [index, component] of bom.components.entries()) {
  requireCondition(component && typeof component === 'object',
    `components[${index}] must be an object.`);
  for (const field of ['bom-ref', 'type', 'name']) {
    requireCondition(typeof component[field] === 'string' && component[field].length > 0,
      `components[${index}].${field} must be a non-empty string.`);
  }
  requireCondition(!refs.has(component['bom-ref']),
    `duplicate component bom-ref: ${component['bom-ref']}`);
  refs.add(component['bom-ref']);
}
const expectedGroup = process.env.EXPECTED_RELEASE_GROUP;
if (expectedGroup) {
  requireCondition(bom.metadata.component.group === expectedGroup,
    `metadata.component.group must be the real release groupId (${expectedGroup}).`);
  const serialized = JSON.stringify(bom);
  requireCondition(!serialized.includes('pkg:maven/io.github.easyredis/'),
    'the release SBOM still contains development Maven coordinates.');
}
console.log(`Basic SBOM invariants passed (${bom.components.length} components).`);
NODE

[[ -f "$VALIDATOR_DIR/package.json" && -f "$VALIDATOR_DIR/package-lock.json" ]] || \
  fail "pinned validator package.json/package-lock.json are missing; refusing dynamic installation."

# npm ci is the only installation path: exact resolved versions and integrity
# hashes come from the committed lockfile, and lifecycle scripts are disabled.
# An offline cache miss or registry failure aborts validation; no fallback exists.
(
  cd -- "$VALIDATOR_DIR"
  without_release_credentials env \
    NPM_CONFIG_CACHE="$work_dir/npm-cache" \
    npm_config_cache="$work_dir/npm-cache" \
    NPM_CONFIG_UPDATE_NOTIFIER=false \
    npm ci --ignore-scripts --no-audit --no-fund --loglevel=error
)
ajv_bin="$VALIDATOR_DIR/node_modules/.bin/ajv"
[[ -x "$ajv_bin" ]] || fail "locked AJV installation is incomplete: $ajv_bin"

without_release_credentials "$ajv_bin" validate --spec=draft7 --strict=false -c ajv-formats \
  -s "$schema_file" \
  -r "$work_dir/spdx.schema.json" -r "$work_dir/jsf-0.82.schema.json" \
  -d "$SBOM_FILE"

printf 'SBOM validation passed: official CycloneDX 1.6 JSON Schema and release invariants.\n'
