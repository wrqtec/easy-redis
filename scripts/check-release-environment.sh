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

# Validate release coordinates and, with --signed, all required publishing secrets.
set -Eeuo pipefail
IFS=$'\n\t'

mode="${1:---artifacts}"
case "$mode" in
  --artifacts|--signed) ;;
  *) printf 'Usage: %s [--artifacts|--signed]\n' "$0" >&2; exit 2 ;;
esac

fail() {
  printf 'Release environment error: %s\n' "$1" >&2
  exit 1
}

require_nonempty() {
  local name="$1"
  local value="${!name-}"
  [[ -n "${value//[[:space:]]/}" ]] || fail "$name is missing or blank."
}

for name in RELEASE_OWNER RELEASE_GROUP_ID RELEASE_VERSION; do
  require_nonempty "$name"
done

if [[ "$RELEASE_OWNER" != "${GITHUB_REPOSITORY_OWNER:-$RELEASE_OWNER}" ]]; then
  fail "RELEASE_OWNER must equal the workflow repository owner (${GITHUB_REPOSITORY_OWNER:-unset})."
fi

[[ "$RELEASE_OWNER" =~ ^[A-Za-z0-9][A-Za-z0-9-]{0,38}$ ]] || \
  fail "RELEASE_OWNER must be a real GitHub owner (1-39 alphanumeric/hyphen characters)."
[[ "$RELEASE_OWNER" != "easyredis" ]] || \
  fail "RELEASE_OWNER=easyredis is the development placeholder."

[[ "$RELEASE_GROUP_ID" =~ ^[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z_][A-Za-z0-9_-]*)+$ ]] || \
  fail "RELEASE_GROUP_ID must be a dotted, valid Maven groupId."
[[ "$RELEASE_GROUP_ID" != "io.github.easyredis" ]] || \
  fail "RELEASE_GROUP_ID=io.github.easyredis is the development placeholder."

[[ "$RELEASE_VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+([.-][A-Za-z0-9][A-Za-z0-9.-]*)?$ ]] || \
  fail "RELEASE_VERSION must look like 1.2.3 or 1.2.3-RC1."
case "$RELEASE_VERSION" in
  *[sS][nN][aA][pP][sS][hH][oO][tT]*)
    fail "Snapshot versions must not enter a release workflow." ;;
esac

if [[ "$mode" == "--signed" ]]; then
  for name in GPG_PRIVATE_KEY MAVEN_GPG_PASSPHRASE CENTRAL_USERNAME CENTRAL_PASSWORD; do
    require_nonempty "$name"
  done
  [[ "$GPG_PRIVATE_KEY" == *"BEGIN PGP PRIVATE KEY BLOCK"* ]] || \
    fail "GPG_PRIVATE_KEY must contain an ASCII-armored private key."
fi

printf 'Release environment validated (%s); no credential values were printed.\n' "$mode"
