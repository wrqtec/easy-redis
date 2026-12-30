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

# Verify that a separately built release contains exactly the attested bytes.
set -Eeuo pipefail
IFS=$'\n\t'

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
[[ $# -eq 1 ]] || {
  printf 'Usage: %s <sha256-manifest>\n' "$0" >&2
  exit 2
}
manifest="$1"
[[ -s "$manifest" ]] || {
  printf 'Artifact manifest is missing or empty: %s\n' "$manifest" >&2
  exit 1
}
command -v sha256sum >/dev/null 2>&1 || {
  printf 'sha256sum is required.\n' >&2
  exit 1
}

while IFS= read -r line; do
  # sha256sum prints '<hash> <mode><path>' where mode is ' ' (text, GNU/Linux)
  # or '*' (binary, e.g. Git Bash on Windows). Accept both, nothing else.
  [[ "$line" =~ ^[0-9a-f]{64}\ [\ *]\./([^/]+/target/[^/]+|target/(easy-redis-sbom.json|flattened-pom.xml))$ ]] || {
    printf 'Unsafe or unsupported manifest entry: %s\n' "$line" >&2
    exit 1
  }
  path="${line:66}"
  case "$path" in
    *..*|*/target/original-*.jar)
      printf 'Unsafe artifact path: %s\n' "$path" >&2
      exit 1
      ;;
  esac
done < "$manifest"

manifest="$(cd -- "$(dirname -- "$manifest")" && pwd)/$(basename -- "$manifest")"
cd "$ROOT_DIR"
sha256sum --check --strict "$manifest"
printf 'PASS: signed build matches every byte in %s.\n' "$manifest"
