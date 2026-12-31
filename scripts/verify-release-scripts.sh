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
for script in verify-sbom.sh verify-signatures.sh verify-trivy.sh verify-licenses.sh sign-sbom.sh check-release-environment.sh prepare-release.sh verify-api-compatibility.sh verify-artifact-manifest.sh verify-reproducible.sh verify-dependency-diff.sh verify-lettuce-compatibility.sh verify-upgrade-compatibility.sh; do
  [[ "$(head -n 1 "$ROOT_DIR/scripts/$script")" == '#!/usr/bin/env bash' ]] || \
    fail "$script has an invalid shebang"
done
for script in check-release-environment.sh prepare-release.sh sign-sbom.sh verify-api-compatibility.sh \
  verify-artifact-manifest.sh verify-licenses.sh verify-release-scripts.sh verify-reproducible.sh \
  verify-sbom.sh verify-signatures.sh verify-trivy.sh verify-upgrade-compatibility.sh; do
  index_entry="$(git -C "$ROOT_DIR" ls-files --stage -- "scripts/$script")"
  [[ "$index_entry" == 100755\ * ]] || \
    fail "$script is not tracked as executable; direct Linux CI invocation would fail"
done

mkdir -p "$WORK/scripts" "$WORK/bin" "$WORK/module/target" "$WORK/target"
if env -u ER512_OLD_REF -u ER512_NEW_REF \
  "$ROOT_DIR/scripts/verify-upgrade-compatibility.sh" >"$WORK/upgrade-missing-refs.log" 2>&1; then
  fail "upgrade compatibility accepted implicit HEAD^/HEAD revisions"
fi
grep -q 'moving-ref defaults are disabled' "$WORK/upgrade-missing-refs.log" || \
  fail "upgrade compatibility did not explain the required explicit revisions"
if ER512_OLD_REF=HEAD^ ER512_NEW_REF=HEAD \
  "$ROOT_DIR/scripts/verify-upgrade-compatibility.sh" >"$WORK/upgrade-symbolic-refs.log" 2>&1; then
  fail "upgrade compatibility accepted symbolic revisions"
fi
grep -q '40-character commit hashes' "$WORK/upgrade-symbolic-refs.log" || \
  fail "upgrade compatibility did not reject non-immutable revision selectors"
if ER512_OLD_REF="$(git -C "$ROOT_DIR" rev-parse HEAD)" \
  ER512_NEW_REF="$(git -C "$ROOT_DIR" rev-parse HEAD)" \
  "$ROOT_DIR/scripts/verify-upgrade-compatibility.sh" >"$WORK/upgrade-same.log" 2>&1; then
  fail "upgrade compatibility accepted the same old/new commit"
fi
if ER512_OLD_REF="$(git -C "$ROOT_DIR" rev-parse HEAD)" \
  ER512_NEW_REF="$(git -C "$ROOT_DIR" rev-parse 'HEAD^')" \
  "$ROOT_DIR/scripts/verify-upgrade-compatibility.sh" >"$WORK/upgrade-reversed.log" 2>&1; then
  fail "upgrade compatibility accepted a non-ancestor reverse commit pair"
fi
grep -qF 'old commit must be an ancestor of the new commit' "$WORK/upgrade-reversed.log" || \
  fail "upgrade compatibility did not explain the reversed commit rejection"
mkdir -p "$WORK/jdk8/bin"
cat >"$WORK/jdk8/bin/java" <<'SH'
#!/usr/bin/env bash
printf 'java version "1.8.0_171"\n' >&2
SH
chmod +x "$WORK/jdk8/bin/java"
if JAVA_HOME="$WORK/jdk8" ER512_OLD_REF="$(git -C "$ROOT_DIR" rev-parse 'HEAD^')" \
  ER512_NEW_REF="$(git -C "$ROOT_DIR" rev-parse HEAD)" \
  "$ROOT_DIR/scripts/verify-upgrade-compatibility.sh" >"$WORK/upgrade-jdk8.log" 2>&1; then
  fail "upgrade compatibility accepted a JDK 8 Maven runtime"
fi
grep -qF 'ER-512 requires JDK 17' "$WORK/upgrade-jdk8.log" || \
  fail "upgrade compatibility did not explain the JDK 17 requirement"
grep -qF 'CONSUMER="$RUN_DIR/new/source/src/it/upgrade-compatibility-consumer"' \
  "$ROOT_DIR/scripts/verify-upgrade-compatibility.sh" || \
  fail "upgrade compatibility must run the consumer from the immutable new archive"
grep -qF 'BOOT2_CONSUMER="$RUN_DIR/new/source/src/it/upgrade-compatibility-boot2-consumer"' \
  "$ROOT_DIR/scripts/verify-upgrade-compatibility.sh" || \
  fail "upgrade compatibility must compile the independent Boot 2 consumer from the new archive"
python "$ROOT_DIR/scripts/verify-upgrade-evidence.py" --self-test >"$WORK/upgrade-evidence.log" || \
  fail "upgrade evidence validator positive/negative self-tests failed"
cp "$ROOT_DIR/scripts/verify-signatures.sh" "$WORK/scripts/"
cat >"$WORK/bin/gpg" <<'SH'
#!/usr/bin/env bash
exit 0
SH
chmod +x "$WORK/bin/gpg"
for artifact in "$WORK/module/target/app.jar" "$WORK/module/target/app-1.0.0.pom" \
  "$WORK/target/easy-redis-sbom.json"; do
  printf 'test artifact\n' >"$artifact"
  printf 'test signature\n' >"$artifact.asc"
done
cp "$WORK/module/target/app-1.0.0.pom" "$WORK/module/target/flattened-pom.xml"
PATH="$WORK/bin:$PATH" "$WORK/scripts/verify-signatures.sh" >"$WORK/verify.log" || \
  fail "complete signed fixture was rejected"
grep -q '3 OpenPGP signatures (1 JARs, 1 POMs, one aggregate SBOM)' "$WORK/verify.log" || \
  fail "JAR/POM/SBOM were not all verified"
rm "$WORK/module/target/app-1.0.0.pom.asc"
if PATH="$WORK/bin:$PATH" "$WORK/scripts/verify-signatures.sh" >/dev/null 2>&1; then
  fail "missing canonical POM signature was accepted"
fi
printf 'test signature\n' >"$WORK/module/target/app-1.0.0.pom.asc"
printf 'divergent flattened bytes\n' >"$WORK/module/target/flattened-pom.xml"
if PATH="$WORK/bin:$PATH" "$WORK/scripts/verify-signatures.sh" >/dev/null 2>&1; then
  fail "divergent flattened POM bytes were accepted"
fi
cp "$WORK/module/target/app-1.0.0.pom" "$WORK/module/target/flattened-pom.xml"
rm "$WORK/module/target/app-1.0.0.pom"
if PATH="$WORK/bin:$PATH" "$WORK/scripts/verify-signatures.sh" >/dev/null 2>&1; then
  fail "missing canonical POM artifact was accepted"
fi
printf 'test artifact\n' >"$WORK/module/target/app-1.0.0.pom"
rm "$WORK/target/easy-redis-sbom.json.asc"
if PATH="$WORK/bin:$PATH" "$WORK/scripts/verify-signatures.sh" >/dev/null 2>&1; then
  fail "missing SBOM signature was accepted"
fi
python - "$ROOT_DIR/.github/workflows/release.yml" <<'PY'
import sys

workflow = open(sys.argv[1], encoding="utf-8").read()
signed = workflow.split("\n  release-signed:\n", 1)[1]
upload = signed.split("- name: Upload signed staging evidence", 1)[1].split("- name:", 1)[0]
assert "**/target/*.pom.asc" in upload, "signed staging evidence must upload canonical POM signatures"
assert "**/target/flattened-pom.xml.asc" not in upload, "maven-gpg-plugin does not produce flattened-pom.xml.asc"
PY

mkdir -p "$WORK/manifest-fixture/scripts" "$WORK/manifest-fixture/module-a/target" "$WORK/manifest-fixture/target"
cp "$ROOT_DIR/scripts/verify-artifact-manifest.sh" "$WORK/manifest-fixture/scripts/"
printf 'jar bytes\n' >"$WORK/manifest-fixture/module-a/target/a-1.0.0.jar"
printf 'module pom\n' >"$WORK/manifest-fixture/module-a/target/flattened-pom.xml"
printf 'root pom\n' >"$WORK/manifest-fixture/target/flattened-pom.xml"
printf '{"bomFormat":"CycloneDX"}\n' >"$WORK/manifest-fixture/target/easy-redis-sbom.json"
(
  cd "$WORK/manifest-fixture"
  sha256sum ./module-a/target/a-1.0.0.jar ./module-a/target/flattened-pom.xml \
    ./target/flattened-pom.xml ./target/easy-redis-sbom.json > good-manifest.sha256
  ./scripts/verify-artifact-manifest.sh good-manifest.sha256 > manifest-bin.log
  grep -q 'PASS: signed build matches' manifest-bin.log || fail "binary-mode manifest rejected"
  sed 's/ \*\.\//  .\//' good-manifest.sha256 > good-manifest-text.sha256
  ./scripts/verify-artifact-manifest.sh good-manifest-text.sha256 > manifest-text.log || \
    fail "text-mode manifest with root flattened-pom.xml rejected"
  grep -q 'PASS: signed build matches' manifest-text.log || fail "text-mode manifest check failed"
  printf '%s\n' "$(sed -n '3p' good-manifest.sha256)" > single-root.sha256
  ./scripts/verify-artifact-manifest.sh single-root.sha256 >/dev/null || \
    fail "single root flattened-pom.xml manifest entry was rejected"
  printf 'x\n' > traversal.txt
  (sha256sum traversal.txt | sed 's|traversal.txt|./../outside/target/evil.jar|') > traversal.sha256
  if ./scripts/verify-artifact-manifest.sh traversal.sha256 >/dev/null 2>&1; then
    fail "path traversal manifest entry was accepted"
  fi
  printf '%s  ./target/other.json\n' "0000000000000000000000000000000000000000000000000000000000000000" > root-other.sha256
  if ./scripts/verify-artifact-manifest.sh root-other.sha256 >/dev/null 2>&1; then
    fail "unexpected root target file in manifest was accepted"
  fi
  python -c '
import sys
line = open("good-manifest.sha256").readline()
ch = "0" if line[0] != "0" else "1"
open("tampered.sha256", "w").write(ch + line[1:])
'
  if ./scripts/verify-artifact-manifest.sh tampered.sha256 >/dev/null 2>&1; then
    fail "tampered sha256 entry was accepted"
  fi
)

cp "$ROOT_DIR/scripts/verify-trivy.sh" "$ROOT_DIR/scripts/verify-vex.py" "$WORK/scripts/"
mkdir -p "$WORK/docs/security"
cat >"$WORK/docs/security/easy-redis.openvex.json" <<'JSON'
{
  "@context": "https://openvex.dev/ns/v0.2.0",
  "@id": "urn:easy-redis:test-vex",
  "author": "Release script test",
  "timestamp": "2026-01-01T00:00:00Z",
  "version": 1,
  "statements": [{
    "vulnerability": {"name": "CVE-0000-0001"},
    "products": [{"@id": "pkg:maven/org.example/dependency@1.0.0"}],
    "status": "not_affected",
    "justification": "vulnerable_code_not_in_execute_path",
    "impact_statement": "Hermetic test fixture"
  }]
}
JSON
printf '{}\n' >"$WORK/target/easy-redis-sbom.json"
cat >"$WORK/bin/docker" <<'SH'
#!/usr/bin/env bash
set -euo pipefail
if [[ "$1" == info ]]; then
  exit 0
fi
invocation="$*"
printf '%s\n' "$invocation" >>"$DOCKER_LOG"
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
  if [[ "${DOCKER_FILTERED_REMAINING:-0}" == 1 && "$invocation" == *'--vex'* ]]; then
    printf '%s\n' '{"runs":[{"results":[{"ruleId":"CVE-0000-0001","locations":[{"message":{"text":"Java: org.example:dependency@1.0.0"}}]}]}]}' >"$target"
  elif [[ "$invocation" == *'--vex'* || "$invocation" == *'--scanners secret'* ]]; then
    printf '{"runs":[]}\n' >"$target"
  elif [[ "${DOCKER_RAW_UNEXPECTED:-0}" == 1 ]]; then
    printf '%s\n' '{"runs":[{"results":[{"ruleId":"CVE-0000-0002","locations":[{"message":{"text":"Java: org.example:unexpected@2.0.0"}}]}]}]}' >"$target"
  else
    printf '%s\n' '{"runs":[{"results":[{"ruleId":"CVE-0000-0001","locations":[{"message":{"text":"Java: org.example:dependency@1.0.0"}}]}]}]}' >"$target"
  fi
fi
if [[ "${DOCKER_RAW_FAILURE:-0}" == 1 && "$invocation" == *'--exit-code 0'* ]]; then
  exit 1
fi
if [[ "${DOCKER_SECRET_FAILURE:-0}" == 1 && "$invocation" == *'--scanners secret'* ]]; then
  exit 1
fi
if [[ "${DOCKER_SCAN_FAILURE:-0}" == 1 && "$invocation" == *'--exit-code 1'* \
  && "$invocation" != *'--scanners secret'* ]]; then
  exit 1
fi
SH
chmod +x "$WORK/bin/docker"
export WORK_ROOT="$WORK" DOCKER_LOG="$WORK/docker.log"
if DOCKER_CREATE_REPORTS=0 PATH="$WORK/bin:$PATH" \
  "$WORK/scripts/verify-trivy.sh" target/easy-redis-sbom.json target/trivy >/dev/null 2>&1; then
  fail "Trivy wrapper accepted missing SARIF reports"
fi
: >"$WORK/docker.log"
PATH="$WORK/bin:$PATH" "$WORK/scripts/verify-trivy.sh" \
  target/easy-redis-sbom.json target/trivy >"$WORK/trivy.log" || \
  fail "complete Trivy fixture was rejected"
grep -q ' sbom ' "$WORK/docker.log" || fail "release SBOM scan was not invoked"
grep -q '/src/target/trivy/sbom.sarif /src/target/easy-redis-sbom.json' "$WORK/docker.log" || \
  fail "Trivy SBOM input/output paths are incorrect"
[[ "$(grep -c -- '--exit-code 1' "$WORK/docker.log")" -eq 4 ]] || \
  fail "both VEX-filtered vulnerability scans and the secret/misconfig scans must return nonzero on findings"
[[ "$(grep -c -- '--vex /src/docs/security/easy-redis.openvex.json' "$WORK/docker.log")" -eq 2 ]] || \
  fail "both vulnerability scans must use the repository OpenVEX assessment"
grep -q -- '--scanners secret' "$WORK/docker.log" || fail "secret scan was not invoked"
grep -q -- '--scanners misconfig --severity HIGH,CRITICAL --exit-code 1' "$WORK/docker.log" || \
  fail "misconfig scan was not invoked with the vulnerability severity gate"
if grep -q -- '--scanners secret.*--severity' "$WORK/docker.log"; then
  fail "secret scan must not suppress lower-severity findings"
fi
: >"$WORK/docker.log"
if DOCKER_SCAN_FAILURE=1 PATH="$WORK/bin:$PATH" \
  "$WORK/scripts/verify-trivy.sh" target/easy-redis-sbom.json target/trivy >"$WORK/trivy-failure.log" 2>&1; then
  fail "Trivy wrapper accepted a HIGH/CRITICAL scanner failure"
fi
grep -q ' fs ' "$WORK/docker.log" || fail "filesystem scan was not invoked after a scanner failure"
grep -q ' sbom ' "$WORK/docker.log" || fail "filesystem failure prevented the release SBOM scan"
grep -q 'filesystem exit=0, SBOM exit=0, VEX filesystem exit=1, VEX SBOM exit=1, secret exit=0, misconfig exit=1, assessment exit=0' "$WORK/trivy-failure.log" || \
  fail "Trivy wrapper did not preserve all scanner exit statuses"
: >"$WORK/docker.log"
if DOCKER_SECRET_FAILURE=1 PATH="$WORK/bin:$PATH" \
  "$WORK/scripts/verify-trivy.sh" target/easy-redis-sbom.json target/trivy >"$WORK/trivy-secret.log" 2>&1; then
  fail "Trivy wrapper accepted a secret finding"
fi
grep -q 'secret exit=1, misconfig exit=0, assessment exit=0' "$WORK/trivy-secret.log" || \
  fail "Trivy wrapper did not isolate the secret scanner exit status"
: >"$WORK/docker.log"
if DOCKER_RAW_FAILURE=1 PATH="$WORK/bin:$PATH" \
  "$WORK/scripts/verify-trivy.sh" target/easy-redis-sbom.json target/trivy >/dev/null 2>&1; then
  fail "Trivy wrapper accepted a raw scanner operational failure"
fi
if DOCKER_RAW_UNEXPECTED=1 PATH="$WORK/bin:$PATH" \
  "$WORK/scripts/verify-trivy.sh" target/easy-redis-sbom.json target/trivy >"$WORK/trivy-unexpected.log" 2>&1; then
  fail "Trivy wrapper accepted an unassessed raw finding"
fi
grep -q 'unassessed raw finding: CVE-0000-0002' "$WORK/trivy-unexpected.log" || \
  fail "Trivy wrapper did not identify the unassessed raw finding"
if DOCKER_FILTERED_REMAINING=1 PATH="$WORK/bin:$PATH" \
  "$WORK/scripts/verify-trivy.sh" target/easy-redis-sbom.json target/trivy >"$WORK/trivy-filtered.log" 2>&1; then
  fail "Trivy wrapper accepted a finding which remained after VEX filtering"
fi
grep -q 'finding remains after VEX: CVE-0000-0001' "$WORK/trivy-filtered.log" || \
  fail "Trivy wrapper did not identify the finding which remained after VEX"
cp "$WORK/docs/security/easy-redis.openvex.json" "$WORK/docs/security/stale.openvex.json"
python - "$WORK/docs/security/stale.openvex.json" <<'PY'
import json
from pathlib import Path
import sys
path = Path(sys.argv[1])
document = json.loads(path.read_text(encoding="utf-8"))
document["statements"][0]["products"].append(
    {"@id": "pkg:maven/org.example/removed@0.9.0"}
)
path.write_text(json.dumps(document), encoding="utf-8")
PY
if PATH="$WORK/bin:$PATH" "$WORK/scripts/verify-trivy.sh" \
  target/easy-redis-sbom.json target/trivy docs/security/stale.openvex.json \
  >"$WORK/trivy-stale.log" 2>&1; then
  fail "Trivy wrapper accepted a stale VEX statement"
fi
grep -q 'stale VEX statement: CVE-0000-0001 pkg:maven/org.example/removed@0.9.0' \
  "$WORK/trivy-stale.log" || fail "Trivy wrapper did not identify the stale VEX statement"

"$ROOT_DIR/scripts/verify-licenses.sh" --self-test >"$WORK/licenses.log" || \
  fail "license policy self-tests failed"

if git -C "$ROOT_DIR" grep -n '<dependency>io\.github\.easyredis:' -- ':(glob)**/pom.xml'; then
  fail "dependency-analysis filters must follow the rewritten release groupId"
fi
if env -u RELEASE_OWNER -u RELEASE_GROUP_ID -u RELEASE_VERSION \
  "$ROOT_DIR/scripts/check-release-environment.sh" --artifacts >/dev/null 2>&1; then
  fail "missing release coordinates were accepted"
fi
if RELEASE_OWNER=easyredis RELEASE_GROUP_ID=io.github.easyredis RELEASE_VERSION=1.0.0 \
  "$ROOT_DIR/scripts/check-release-environment.sh" --artifacts >/dev/null 2>&1; then
  fail "placeholder release coordinates were accepted"
fi
RELEASE_OWNER=real-owner RELEASE_GROUP_ID=io.github.realowner RELEASE_VERSION=1.0.0 \
  GITHUB_REPOSITORY_OWNER=real-owner \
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
  grep -q 'scripts/verify-licenses.sh' "$ROOT_DIR/.github/workflows/$workflow.yml" || \
    fail "$workflow workflow does not wire the license policy"
  grep -q 'target/licenses/license-compliance.json' "$ROOT_DIR/.github/workflows/$workflow.yml" || \
    fail "$workflow workflow does not upload the license report"
  for report in fs.sarif fs.vex.sarif sbom.sarif sbom.vex.sarif secret.sarif misconfig.sarif; do
    grep -q "target/trivy/$report" "$ROOT_DIR/.github/workflows/$workflow.yml" || \
      fail "$workflow workflow does not retain the $report report"
  done
  if grep -q 'aquasecurity/trivy-action@' "$ROOT_DIR/.github/workflows/$workflow.yml"; then
    fail "$workflow workflow duplicates the digest-pinned Docker scanner with a second installer"
  fi
  python - "$ROOT_DIR/.github/workflows/$workflow.yml" <<'PY' || fail "Trivy wrapper must run after earlier scan failures"
from pathlib import Path
import sys
steps = Path(sys.argv[1]).read_text(encoding="utf-8").split("\n      - name:")
step = next((step for step in steps if "scripts/verify-trivy.sh" in step), "")
if "if: always()" not in step:
    raise SystemExit(1)
PY
  grep -q 'scripts/verify-api-compatibility.sh' "$ROOT_DIR/.github/workflows/$workflow.yml" || \
    fail "$workflow workflow does not wire API compatibility"
  grep -q 'scripts/verify-lettuce-compatibility.sh all' "$ROOT_DIR/.github/workflows/$workflow.yml" || \
    fail "$workflow workflow does not wire both Lettuce compatibility lines"
  for required in 'boot-generation-contract:' 'boot2-consumer' 'boot3-consumer' 'boot4-consumer' \
    'boot4-version-guard-consumer' 'examples/boot4-smoke' 'target/aot-verification/*/aot-runtime.log'; do
    grep -qF -- "$required" "$ROOT_DIR/.github/workflows/$workflow.yml" || \
      fail "$workflow workflow is missing Boot generation consumer/guard evidence: $required"
  done
done
[[ "$(grep -c 'scripts/verify-api-compatibility.sh' "$ROOT_DIR/.github/workflows/release.yml")" -ge 2 ]] || \
  fail "unsigned and signed release paths must both verify API compatibility"
for required in 'Verify effective deployment policy for every published module' \
  '-Dexpression=maven.deploy.skip' 'refusing incomplete staging'; do
  grep -qF -- "$required" "$ROOT_DIR/.github/workflows/release.yml" || \
    fail "release does not prove the effective deployment policy: $required"
done
for required in 'upgrade_old_commit:' 'upgrade_new_commit:' 'upgrade-compatibility:' \
  'EXPECTED_NEW_COMMIT: ${{ inputs.upgrade_new_commit }}' \
  'ER512_OLD_REF: ${{ inputs.upgrade_old_commit }}' \
  'ER512_NEW_REF: ${{ inputs.upgrade_new_commit }}' \
  './scripts/verify-upgrade-compatibility.sh' 'release-upgrade-compatibility-${{ inputs.version }}' \
  '- upgrade-compatibility'; do
  grep -qF -- "$required" "$ROOT_DIR/.github/workflows/release.yml" || \
    fail "release upgrade gate is not wired correctly: $required"
done
python - "$ROOT_DIR/.github/workflows/release.yml" <<'PY' || \
  fail "release reproducibility evidence does not include its hidden directory"
from pathlib import Path
import sys
steps = Path(sys.argv[1]).read_text(encoding="utf-8").split("\n      - name:")
step = next((step for step in steps if step.startswith(" Upload reproducibility manifests, diffs and logs")), "")
if "path: .reproducible-build" not in step or "include-hidden-files: true" not in step:
    raise SystemExit(1)
PY
python - "$ROOT_DIR/.github/workflows/release.yml" <<'PY' || \
  fail "release-signed manifest download must stay outside the Git worktree before prepare-release.sh"
from pathlib import Path
import sys
workflow = Path(sys.argv[1]).read_text(encoding="utf-8")
signed_block = workflow.split("\n  release-signed:\n", 1)[1]
steps = signed_block.split("\n      - name:")


def named(prefix):
    return next((step for step in steps if step.startswith(" " + prefix)), "")


def index_of(prefix):
    return next(i for i, step in enumerate(steps) if step.startswith(" " + prefix))


download = named("Download the attested reproducibility manifest")
if "path: ${{ runner.temp }}/release-reproducibility" not in download:
    raise SystemExit(1)
if index_of("Download the attested reproducibility manifest") >= index_of("Set the real groupId in all project and BOM references"):
    raise SystemExit(1)
for prefix in ("Match the signed build to the attested unsigned bytes",
               "Prove the deployed lifecycle reproduced the attested bytes"):
    body = named(prefix)
    attested = '"${{ runner.temp }}/release-reproducibility/first.sha256"'
    if attested not in body or ".reproducibility/first.sha256" in body.replace(attested, ""):
        raise SystemExit(1)
reports = named("Upload signed-build test reports")
if "if: always()" not in reports or "if-no-files-found: warn" not in reports:
    raise SystemExit(1)
PY
for required in '<goal>check</goal>' '<artifactId>revapi-java</artifactId>' \
  '<failOnUnresolvedArtifacts>true</failOnUnresolvedArtifacts>' \
  '<failOnUnresolvedDependencies>true</failOnUnresolvedDependencies>' \
  '${revapi.previousGroupId}:${project.artifactId}:${revapi.previousVersion}'; do
  grep -qF "$required" "$ROOT_DIR/pom.xml" || fail "Revapi is not fail-closed: $required"
done
if grep -q '<goal>analyze</goal>\|<oldGroupId>' "$ROOT_DIR/pom.xml"; then
  fail "Revapi uses an unsupported goal or oldGroupId parameter"
fi

api_root="$WORK/api-project"
mkdir -p "$api_root/scripts" "$api_root/config/compatibility" "$api_root/config/release"
cp "$ROOT_DIR/scripts/verify-api-compatibility.sh" "$api_root/scripts/"
cp "$ROOT_DIR/config/release/published-modules.txt" "$api_root/config/release/"
cat >"$api_root/mvnw" <<'SH'
#!/usr/bin/env bash
set -euo pipefail
printf '%s\n' "$*" >>"$API_MAVEN_LOG"
if [[ " $* " == *' help:evaluate '* ]]; then
  printf '%s\n' "$FAKE_PROJECT_VERSION"
  exit 0
fi
exit "${FAKE_MAVEN_STATUS:-0}"
SH
chmod +x "$api_root/mvnw" "$api_root/scripts/verify-api-compatibility.sh"
api_baseline="$api_root/config/compatibility/api-baseline.properties"
export API_MAVEN_LOG="$WORK/api-maven.log"
printf 'previousVersion=NONE\npreviousGroupId=\n' >"$api_baseline"
: >"$API_MAVEN_LOG"
FAKE_PROJECT_VERSION=2.0.0-SNAPSHOT "$api_root/scripts/verify-api-compatibility.sh" \
  >"$WORK/api-bootstrap.log" || fail "first SNAPSHOT bootstrap was rejected"
grep -q 'BOOTSTRAP: Revapi NOT RUN' "$WORK/api-bootstrap.log" || \
  fail "bootstrap did not explicitly report that Revapi was not run"
if grep -q -- '-Papi-compatibility' "$API_MAVEN_LOG"; then
  fail "bootstrap unexpectedly invoked Revapi"
fi
FAKE_PROJECT_VERSION=2.0.0 "$api_root/scripts/verify-api-compatibility.sh" >/dev/null || \
  fail "first 2.0.0 release bootstrap was rejected"
: >"$API_MAVEN_LOG"
FAKE_PROJECT_VERSION=2.0.0-RC12 "$api_root/scripts/verify-api-compatibility.sh" \
  >"$WORK/api-bootstrap-rc.log" || fail "a later RC of the first 2.0.0 release was rejected"
grep -q 'BOOTSTRAP: Revapi NOT RUN' "$WORK/api-bootstrap-rc.log" || \
  fail "first-release RC did not explicitly report that Revapi was not run"
if grep -q -- '-Papi-compatibility' "$API_MAVEN_LOG"; then
  fail "first-release RC unexpectedly invoked Revapi"
fi
for invalid_version in 2.0.0-RC0 2.0.0-beta 2.0.1; do
  if FAKE_PROJECT_VERSION="$invalid_version" "$api_root/scripts/verify-api-compatibility.sh" >/dev/null 2>&1; then
    fail "an unrelated or invalid version reused the NONE bootstrap: $invalid_version"
  fi
done
printf 'previousVersion=NONE\n' >"$api_baseline"
if FAKE_PROJECT_VERSION=2.0.0-SNAPSHOT "$api_root/scripts/verify-api-compatibility.sh" >/dev/null 2>&1; then
  fail "an incomplete API baseline was accepted"
fi
printf 'previousVersion=2.0\npreviousGroupId=io.github.realowner\n' >"$api_baseline"
if FAKE_PROJECT_VERSION=2.0.1 "$api_root/scripts/verify-api-compatibility.sh" >/dev/null 2>&1; then
  fail "an invalid previous version was accepted"
fi
printf 'previousVersion=2.0.0\npreviousGroupId=io.github.realowner\n' >"$api_baseline"
: >"$API_MAVEN_LOG"
# Isolate this fixture from the real groupId exported by release.yml.
FAKE_PROJECT_VERSION=2.0.1 RELEASE_GROUP_ID=io.github.realowner \
  "$api_root/scripts/verify-api-compatibility.sh" \
  >"$WORK/api-real.log" || fail "a real API baseline was rejected"
grep -q -- '-Papi-compatibility' "$API_MAVEN_LOG" || fail "a real baseline did not invoke Revapi"
grep -q -- '-Drevapi.previousGroupId=io.github.realowner' "$API_MAVEN_LOG" || \
  fail "Revapi did not receive the old groupId"
for module in easy-redis-autoconfigure-boot2 easy-redis-spring-boot2-starter \
  easy-redis-autoconfigure-boot3 easy-redis-spring-boot3-starter \
  easy-redis-autoconfigure-boot4 easy-redis-spring-boot4-starter; do
  grep -q -- "$module" "$API_MAVEN_LOG" || fail "API compatibility omits $module"
done
grep -q -- '-Drevapi.previousVersion=2.0.0' "$API_MAVEN_LOG" || \
  fail "Revapi did not receive the old version"
grep -q -- '-Dmaven.test.skip=true' "$API_MAVEN_LOG" || \
  fail "the static API check unexpectedly requires test compilation"
grep -q -- '-am' "$API_MAVEN_LOG" || \
  fail "API pre-install must build the reactor dependency closure without listing unpublished modules"
grep -q -- '-DskipTests=true' "$API_MAVEN_LOG" || \
  fail "API pre-install must use -DskipTests (not maven.test.skip) so reactor test-jars are installed for consumers"
if grep -q 'easy-redis-build-tests\|easy-redis-test-support\|examples/' "$API_MAVEN_LOG"; then
  fail "the API check includes unpublished modules"
fi
if FAKE_PROJECT_VERSION=2.0.1 FAKE_MAVEN_STATUS=1 RELEASE_GROUP_ID=io.github.realowner \
  "$api_root/scripts/verify-api-compatibility.sh" >/dev/null 2>&1; then
  fail "a Revapi/Maven failure was swallowed"
fi
if FAKE_PROJECT_VERSION=2.0.1 RELEASE_GROUP_ID=io.github.otherowner \
  "$api_root/scripts/verify-api-compatibility.sh" >/dev/null 2>&1; then
  fail "a release groupId mismatch was accepted"
fi
if FAKE_PROJECT_VERSION=2.0.0 RELEASE_GROUP_ID=io.github.realowner \
  "$api_root/scripts/verify-api-compatibility.sh" >/dev/null 2>&1; then
  fail "self-comparison with the current release was accepted"
fi

"$ROOT_DIR/scripts/verify-dependency-diff.sh" --self-test >"$WORK/dependency-review.log" || \
  fail "dependency graph review self-tests failed"
for required in 'dependency-review:' 'github.event.pull_request.base.sha' \
  "github.event_name == 'pull_request' && github.sha" 'verify-dependency-diff.sh --self-test' \
  '--base-dir "$GITHUB_WORKSPACE/dependency-base"' \
  '--head-dir "$GITHUB_WORKSPACE/dependency-head"' 'Upload dependency graph evidence' 'if: always()'; do
  grep -qF -- "$required" "$ROOT_DIR/.github/workflows/pr.yml" || \
    fail "PR dependency review is not wired correctly: $required"
done
# Hermetic behavioral tests of compatibility revision selection after versions:set.
lettuce_version_root="$WORK/lettuce-version"
mkdir -p "$lettuce_version_root"
sed -n '/# BEGIN RELEASE_LETTUCE_VERSION_SELECTION/,/# END RELEASE_LETTUCE_VERSION_SELECTION/p' \
  "$ROOT_DIR/scripts/verify-lettuce-compatibility.sh" > "$lettuce_version_root/block.sh"
grep -q 'resolved_compat_revision' "$lettuce_version_root/block.sh" || \
  fail "lettuce compatibility version selection block is missing"
grep -q '"-Drevision=$compat_revision" -DskipTests clean install' \
  "$ROOT_DIR/scripts/verify-lettuce-compatibility.sh" || \
  fail "producer install must use the resolved compatibility revision"
cat > "$lettuce_version_root/mvnw" <<'MOCK'
#!/usr/bin/env bash
for arg in "$@"; do
  case "$arg" in
    -Drevision=*)
      if [[ "${MOCK_REVISION_HONORED:-0}" == "1" ]]; then
        printf '%s' "${arg#-Drevision=}"
      else
        printf '%s' "$MOCK_PROJECT_VERSION"
      fi
      exit 0 ;;
  esac
done
printf '%s' "$MOCK_PROJECT_VERSION"
MOCK
chmod +x "$lettuce_version_root/mvnw"
run_lettuce_version_block() {
  local version=$1 honored=$2
  (cd "$lettuce_version_root" && \
    MOCK_PROJECT_VERSION="$version" MOCK_REVISION_HONORED="$honored" \
    bash -c 'project_version="$MOCK_PROJECT_VERSION"; source ./block.sh; printf "%s|%s" "$project_version" "$compat_revision"')
}
[[ "$(run_lettuce_version_block '2.0.0-SNAPSHOT' 1)" == '2.0.0-SNAPSHOT|2.0.0-lettuce-compat-SNAPSHOT' ]] || \
  fail "SNAPSHOT POM compatibility version must use an isolated lettuce-compat revision"
[[ "$(run_lettuce_version_block '2.0.0-RC16' 1)" == '2.0.0-RC16|2.0.0-RC16-lettuce-compat-SNAPSHOT' ]] || \
  fail "revision-property RC POM must still use isolated lettuce-compat revision"
[[ "$(run_lettuce_version_block '2.0.0-RC16' 0)" == '2.0.0-RC16|2.0.0-RC16' ]] || \
  fail "literal release POM must install and consume the same literal version after versions:set"

# Hermetic test of prepare-release.sh Git cleanliness guard (ER-538): guard stays strict.
guard_root="$WORK/git-guard"
guard_script="$WORK/git-guard-block.sh"
mkdir -p "$guard_root"
sed -n '/^if git rev-parse --is-inside-work-tree/,/^fi$/p' \
  "$ROOT_DIR/scripts/prepare-release.sh" > "$guard_script"
grep -q 'git status --short' "$guard_script" || fail "prepare-release.sh dirty worktree guard missing"
grep -q 'Refusing to rewrite coordinates in a dirty Git worktree.' "$ROOT_DIR/scripts/prepare-release.sh" || \
  fail "prepare-release.sh dirty worktree fail-closed message missing"
(
  cd "$guard_root"
  git init -q
  git config core.autocrlf false
  git config user.email release-guard@example.invalid
  git config user.name release-guard
  git config commit.gpgsign false
  printf 'clean\n' > tracked.txt
  git add tracked.txt
  git commit -qm init
  git tag -a v9.9.9-RC99 -m test
  run_guard() {
    RELEASE_VERSION=9.9.9-RC99 bash -e "$guard_script"
  }
  run_guard >/dev/null 2>&1 || fail "clean tag checkout was rejected by dirty worktree guard"
  mkdir -p .reproducibility
  printf 'manifest\n' > .reproducibility/first.sha256
  if run_guard > "$WORK/guard-untracked.log" 2>&1; then
    fail "untracked .reproducibility in worktree must fail closed"
  fi
  grep -q 'Refusing to rewrite coordinates in a dirty Git worktree.' "$WORK/guard-untracked.log" || \
    fail "untracked manifest failure did not come from dirty worktree guard"
  rm -rf .reproducibility
  printf 'modified\n' >> tracked.txt
  if run_guard >/dev/null 2>&1; then
    fail "modified tracked file must fail closed in dirty worktree guard"
  fi
  git checkout -- tracked.txt
  run_guard >/dev/null 2>&1 || fail "restored clean tag checkout was rejected by dirty worktree guard"
)
# ER-539: release-signed must still emit the exact unsigned aggregate SBOM despite
# Central Publishing's DeployLifecycleParticipant marking maven-deploy-plugin skip=true.
python - "$ROOT_DIR/pom.xml" <<'PY' || fail "release-signed aggregate SBOM configuration is incomplete"
import sys
import xml.etree.ElementTree as ET

ns = {"m": "http://maven.apache.org/POM/4.0.0"}
root = ET.parse(sys.argv[1]).getroot()
profiles = root.findall("m:profiles/m:profile", ns)

def execution(profile_id):
    profile = next((p for p in profiles if p.findtext("m:id", namespaces=ns) == profile_id), None)
    if profile is None:
        raise SystemExit("missing profile " + profile_id)
    for plugin in profile.findall("m:build/m:plugins/m:plugin", ns):
        if plugin.findtext("m:artifactId", namespaces=ns) == "cyclonedx-maven-plugin":
            for ex in plugin.findall("m:executions/m:execution", ns):
                if ex.findtext("m:id", namespaces=ns) == "make-aggregate-bom":
                    return ex
    raise SystemExit("missing make-aggregate-bom in " + profile_id)

unsigned_ex = execution("release-artifacts")
if unsigned_ex.findtext("m:phase", namespaces=ns) != "verify":
    raise SystemExit("unsigned aggregate BOM must bind to verify")
if unsigned_ex.find("m:configuration/m:skipNotDeployed", ns) is not None:
    raise SystemExit("unsigned SBOM skipNotDeployed must keep its default so non-deployed modules stay excluded")

signed_ex = execution("release-signed")
if signed_ex.find("m:phase", ns) is not None or signed_ex.find("m:goals", ns) is not None:
    raise SystemExit("release-signed must merge into the release-artifacts execution instead of redefining it")
cfg = signed_ex.find("m:configuration", ns)
if cfg is None or cfg.findtext("m:skipNotDeployed", namespaces=ns) != "false":
    raise SystemExit("release-signed must set skipNotDeployed=false against Central Publishing deploy skip")
excluded = [e.text for e in cfg.findall("m:excludeArtifactId/*", ns)]
if excluded != ["easy-redis-test-support"]:
    raise SystemExit("release-signed must exclude exactly easy-redis-test-support from the aggregate SBOM")

# ER-543: Central Portal rejects any bundled file without a matching .asc. Attached
# module SBOMs are renamed by central-publishing to <artifactId>-<version>-cyclonedx.json
# with no companion .asc, so CycloneDX files must be written but never attached.
skip_attach = unsigned_ex.findtext("m:configuration/m:skipAttach", namespaces=ns)
if skip_attach != "true":
    raise SystemExit("cyclonedx make-aggregate-bom must set skipAttach=true to keep unsigned cyclonedx.json out of Central bundles")
if signed_ex.find("m:configuration/m:skipAttach", ns) is not None:
    raise SystemExit("release-signed must inherit skipAttach=true from release-artifacts without overriding it")

# Central Portal requires non-empty developers metadata in every flattened POM.
developers = root.findall("m:developers/m:developer", ns)
if not developers:
    raise SystemExit("root POM must declare developers so every flattened POM passes Central metadata validation")
for dev in developers:
    if not (dev.findtext("m:id", namespaces=ns) and dev.findtext("m:name", namespaces=ns)):
        raise SystemExit("each developer entry must provide id and name for Central metadata validation")
PY
printf 'PASS: release orchestration, signatures, Trivy, license policy, API compatibility, dependency review and Lettuce workflow wiring are fail-closed.\n'
