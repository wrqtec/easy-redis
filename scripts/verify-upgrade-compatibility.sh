#!/usr/bin/env bash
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

set -euo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
MVN=${MVN:-mvn}
if [[ -z "${ER512_OLD_REF:-}" || -z "${ER512_NEW_REF:-}" ]]; then
  echo "ER512_OLD_REF and ER512_NEW_REF must both be set to full commit hashes; moving-ref defaults are disabled." >&2
  exit 1
fi
if [[ ! "$ER512_OLD_REF" =~ ^[0-9a-fA-F]{40}$ || ! "$ER512_NEW_REF" =~ ^[0-9a-fA-F]{40}$ ]]; then
  echo "ER512_OLD_REF and ER512_NEW_REF must be 40-character commit hashes, not symbolic or abbreviated refs." >&2
  exit 1
fi
OLD_REF="$ER512_OLD_REF"
NEW_REF="$ER512_NEW_REF"

for command in git docker "$MVN"; do
    if ! command -v "$command" >/dev/null 2>&1; then
        printf 'Upgrade compatibility error: required command is unavailable: %s\n' "$command" >&2
        exit 1
    fi
done
if [[ -z ${JAVA_HOME:-} || ! -x "$JAVA_HOME/bin/java" ]]; then
    printf 'Upgrade compatibility error: JAVA_HOME must point to JDK 17.\n' >&2
    exit 1
fi
python_works() {
    "$1" -c 'import sys; assert sys.version_info >= (3, 9)' >/dev/null 2>&1
}
if [[ -n ${PYTHON:-} ]]; then
    PYTHON_BIN=$PYTHON
elif command -v python3 >/dev/null 2>&1 && python_works python3; then
    PYTHON_BIN=python3
elif command -v python >/dev/null 2>&1 && python_works python; then
    PYTHON_BIN=python
else
    printf 'Upgrade compatibility error: Python 3 is required for report validation.\n' >&2
    exit 1
fi
if ! python_works "$PYTHON_BIN"; then
    printf 'Upgrade compatibility error: selected Python is not executable: %s\n' "$PYTHON_BIN" >&2
    exit 1
fi

JAVA_SPEC=$("$JAVA_HOME/bin/java" -XshowSettings:properties -version 2>&1 | while IFS= read -r line; do
    case "$line" in
        *java.specification.version*) printf '%s\n' "$line" ;;
    esac
done)
if [[ $JAVA_SPEC != *"17"* ]]; then
    printf 'Upgrade compatibility error: JDK 17 is required, found: %s\n' "$JAVA_SPEC" >&2
    exit 1
fi
docker info >/dev/null

OLD_COMMIT=$(git -C "$ROOT" rev-parse --verify "$OLD_REF^{commit}")
NEW_COMMIT=$(git -C "$ROOT" rev-parse --verify "$NEW_REF^{commit}")
if [[ $OLD_COMMIT == "$NEW_COMMIT" ]]; then
    printf 'Upgrade compatibility error: old and new refs must resolve to different commits: %s\n' "$OLD_COMMIT" >&2
    exit 1
fi
case $OLD_COMMIT$NEW_COMMIT in
    *[!0-9a-f]*) printf 'Upgrade compatibility error: invalid resolved commit.\n' >&2; exit 1 ;;
esac

RUN_ID=$(date -u +%Y%m%dT%H%M%SZ)-$$
OLD_REVISION=er512-old-${OLD_COMMIT:0:12}-$RUN_ID
NEW_REVISION=er512-new-${NEW_COMMIT:0:12}-$RUN_ID
EVIDENCE_ROOT="$ROOT/target/upgrade-compatibility"
RUN_DIR="$EVIDENCE_ROOT/$RUN_ID"
if [[ -e $RUN_DIR ]]; then
    printf 'Upgrade compatibility error: evidence directory already exists: %s\n' "$RUN_DIR" >&2
    exit 1
fi
mkdir -p "$RUN_DIR" "$EVIDENCE_ROOT"
printf '%s\n' "$RUN_ID" >"$EVIDENCE_ROOT/latest.tmp"
mv "$EVIDENCE_ROOT/latest.tmp" "$EVIDENCE_ROOT/latest"
exec > >(tee "$RUN_DIR/gate.log") 2>&1

STATUS=FAIL
trap 'status=$?; if [[ $status -ne 0 ]]; then printf "status=FAIL\nexitCode=%s\nfailedCommand=%s\n" "$status" "$BASH_COMMAND" >"$RUN_DIR/result.properties"; printf "Upgrade compatibility FAIL: command [%s] exited %s; evidence: %s\n" "$BASH_COMMAND" "$status" "$RUN_DIR" >&2; fi' EXIT

native_path() {
    if command -v cygpath >/dev/null 2>&1; then
        cygpath -m "$1"
    else
        printf '%s\n' "$1"
    fi
}

run_logged() {
    local log=$1
    shift
    printf 'RUN: %s\n' "$*"
    if ! "$@" >"$log" 2>&1; then
        cat "$log"
        return 1
    fi
}

printf 'ER-512 Git-revision compatibility acceptance\noldRef=%s\noldCommit=%s\nnewRef=%s\nnewCommit=%s\noldRevision=%s\nnewRevision=%s\nevidence=%s\n' \
    "$OLD_REF" "$OLD_COMMIT" "$NEW_REF" "$NEW_COMMIT" "$OLD_REVISION" "$NEW_REVISION" "$RUN_DIR"
{
    printf 'oldRef=%s\noldCommit=%s\nnewRef=%s\nnewCommit=%s\n' "$OLD_REF" "$OLD_COMMIT" "$NEW_REF" "$NEW_COMMIT"
    printf 'oldRevision=%s\nnewRevision=%s\n' "$OLD_REVISION" "$NEW_REVISION"
    printf 'javaHome=%s\njavaSpecification=%s\n' "$JAVA_HOME" "$JAVA_SPEC"
    printf 'workerCompiledAgainst=new\nredisTopology=STANDALONE\nartifactKind=GIT_REVISION_NOT_RELEASE\n'
} >"$RUN_DIR/environment.properties"

for side in old new; do
    if [[ $side == old ]]; then
        commit=$OLD_COMMIT
        revision=$OLD_REVISION
    else
        commit=$NEW_COMMIT
        revision=$NEW_REVISION
    fi
    source_dir="$RUN_DIR/$side/source"
    repository="$RUN_DIR/$side/repository"
    mkdir -p "$source_dir" "$repository"
    git -C "$ROOT" archive --format=tar "$commit" | tar -xf - -C "$source_dir"
    printf '%s  %s\n' "$(git -C "$ROOT" rev-parse "$commit^{tree}")" "$side" >"$RUN_DIR/$side/git-tree.txt"
    run_logged "$RUN_DIR/$side/build.log" "$MVN" -f "$source_dir/pom.xml" \
        "-Dmaven.repo.local=$repository" "-Drevision=$revision" \
        -DskipTests -DskipITs -Dinvoker.skip=true -Dgpg.skip=true install
    run_logged "$RUN_DIR/$side/installed-artifacts.log" "$MVN" -f "$source_dir/pom.xml" \
        "-Dmaven.repo.local=$repository" "-Drevision=$revision" \
        -DskipTests -DskipITs -Dinvoker.skip=true -Dgpg.skip=true help:evaluate \
        -Dexpression=project.version -DforceStdout
done

CONSUMER="$RUN_DIR/new/source/src/it/upgrade-compatibility-consumer"
NEW_REPOSITORY="$RUN_DIR/new/repository"
OLD_REPOSITORY="$RUN_DIR/old/repository"
OLD_CLASSPATH="$RUN_DIR/old/test-classpath.txt"
NEW_CLASSPATH="$RUN_DIR/new/test-classpath.txt"
REPORT_GLOB="$CONSUMER/target/surefire-reports/TEST-*UpgradeCompatibilityIT.xml"
rm -f $REPORT_GLOB

run_logged "$RUN_DIR/new/consumer-test-compile.log" "$MVN" -f "$CONSUMER/pom.xml" \
    "-Dmaven.repo.local=$NEW_REPOSITORY" "-Drevision=$NEW_REVISION" \
    -DskipTests -DskipITs -Dgpg.skip=true test-compile
run_logged "$RUN_DIR/new/classpath.log" "$MVN" -f "$CONSUMER/pom.xml" \
    "-Dmaven.repo.local=$NEW_REPOSITORY" "-Drevision=$NEW_REVISION" \
    -DskipTests dependency:build-classpath -DincludeScope=test "-Dmdep.outputFile=$NEW_CLASSPATH"
run_logged "$RUN_DIR/old/classpath.log" "$MVN" -f "$CONSUMER/pom.xml" \
    "-Dmaven.repo.local=$OLD_REPOSITORY" "-Drevision=$OLD_REVISION" \
    -DskipTests dependency:build-classpath -DincludeScope=test "-Dmdep.outputFile=$OLD_CLASSPATH"
run_logged "$RUN_DIR/old/dependency-tree.log" "$MVN" -f "$CONSUMER/pom.xml" \
    "-Dmaven.repo.local=$OLD_REPOSITORY" "-Drevision=$OLD_REVISION" \
    -DskipTests dependency:tree -Dscope=test "-DoutputFile=$RUN_DIR/old/dependency-tree.txt"
cp "$CONSUMER/target/new-dependency-tree.txt" "$RUN_DIR/new/dependency-tree.txt"

"$PYTHON_BIN" - "$(native_path "$OLD_CLASSPATH")" "$(native_path "$NEW_CLASSPATH")" "$OLD_REVISION" "$NEW_REVISION" "$(native_path "$RUN_DIR")" <<'PY'
import hashlib
import os
from pathlib import Path
import sys

old_file, new_file, old_revision, new_revision, run_dir = sys.argv[1:]
expected = {
    "easy-redis-core", "easy-redis-cache", "easy-redis-bloom",
    "easy-redis-serializer-jackson", "easy-redis-serializer-fastjson2",
    "easy-redis-serializer-kryo", "easy-redis-autoconfigure-boot3",
    "easy-redis-test-support",
}
def readable_path(path):
    if os.name != "nt":
        return path
    absolute = os.path.abspath(os.fspath(path))
    if absolute.startswith("\\\\"):
        return Path("\\\\?\\UNC\\" + absolute.lstrip("\\"))
    return Path(absolute if absolute.startswith("\\\\?\\") else "\\\\?\\" + absolute)

lines = []
for side, filename, own, other in (("old", old_file, old_revision, new_revision),
                                   ("new", new_file, new_revision, old_revision)):
    text = Path(filename).read_text(encoding="utf-8").strip()
    if not text:
        raise SystemExit(f"Empty {side} dependency classpath")
    entries = text.split(os.pathsep)
    artifacts = {}
    for entry in entries:
        path = Path(entry)
        name = path.name
        if not name.startswith("easy-redis-") or not name.endswith(".jar"):
            continue
        if f"-{other}" in name:
            raise SystemExit(f"Cross-revision artifact in {side} classpath: {path}")
        if f"-{own}" not in name:
            raise SystemExit(f"Unexpected Easy Redis artifact in {side} classpath: {path}")
        artifact = name[:-(len(own) + 5)]
        if artifact not in expected:
            raise SystemExit(f"Unexpected Easy Redis module in {side} classpath: {artifact}")
        if artifact in artifacts:
            raise SystemExit(f"Duplicate Easy Redis module in {side} classpath: {artifact}")
        artifacts[artifact] = path
        lines.append(f"{side} {artifact} {hashlib.sha256(readable_path(path).read_bytes()).hexdigest()} {path}")
    missing = expected - artifacts.keys()
    if missing:
        raise SystemExit(f"Missing Easy Redis modules in {side} classpath: {sorted(missing)}")
Path(run_dir, "artifact-sha256.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
PY

RUN_NATIVE=$(native_path "$RUN_DIR")
CONSUMER_NATIVE=$(native_path "$CONSUMER")
OLD_FIXTURES=$(native_path "$RUN_DIR/old/source")
NEW_FIXTURES=$(native_path "$RUN_DIR/new/source")
export EASYREDIS_TEST_REDIS_DIAGNOSTICS_DIR="$RUN_NATIVE/redis-diagnostics"
run_logged "$RUN_DIR/matrix.log" "$MVN" -f "$CONSUMER/pom.xml" \
    "-Dmaven.repo.local=$NEW_REPOSITORY" "-Drevision=$NEW_REVISION" \
    "-Deasyredis.upgrade.oldClasspath=$(native_path "$OLD_CLASSPATH")" \
    "-Deasyredis.upgrade.newClasspath=$(native_path "$NEW_CLASSPATH")" \
    "-Deasyredis.upgrade.oldRevision=$OLD_REVISION" \
    "-Deasyredis.upgrade.newRevision=$NEW_REVISION" \
    "-Deasyredis.upgrade.oldCommit=$OLD_COMMIT" \
    "-Deasyredis.upgrade.newCommit=$NEW_COMMIT" \
    "-Deasyredis.upgrade.evidenceDir=$RUN_NATIVE" \
    "-Deasyredis.upgrade.oldFixtures=$OLD_FIXTURES" \
    "-Deasyredis.upgrade.newFixtures=$NEW_FIXTURES" \
    -DtrimStackTrace=false surefire:test

"$PYTHON_BIN" - "$CONSUMER_NATIVE" "$RUN_NATIVE" <<'PY'
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

consumer = Path(sys.argv[1])
run_dir = Path(sys.argv[2])
reports = list((consumer / "target" / "surefire-reports").glob("TEST-*UpgradeCompatibilityIT.xml"))
if len(reports) != 1:
    raise SystemExit(f"Expected exactly one UpgradeCompatibilityIT XML report, found {reports}")
suite = ET.parse(reports[0]).getroot()
for attribute in ("tests", "failures", "errors", "skipped"):
    if attribute not in suite.attrib:
        raise SystemExit(f"Surefire report lacks {attribute}: {reports[0]}")
if int(suite.attrib["tests"]) < 1 or any(int(suite.attrib[a]) != 0 for a in ("failures", "errors", "skipped")):
    raise SystemExit(f"Upgrade matrix did not pass cleanly: {suite.attrib}")

def load(name):
    path = run_dir / "stages" / name
    if not path.is_file():
        raise SystemExit(f"Missing stage report: {path}")
    result = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        if line and not line.startswith(("#", "!")) and "=" in line:
            key, value = line.split("=", 1)
            result[key] = value
    if result.get("status") != "PASS":
        raise SystemExit(f"Stage did not pass: {path}: {result}")
    return result

for stage in ("old-seed.properties", "new-upgrade.properties", "old-mixed-old.properties",
              "new-mixed-new.properties", "old-rollback.properties"):
    load(stage)
summary = load("summary.properties")
expected_true = (
    "oldWriteNewRead", "newWriteOldRead", "oldToNewCacheInvalidation",
    "newToOldCacheInvalidation", "bloomBidirectional", "boot3ExpandContract",
    "freshOldRollback", "fixturesByteIdentical",
)
for key in expected_true:
    if summary.get(key) != "true":
        raise SystemExit(f"Summary evidence {key} is not true: {summary}")
if summary.get("rollbackBarrier") != "NOT_REQUIRED_BOTH_FORMATS_V1":
    raise SystemExit(f"Unexpected rollback barrier: {summary}")
if summary.get("realRedisMode") != "STANDALONE" or summary.get("formatVersion") != "1":
    raise SystemExit(f"Missing real Redis/v1 evidence: {summary}")
print("Verified one clean XML report, five worker stages and all summary evidence flags.")
PY

STATUS=PASS
{
    printf 'status=PASS\noldCommit=%s\nnewCommit=%s\n' "$OLD_COMMIT" "$NEW_COMMIT"
    printf 'oldRevision=%s\nnewRevision=%s\n' "$OLD_REVISION" "$NEW_REVISION"
    printf 'result=REAL_REDIS_TWO_REVISION_MATRIX_PASS\nremaining=FORMAL_RELEASE_V2_BOOT2_DYNAMIC_SENTINEL_CLUSTER_PREPRODUCTION\n'
} >"$RUN_DIR/result.properties"
printf 'PASS: ER-512 two-Git-revision real Redis matrix. Evidence: %s\n' "$RUN_DIR"
