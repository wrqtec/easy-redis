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

# Fail if any release JAR is unsigned or its OpenPGP signature does not verify.
set -Eeuo pipefail
IFS=$'\n\t'

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
command -v gpg >/dev/null 2>&1 || {
  printf 'Signature verification error: gpg is not installed.\n' >&2
  exit 1
}

verified=0
while IFS= read -r -d '' artifact; do
  signature="${artifact}.asc"
  if [[ ! -s "$signature" ]]; then
    printf 'Signature verification error: missing signature %s for %s\n' \
      "$signature" "$artifact" >&2
    exit 1
  fi
  printf 'Verifying %s\n' "$artifact"
  gpg --batch --verify "$signature" "$artifact"
  verified=$((verified + 1))
done < <(find "$ROOT_DIR" -type f -path '*/target/*.jar' \
  ! -name 'original-*.jar' -print0 | LC_ALL=C sort -z)

[[ "$verified" -gt 0 ]] || {
  printf 'Signature verification error: no release JARs found; refusing to report success.\n' >&2
  exit 1
}
printf 'PASS: verified OpenPGP signatures for %s release JARs.\n' "$verified"
