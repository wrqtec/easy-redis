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

# Hermetic fail-closed checks for release orchestration; not a real GPG signature.
set -Eeuo pipefail
IFS=$'\n\t'
ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/easy-redis-release-scripts.XXXXXX")"
trap 'rm -rf -- "$WORK"' EXIT

fail() { printf 'Release script test error: %s\n' "$1" >&2; exit 1; }
for script in verify-sbom.sh verify-signatures.sh verify-trivy.sh sign-sbom.sh check-release-environment.sh prepare-release.sh; do
  [[ "$(head -n 1 "$ROOT_DIR/scripts/$script")" == '#!/usr/bin/env bash' ]] || \
    fail "$script has an invalid shebang"
done

mkdir -p "$WORK/scripts" "$WORK/bin" "$WORK/module/target" "$WORK/target"
cp "$ROOT_DIR/scripts/verify-signatures.sh" "$WORK/scripts/"
cat >"$WORK/bin/gpg" <<'SH'
#!/usr/bin/env bash
exit 0
SH
chmod +x "$WORK/bin/gpg"
for artifact in "$WORK/module/target/app.jar" "$WORK/module/target/flattened-pom.xml" \
  "$WORK/target/easy-redis-sbom.json"; do
  printf 'test artifact\n' >"$artifact"
  printf 'test signature\n' >"$artifact.asc"
done
PATH="$WORK/bin:$PATH" "$WORK/scripts/verify-signatures.sh" >"$WORK/verify.log" || \
  fail "complete signed fixture was rejected"
grep -q '3 OpenPGP signatures (1 JARs, 1 POMs, one aggregate SBOM)' "$WORK/verify.log" || \
  fail "JAR/POM/SBOM were not all verified"
rm "$WORK/module/target/flattened-pom.xml.asc"
if PATH="$WORK/bin:$PATH" "$WORK/scripts/verify-signatures.sh" >/dev/null 2>&1; then
  fail "missing POM signature was accepted"
fi
printf 'test signature\n' >"$WORK/module/target/flattened-pom.xml.asc"
rm "$WORK/target/easy-redis-sbom.json.asc"
if PATH="$WORK/bin:$PATH" "$WORK/scripts/verify-signatures.sh" >/dev/null 2>&1; then
  fail "missing SBOM signature was accepted"
fi

cp "$ROOT_DIR/scripts/verify-trivy.sh" "$WORK/scripts/"
printf '{}\n' >"$WORK/target/easy-redis-sbom.json"
cat >"$WORK/bin/docker" <<'SH'
#!/usr/bin/env bash
set -euo pipefail
if [[ "$1" == info ]]; then
  exit 0
fi
printf '%s\n' "$*" >>"$DOCKER_LOG"
output=
while [[ $# -gt 0 ]]; do
  if [[ "$1" == --output ]]; then
    output=$2
    shift 2
  else
    shift
  fi
done
[[ -n "$output" ]] || exit 1
if [[ "${DOCKER_CREATE_REPORTS:-1}" == 1 ]]; then
  target="$WORK_ROOT/${output#/src/}"
  mkdir -p "$(dirname "$target")"
  printf '{"runs":[]}\n' >"$target"
fi
SH
chmod +x "$WORK/bin/docker"
export WORK_ROOT="$WORK" DOCKER_LOG="$WORK/docker.log"
if DOCKER_CREATE_REPORTS=0 PATH="$WORK/bin:$PATH" \
  "$WORK/scripts/verify-trivy.sh" target/easy-redis-sbom.json target/trivy >/dev/null 2>&1; then
  fail "Trivy wrapper accepted missing SARIF reports"
fi
PATH="$WORK/bin:$PATH" "$WORK/scripts/verify-trivy.sh" \
  target/easy-redis-sbom.json target/trivy >"$WORK/trivy.log" || \
  fail "complete Trivy fixture was rejected"
grep -q ' sbom ' "$WORK/docker.log" || fail "release SBOM scan was not invoked"
grep -q '/src/target/trivy/sbom.sarif /src/target/easy-redis-sbom.json' "$WORK/docker.log" || \
  fail "Trivy SBOM input/output paths are incorrect"

if env -u RELEASE_OWNER -u RELEASE_GROUP_ID -u RELEASE_VERSION \
  "$ROOT_DIR/scripts/check-release-environment.sh" --artifacts >/dev/null 2>&1; then
  fail "missing release coordinates were accepted"
fi
if RELEASE_OWNER=easyredis RELEASE_GROUP_ID=io.github.easyredis RELEASE_VERSION=1.0.0 \
  "$ROOT_DIR/scripts/check-release-environment.sh" --artifacts >/dev/null 2>&1; then
  fail "placeholder release coordinates were accepted"
fi
RELEASE_OWNER=real-owner RELEASE_GROUP_ID=io.github.realowner RELEASE_VERSION=1.0.0 \
  "$ROOT_DIR/scripts/check-release-environment.sh" --artifacts >"$WORK/environment.log" || \
  fail "valid artifact coordinates were rejected"
if RELEASE_OWNER=other-owner RELEASE_GROUP_ID=io.github.realowner RELEASE_VERSION=1.0.0 \
  GITHUB_REPOSITORY_OWNER=real-owner \
  "$ROOT_DIR/scripts/check-release-environment.sh" --artifacts >/dev/null 2>&1; then
  fail "owner mismatch with the workflow repository owner was accepted"
fi
if RELEASE_OWNER=real-owner RELEASE_GROUP_ID=io.github.realowner RELEASE_VERSION=1.0.0 \
  "$ROOT_DIR/scripts/check-release-environment.sh" --signed >/dev/null 2>&1; then
  fail "missing signing/publishing credentials were accepted"
fi
for workflow in pr nightly release; do
  grep -q 'scripts/verify-trivy.sh' "$ROOT_DIR/.github/workflows/$workflow.yml" || \
    fail "$workflow workflow does not wire Trivy"
done
printf 'PASS: release script shebangs, coordinate gates, signature coverage and Trivy workflow wiring are fail-closed.\n'
