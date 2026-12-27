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

# ER-512: immutable Git-revision consumer verification; never a published-artifact test.
set -Eeuo pipefail
IFS=$'\n\t'
ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
MVN="${MVN:-$ROOT_DIR/mvnw}"
export JAVA_HOME="${JAVA_HOME:-}"
PATH="$(dirname "$MVN"):$PATH"
if [[ -z "$JAVA_HOME" && -d /c/Program\ Files/Java/jdk-17 ]]; then
  export JAVA_HOME='C:/Program Files/Java/jdk-17'
fi
export EASYREDIS_TEST_REDIS_REQUIRED=true
export EASYREDIS_TEST_DOCKER_REQUIRED=true
export EASYREDIS_TEST_REDIS_DOCKER_REQUIRED=true
if [[ -z "${ER512_OLD_REF:-}" || -z "${ER512_NEW_REF:-}" ]]; then
  printf 'ER-512 requires explicit ER512_OLD_REF and ER512_NEW_REF; moving-ref defaults are disabled.\n' >&2
  exit 2
fi
OLD_REF="${ER512_OLD_REF:-}"
NEW_REF="${ER512_NEW_REF:-}"
for ref in "$OLD_REF" "$NEW_REF"; do
  [[ "$ref" =~ ^[0-9a-fA-F]{40}$ ]] || {
    printf 'ER-512 refs must be explicit 40-character commit hashes, not branches/tags/HEAD expressions.\n' >&2
    exit 2
  }
done
[[ "$OLD_REF" != "$NEW_REF" ]] || {
  printf 'ER-512 old and new revisions must be different commits.\n' >&2
  exit 2
}
OLD_COMMIT="$(git -C "$ROOT_DIR" rev-parse --verify "$OLD_REF^{commit}")"
NEW_COMMIT="$(git -C "$ROOT_DIR" rev-parse --verify "$NEW_REF^{commit}")"
[[ "$OLD_COMMIT" == "$OLD_REF" && "$NEW_COMMIT" == "$NEW_REF" ]] || {
  printf 'ER-512 refs must use canonical lowercase full commit hashes.\n' >&2
  exit 2
}
if ! git -C "$ROOT_DIR" merge-base --is-ancestor "$OLD_COMMIT" "$NEW_COMMIT"; then
  printf 'ER-512 old commit must be an ancestor of the new commit; rollback is not an upgrade fixture.\n' >&2
  exit 2
fi
for required_path in \
  src/it/upgrade-compatibility-consumer/pom.xml \
  src/it/upgrade-compatibility-boot2-consumer/pom.xml \
  scripts/verify-upgrade-evidence.py; do
  git -C "$ROOT_DIR" cat-file -e "$NEW_COMMIT:$required_path" 2>/dev/null || {
    printf 'ER-512 new revision %s lacks required consumer/validator: %s\n' "$NEW_COMMIT" "$required_path" >&2
    exit 2
  }
done
for command in git docker "$MVN"; do
  command -v "$command" >/dev/null 2>&1 || {
    printf 'ER-512 required command is unavailable: %s\n' "$command" >&2
    exit 2
  }
done
if [[ "$(basename "$MVN")" == 'mvnw' && ! -x "$MVN" ]]; then
  printf 'ER-512 Maven wrapper is not executable: %s\n' "$MVN" >&2
  exit 2
fi
JAVA_BIN=${JAVA_HOME:+"$JAVA_HOME/bin/java"}
JAVA_BIN=${JAVA_BIN:-java}
if ! JAVA_VERSION_OUTPUT="$("$JAVA_BIN" -version 2>&1)"; then
  printf 'ER-512 cannot execute the JAVA_HOME Java runtime: %s\n' "$JAVA_BIN" >&2
  exit 2
fi
case "$JAVA_VERSION_OUTPUT" in
  *'version "17.'*|*'version "17"'*) ;;
  *)
    printf 'ER-512 requires JDK 17; JAVA_HOME runtime was: %s\n' "$JAVA_VERSION_OUTPUT" >&2
    exit 2
    ;;
esac
if ! docker info >/dev/null 2>&1; then
  printf 'ER-512 requires a reachable Docker daemon; no skipped-container fallback is allowed.\n' >&2
  exit 2
fi
if ! python -c 'import sys; sys.exit(0 if sys.version_info.major == 3 else 1)' >/dev/null 2>&1; then
  printf 'ER-512 requires Python 3 for fail-closed evidence validation.\n' >&2
  exit 2
fi
RUN_ID="$(date -u +%Y%m%dT%H%M%SZ)-$$"
RUN_DIR="$ROOT_DIR/target/upgrade-compatibility/$RUN_ID"
mkdir -p "$RUN_DIR"
cleanup() {
  if [[ -n "${OLD_CONTAINER:-}" ]]; then docker rm -f "$OLD_CONTAINER" >/dev/null 2>&1 || true; fi
  if [[ -n "${NEW_CONTAINER:-}" ]]; then docker rm -f "$NEW_CONTAINER" >/dev/null 2>&1 || true; fi
}
trap cleanup EXIT
printf 'ER-512 Git-revision compatibility acceptance\n'
printf 'oldRef=%s\noldCommit=%s\nnewRef=%s\nnewCommit=%s\nevidence=%s\n' \
  "$OLD_REF" "$OLD_COMMIT" "$NEW_REF" "$NEW_COMMIT" "$RUN_DIR" | tee "$RUN_DIR/result.properties"
OLD_REVISION="er512-old-${OLD_COMMIT:0:12}-$RUN_ID"
NEW_REVISION="er512-new-${NEW_COMMIT:0:12}-$RUN_ID"
printf 'oldRevision=%s\nnewRevision=%s\n' "$OLD_REVISION" "$NEW_REVISION" | tee -a "$RUN_DIR/result.properties"

export EASYREDIS_TEST_REDIS_DIAGNOSTICS_DIR="$RUN_DIR/redis-diagnostics"
mkdir -p "$EASYREDIS_TEST_REDIS_DIAGNOSTICS_DIR"
for side in old new; do
  if [[ "$side" == old ]]; then commit="$OLD_COMMIT"; revision="$OLD_REVISION"; else commit="$NEW_COMMIT"; revision="$NEW_REVISION"; fi
  dir="$RUN_DIR/$side"
  mkdir -p "$dir/source" "$dir/repository"
  git -C "$ROOT_DIR" archive --format=tar "$commit" | tar -xf - -C "$dir/source"
  printf 'commit=%s\nrevision=%s\nsourceArchive=%s\n' "$commit" "$revision" "$dir/source" >"$dir/source.properties"
  printf 'RUN: %s -f %s -Dmaven.repo.local=%s -Drevision=%s -DskipTests -DskipITs -Dinvoker.skip=true -Dgpg.skip=true install\n' \
    "$MVN" "$dir/source/pom.xml" "$dir/repository" "$revision" | tee -a "$RUN_DIR/result.properties"
  "$MVN" -f "$dir/source/pom.xml" -Dmaven.repo.local="$dir/repository" -Drevision="$revision" \
    -DskipTests -DskipITs -Dinvoker.skip=true -Dgpg.skip=true install >"$dir/build.log" 2>&1 || {
      printf 'ER-512 build failed for %s; see %s\n' "$side" "$dir/build.log" >&2
      exit 1
    }
done

CONSUMER="$RUN_DIR/new/source/src/it/upgrade-compatibility-consumer"
BOOT2_CONSUMER="$RUN_DIR/new/source/src/it/upgrade-compatibility-boot2-consumer"
build_consumer() {
  local consumer="$1" prefix="$2"
  "$MVN" -f "$consumer/pom.xml" -Dmaven.repo.local="$RUN_DIR/new/repository" -Drevision="$NEW_REVISION" \
    -DskipTests -DskipITs test-compile dependency:build-classpath \
    -Dmdep.outputFile="$RUN_DIR/${prefix}consumer-new.classpath" \
    >"$RUN_DIR/${prefix}consumer-build.log" 2>&1 || {
      printf 'ER-512 consumer build failed; see %s\n' "$RUN_DIR/${prefix}consumer-build.log" >&2
      exit 1
    }
  "$MVN" -f "$consumer/pom.xml" -Dmaven.repo.local="$RUN_DIR/old/repository" -Drevision="$OLD_REVISION" \
    -DskipTests -DskipITs dependency:build-classpath -Dmdep.outputFile="$RUN_DIR/${prefix}consumer-old.classpath" \
    >>"$RUN_DIR/${prefix}consumer-build.log" 2>&1 || {
      printf 'ER-512 old classpath build failed; see %s\n' "$RUN_DIR/${prefix}consumer-build.log" >&2
      exit 1
    }
}
build_consumer "$CONSUMER" ""
build_consumer "$BOOT2_CONSUMER" "boot2-"

run_consumer() {
  local consumer="$1" prefix="$2" evidence="$3"
  mkdir -p "$evidence"
  "$MVN" -f "$consumer/pom.xml" -Dmaven.repo.local="$RUN_DIR/new/repository" -Drevision="$NEW_REVISION" \
    -Deasyredis.upgrade.evidenceDir="$evidence" \
    -Deasyredis.upgrade.oldClasspath="$RUN_DIR/${prefix}consumer-old.classpath" \
    -Deasyredis.upgrade.newClasspath="$RUN_DIR/${prefix}consumer-new.classpath" \
    -Deasyredis.upgrade.oldFixtures="$RUN_DIR/old/source" \
    -Deasyredis.upgrade.newFixtures="$RUN_DIR/new/source" \
    -Deasyredis.upgrade.oldRevision="$OLD_REVISION" -Deasyredis.upgrade.newRevision="$NEW_REVISION" \
    -Deasyredis.upgrade.oldCommit="$OLD_COMMIT" -Deasyredis.upgrade.newCommit="$NEW_COMMIT" \
    -DfailIfNoTests=true -Dsurefire.failIfNoSpecifiedTests=true test >"$RUN_DIR/${prefix}consumer-test.log" 2>&1 || {
      printf 'ER-512 consumer verification failed; see %s and %s\n' "$RUN_DIR/${prefix}consumer-test.log" "$evidence" >&2
      exit 1
    }
  local -a reports
  mapfile -t reports < <(find "$consumer/target/surefire-reports" -maxdepth 1 -name 'TEST-*.xml' -type f -print)
  ((${#reports[@]} > 0)) || { printf 'ER-512 produced no Surefire XML reports.\n' >&2; exit 1; }
  python - "${reports[@]}" <<'PY'
import sys
import xml.etree.ElementTree as ET
reports = sys.argv[1:]
for report in reports:
    root = ET.parse(report).getroot()
    tests = int(root.attrib.get('tests', 0))
    failures = int(root.attrib.get('failures', 0))
    errors = int(root.attrib.get('errors', 0))
    skipped = int(root.attrib.get('skipped', 0))
    if tests < 1 or failures or errors or skipped:
        raise SystemExit(f'ER-512 invalid Surefire report {report}: tests={tests}, failures={failures}, errors={errors}, skipped={skipped}')
PY
}
run_consumer "$CONSUMER" "" "$RUN_DIR"
run_consumer "$BOOT2_CONSUMER" "boot2-" "$RUN_DIR/boot2"

VALIDATOR="$RUN_DIR/new/source/scripts/verify-upgrade-evidence.py"
for consumer in boot3 boot2; do
  evidence="$RUN_DIR"
  [[ "$consumer" == boot3 ]] || evidence="$RUN_DIR/boot2"
  python "$VALIDATOR" --evidence-dir "$evidence" --consumer "$consumer" \
    --old-commit "$OLD_COMMIT" --new-commit "$NEW_COMMIT" \
    --old-revision "$OLD_REVISION" --new-revision "$NEW_REVISION" || {
      printf 'ER-512 %s evidence validation failed; no PASS result was written.\n' "$consumer" >&2
      exit 1
    }
done

cat >>"$RUN_DIR/result.properties" <<EOF
result=PASS
realRedisModes=STANDALONE,SENTINEL,CLUSTER
topologyCount=3
boot2ExpandContract=true
oldWriteNewRead=true
newWriteOldRead=true
freshOldRollback=true
oldToNewCacheInvalidation=true
newToOldCacheInvalidation=true
bloomBidirectional=true
boot3ExpandContract=true
fixturesByteIdentical=true
rollbackBarrier=NOT_REQUIRED_BOTH_FORMATS_V1
formatVersion=1
artifactKind=GIT_REVISION_NOT_RELEASE
evidence=$RUN_DIR
remaining.formalRelease=v1.0.0正式发布制品与真实v2旧版本尚未形成
remaining.preProduction=真实多AZ滚动升级、配置中心与回滚演练仍需预生产签收
EOF
printf 'PASS: Boot 2 Standalone and Boot 3 Standalone/Sentinel/Cluster upgrade, mixed-version and rollback matrices passed.\n'
printf 'NOT RELEASE: evidence applies only to Git commits %s -> %s; formal artifacts and pre-production remain open.\n' \
  "$OLD_COMMIT" "$NEW_COMMIT"
