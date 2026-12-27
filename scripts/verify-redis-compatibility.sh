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

ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"

: "${JAVA_HOME:?Set JAVA_HOME to the JDK under test}"
docker version >/dev/null

MODE=${1:-compat}
case "$MODE" in
  compat)
    TESTS=RedisVersionCompatibilityIT
    EXPECTED_CORE_REPORTS=1
    EXPECTED_SUPPORT_REPORTS=0
    EXPECTED_BOOT4_REPORTS=1
    ;;
  topologies)
    TESTS='RedisVersionCompatibilityIT,*CoreClientContractIT,*RedisContractIT'
    EXPECTED_CORE_REPORTS=5
    EXPECTED_SUPPORT_REPORTS=5
    EXPECTED_BOOT4_REPORTS=1
    ;;
  *)
    printf 'Usage: %s [compat|topologies]\n' "$0" >&2
    exit 2
    ;;
esac

REPORT_ROOT=${REPORT_ROOT:-target/redis-compatibility}
SUMMARY="$REPORT_ROOT/summary.tsv"
mkdir -p "$REPORT_ROOT"
printf 'major\tversion\tmode\tstatus\timage\n' > "$SUMMARY"

for SPEC in \
  '5:5.0.14:sha256:1a3c609295332f1ce603948142a132656c92a08149d7096e203058533c415b8c' \
  '6:6.2.14:sha256:2d1463258f2764328496376f5d965f20c6a67f66ea2b06dc42af351f75248792' \
  '7:7.4.2:sha256:02419de7eddf55aa5bcf49efb74e88fa8d931b4d77c07eff8a6b2144472b6952' \
  '8:8.0.3:sha256:25c0ae32c6c2301798579f5944af53729766a18eff5660bbef196fc2e6214a9c'; do
  MAJOR=${SPEC%%:*}
  REST=${SPEC#*:}
  VERSION=${REST%%:*}
  DIGEST=${REST#*:}
  IMAGE="redis:${VERSION}-alpine@${DIGEST}"
  REPORT_DIR="$REPORT_ROOT/redis-$MAJOR"
  mkdir -p "$REPORT_DIR"
  "$JAVA_HOME/bin/java" -version > "$REPORT_DIR/java-version.txt" 2>&1

  # The root Maven clean phase would delete REPORT_ROOT and earlier versions.
  # Remove only generated Surefire reports so stale XML cannot make this run look complete.
  rm -rf easy-redis-core/target/surefire-reports easy-redis-test-support/target/surefire-reports \
    easy-redis-spring-boot4-starter/target/surefire-reports
  STATUS=PASS
  if ! ./mvnw --batch-mode --no-transfer-progress -Pdocker-verify \
    -pl easy-redis-core,easy-redis-test-support -am \
    "-Dtest=$TESTS" \
    "-Deasy.redis.tests.redis-major=$MAJOR" \
    "-Deasy.redis.tests.redis-image=$IMAGE" test; then
    STATUS=FAIL
  fi

  if [[ "$STATUS" == PASS ]]; then
    # Bind the public Boot 4 starter itself to every real topology. Core TCK results
    # are necessary but cannot prove Boot auto-discovery, property binding or shutdown.
    if ! ./mvnw --batch-mode --no-transfer-progress -Pdocker-verify \
      -pl easy-redis-spring-boot4-starter -am \
      -Dtest=Boot4StarterTopologyIT \
      "-Deasy.redis.tests.redis-major=$MAJOR" \
      "-Deasy.redis.tests.redis-image=$IMAGE" test; then
      STATUS=FAIL
    fi
  fi

  shopt -s nullglob
  CORE_REPORTS=(easy-redis-core/target/surefire-reports/TEST-*.xml)
  SUPPORT_REPORTS=(easy-redis-test-support/target/surefire-reports/TEST-*.xml)
  BOOT4_REPORTS=(easy-redis-spring-boot4-starter/target/surefire-reports/TEST-*.xml)
  shopt -u nullglob
  if [[ "$STATUS" == PASS ]] && (( ${#CORE_REPORTS[@]} != EXPECTED_CORE_REPORTS ||
      ${#SUPPORT_REPORTS[@]} != EXPECTED_SUPPORT_REPORTS ||
      ${#BOOT4_REPORTS[@]} != EXPECTED_BOOT4_REPORTS )); then
    printf 'Unexpected report count for Redis %s: core=%s support=%s boot4=%s\n' "$VERSION" \
      "${#CORE_REPORTS[@]}" "${#SUPPORT_REPORTS[@]}" "${#BOOT4_REPORTS[@]}" >&2
    STATUS=FAIL
  fi

  for MODULE in easy-redis-core easy-redis-test-support easy-redis-spring-boot4-starter; do
    mkdir -p "$REPORT_DIR/$MODULE"
    for REPORT in "$MODULE/target/surefire-reports"/TEST-*.xml; do
      if [[ -e "$REPORT" ]]; then
        cp "$REPORT" "$REPORT_DIR/$MODULE/"
        if grep -Eq 'skipped="[1-9][0-9]*"' "$REPORT"; then
          printf 'Skipped compatibility test in %s\n' "$REPORT" >&2
          STATUS=FAIL
        fi
      fi
    done
  done
  printf '%s\t%s\t%s\t%s\t%s\n' "$MAJOR" "$VERSION" "$MODE" "$STATUS" "$IMAGE" >> "$SUMMARY"
  if [[ "$STATUS" != PASS ]]; then
    printf 'Redis %s compatibility failed; reports: %s\n' "$VERSION" "$REPORT_DIR" >&2
    exit 1
  fi
done

printf 'Redis compatibility reports: %s\n' "$REPORT_ROOT"
