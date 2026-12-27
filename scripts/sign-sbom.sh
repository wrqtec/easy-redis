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

# Sign the aggregate SBOM without exposing its key passphrase in process arguments.
set -Eeuo pipefail
IFS=$'\n\t'

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
SBOM="$ROOT_DIR/target/easy-redis-sbom.json"
SIGNATURE="$SBOM.asc"

[[ -s "$SBOM" ]] || {
  printf 'SBOM signing error: %s does not exist.\n' "$SBOM" >&2
  exit 1
}
command -v gpg >/dev/null 2>&1 || {
  printf 'SBOM signing error: gpg is not installed.\n' >&2
  exit 1
}
[[ -n "${MAVEN_GPG_PASSPHRASE:-}" ]] || {
  printf 'SBOM signing error: MAVEN_GPG_PASSPHRASE is required.\n' >&2
  exit 1
}

gpg_args=(--batch --yes --pinentry-mode loopback --passphrase-fd 0 --armor --detach-sign)
if [[ -n "${MAVEN_GPG_KEY_ID:-}" ]]; then
  gpg_args+=(--local-user "$MAVEN_GPG_KEY_ID")
fi
printf '%s' "$MAVEN_GPG_PASSPHRASE" | gpg "${gpg_args[@]}" --output "$SIGNATURE" "$SBOM"
gpg --batch --verify "$SIGNATURE" "$SBOM"
printf 'PASS: signed and verified the aggregate CycloneDX SBOM.\n'
