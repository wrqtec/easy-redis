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

# Resolve one checked-in baseline; never infer a moving SNAPSHOT or silently skip.
set -Eeuo pipefail
IFS=$'\n\t'

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
BASELINE_FILE="$ROOT_DIR/config/compatibility/api-baseline.properties"

fail() {
  printf 'API compatibility error: %s\n' "$1" >&2
  exit 1
}

[[ -f "$BASELINE_FILE" ]] || fail "missing baseline file: $BASELINE_FILE"
previous_version=
previous_group_id=
seen_version=0
seen_group=0
while IFS= read -r line || [[ -n "$line" ]]; do
  line="${line%$'\r'}"
  case "$line" in
    ''|'#'*)
      ;;
    previousVersion=*)
      ((seen_version == 0)) || fail "duplicate previousVersion"
      previous_version="${line#previousVersion=}"
      seen_version=1
      ;;
    previousGroupId=*)
      ((seen_group == 0)) || fail "duplicate previousGroupId"
      previous_group_id="${line#previousGroupId=}"
      seen_group=1
      ;;
    *)
      fail "unknown or malformed baseline entry: $line"
      ;;
  esac
done <"$BASELINE_FILE"
((seen_version == 1)) || fail "previousVersion is required"
((seen_group == 1)) || fail "previousGroupId is required (empty only for bootstrap)"

cd "$ROOT_DIR"
current_version="$(./mvnw --batch-mode --no-transfer-progress -q \
  -DforceStdout -Dexpression=project.version help:evaluate)"
current_version="${current_version//$'\r'/}"
version_pattern='^[0-9]+\.[0-9]+\.[0-9]+(-[A-Za-z0-9.-]+)?$'
[[ "$current_version" =~ $version_pattern && "$current_version" != *$'\n'* ]] || \
  fail "could not resolve one valid project version"

if [[ "$previous_version" == NONE ]]; then
  [[ -z "$previous_group_id" ]] || fail "bootstrap requires an empty previousGroupId"
  [[ "$current_version" == 2.0.0-SNAPSHOT || "$current_version" == 2.0.0 || \
    "$current_version" =~ ^2\.0\.0-RC[1-9][0-9]*$ ]] || \
    fail "NONE is permitted only for the first 2.0.0 SNAPSHOT/RC/GA release line"
  printf 'BOOTSTRAP: Revapi NOT RUN; no previous stable release exists (current=%s).\n' \
    "$current_version"
  exit 0
fi

[[ "$previous_version" =~ $version_pattern && "$previous_version" != *-SNAPSHOT ]] || \
  fail "previousVersion must identify a non-SNAPSHOT release"
[[ "$previous_group_id" =~ ^[A-Za-z0-9_.-]+$ ]] || \
  fail "a real baseline requires a valid previousGroupId"
[[ "$previous_group_id" != io.github.easyredis ]] || \
  fail "the development placeholder groupId cannot identify a public baseline"
[[ "$previous_version" != "$current_version" ]] || \
  fail "previousVersion must not equal the current version"
if [[ -n "${RELEASE_GROUP_ID:-}" && "$previous_group_id" != "$RELEASE_GROUP_ID" ]]; then
  fail "previousGroupId must match RELEASE_GROUP_ID in a release build"
fi

# Test support, build tests and examples are not published API artifacts. Compile
# only the explicit publication surface; Revapi still resolves every old artifact.
# ADR-30: the three Boot generation publication lines share this source of truth.
published_modules_file="$ROOT_DIR/config/release/published-modules.txt"
[[ -f "$published_modules_file" ]] || fail "missing published-module list: $published_modules_file"
published_modules="$(sed -e 's/#.*//' -e '/^[[:space:]]*$/d' "$published_modules_file" | paste -sd, -)"
[[ -n "$published_modules" ]] || fail "published-module list is empty"
printf 'API compatibility: current=%s, previous=%s:%s; Revapi is required.\n' \
  "$current_version" "$previous_group_id" "$previous_version"
# CI compiles with `clean verify` (not `install`), so reactor dependencies are not yet
# in ~/.m2. Install the publication closure without activating api-compatibility first
# so Revapi can resolve unpublished upstream dependencies from the local repository,
# then run Revapi on the published modules only (no -am below).
./mvnw --batch-mode --no-transfer-progress \
  -pl "$published_modules" \
  -am \
  -Dmaven.test.skip=true \
  install

./mvnw --batch-mode --no-transfer-progress \
  -pl "$published_modules" \
  -Papi-compatibility \
  -Drevapi.skip=false \
  -Drevapi.previousGroupId="$previous_group_id" \
  -Drevapi.previousVersion="$previous_version" \
  -Dmaven.test.skip=true \
  verify
printf 'PASS: Revapi API compatibility against %s:%s.\n' \
  "$previous_group_id" "$previous_version"
