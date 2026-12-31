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

# Verify every release JAR/POM and the aggregate SBOM, not just a non-empty subset.
set -Eeuo pipefail
IFS=$'\n\t'

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
command -v gpg >/dev/null 2>&1 || {
  printf 'Signature verification error: gpg is not installed.\n' >&2
  exit 1
}

verified=0
jars=0
poms=0
verify_artifact() {
  local artifact="$1"
  local signature="${artifact}.asc"
  if [[ ! -s "$signature" ]]; then
    printf 'Signature verification error: missing signature %s for %s\n' \
      "$signature" "$artifact" >&2
    exit 1
  fi
  printf 'Verifying %s\n' "$artifact"
  gpg --batch --verify "$signature" "$artifact"
  verified=$((verified + 1))
}

while IFS= read -r -d '' artifact; do
  jars=$((jars + 1))
  verify_artifact "$artifact"
done < <(find "$ROOT_DIR" -type f -path '*/target/*.jar' \
  ! -name 'original-*.jar' -print0 | LC_ALL=C sort -z)

while IFS= read -r -d '' flattened; do
  target_dir="$(dirname -- "$flattened")"
  mapfile -d '' -t canonical_poms < <(
    find "$target_dir" -maxdepth 1 -type f -name '*.pom' -print0 | LC_ALL=C sort -z
  )
  [[ "${#canonical_poms[@]}" -eq 1 ]] || {
    printf 'Signature verification error: expected exactly one canonical POM in %s, found %s.\n' \
      "$target_dir" "${#canonical_poms[@]}" >&2
    exit 1
  }
  canonical_pom="${canonical_poms[0]}"
  cmp -s -- "$flattened" "$canonical_pom" || {
    printf 'Signature verification error: canonical POM %s differs from flattened POM %s.\n' \
      "$canonical_pom" "$flattened" >&2
    exit 1
  }
  poms=$((poms + 1))
  verify_artifact "$canonical_pom"
done < <(find "$ROOT_DIR" -type f -path '*/target/flattened-pom.xml' -print0 | LC_ALL=C sort -z)

[[ "$jars" -gt 0 && "$poms" -gt 0 ]] || {
  printf 'Signature verification error: release JAR/POM sets are incomplete (jars=%s, poms=%s).\n' \
    "$jars" "$poms" >&2
  exit 1
}

sbom="$ROOT_DIR/target/easy-redis-sbom.json"
[[ -s "$sbom" ]] || {
  printf 'Signature verification error: aggregate SBOM is missing: %s\n' "$sbom" >&2
  exit 1
}
verify_artifact "$sbom"
printf 'PASS: verified %s OpenPGP signatures (%s JARs, %s POMs, one aggregate SBOM).\n' \
  "$verified" "$jars" "$poms"
