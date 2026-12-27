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

# Replace the development groupId in an ephemeral release checkout.
set -Eeuo pipefail
IFS=$'\n\t'

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"
./scripts/check-release-environment.sh --artifacts

readonly DEVELOPMENT_GROUP_ID="io.github.easyredis"
readonly VERSIONS_PLUGIN="org.codehaus.mojo:versions-maven-plugin:2.18.0"

# A release always builds an existing, immutable v<version> tag in CI. Source
# archive users can still run this script locally, where no Git metadata exists.
if git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
  [[ -z "$(git status --short)" ]] || {
    printf 'Refusing to rewrite coordinates in a dirty Git worktree.\n' >&2
    exit 1
  }
  tag="v${RELEASE_VERSION}"
  git cat-file -e "${tag}^{commit}" 2>/dev/null || {
    printf 'Required release tag %s does not exist in this checkout.\n' "$tag" >&2
    exit 1
  }
  head_commit="$(git rev-parse HEAD)"
  tag_commit="$(git rev-list -n 1 "$tag")"
  [[ "$head_commit" == "$tag_commit" ]] || {
    printf 'HEAD (%s) does not match release tag %s (%s).\n' \
      "$head_commit" "$tag" "$tag_commit" >&2
    exit 1
  }
fi

printf 'Setting release version with %s:set (exact plugin version).\n' "$VERSIONS_PLUGIN"
command -v node >/dev/null 2>&1 || {
  printf 'Node.js is required for the scoped groupId rewrite.\n' >&2
  exit 1
}
development_version="$(./mvnw --batch-mode --no-transfer-progress -q \
  -DforceStdout -Dexpression=project.version help:evaluate)"
development_version="${development_version//$'\r'/}"
[[ -n "$development_version" ]] || {
  printf 'Could not resolve the development project version.\n' >&2
  exit 1
}
./mvnw --batch-mode --no-transfer-progress \
  "${VERSIONS_PLUGIN}:set" \
  -DgroupId="$DEVELOPMENT_GROUP_ID" \
  -DartifactId='*' \
  -DnewVersion="$RELEASE_VERSION" \
  -DprocessAllModules=true \
  -DupdateMatchingVersions=true \
  -DupdateBuildOutputTimestampPolicy=never \
  -DgenerateBackupPoms=false

# versions:set 2.18.0 cannot rename groupIds. Rename only exact project
# coordinates, including standalone Invoker POMs, and fail if any remain.
node ./scripts/set-release-group.js "$ROOT_DIR" "$DEVELOPMENT_GROUP_ID" \
  "$RELEASE_GROUP_ID" "$development_version" "$RELEASE_VERSION"

# Check every module, parent and BOM reference, not just the root coordinate.
if grep -R -n --include='pom.xml' "<groupId>${DEVELOPMENT_GROUP_ID}</groupId>" .; then
  printf 'Development groupId remains in one or more module/BOM references.\n' >&2
  exit 1
fi

actual_group="$(./mvnw --quiet --batch-mode --no-transfer-progress \
  -Dexpression=project.groupId -DforceStdout help:evaluate)"
actual_group="${actual_group//$'\r'/}"
actual_version="$(./mvnw --quiet --batch-mode --no-transfer-progress \
  -Dexpression=project.version -DforceStdout help:evaluate)"
actual_version="${actual_version//$'\r'/}"
[[ "$actual_group" == "$RELEASE_GROUP_ID" ]] || {
  printf 'Coordinate verification failed: expected groupId %s, got %s.\n' \
    "$RELEASE_GROUP_ID" "$actual_group" >&2
  exit 1
}
[[ "$actual_version" == "$RELEASE_VERSION" ]] || {
  printf 'Coordinate verification failed: expected version %s, got %s.\n' \
    "$RELEASE_VERSION" "$actual_version" >&2
  exit 1
}

printf 'Release coordinates verified: groupId=%s, version=%s, owner=%s.\n' \
  "$RELEASE_GROUP_ID" "$RELEASE_VERSION" "$RELEASE_OWNER"
