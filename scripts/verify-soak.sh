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
set -euo pipefail

ROOT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
cd "$ROOT_DIR"
MVN=${MVN:-mvn}
DURATION=${1:-PT24H}
if [[ -n "${JAVA_HOME:-}" ]] && command -v cygpath >/dev/null 2>&1; then
  JAVA_HOME="$(cygpath -u "$JAVA_HOME")"
  export JAVA_HOME
fi
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/java}"
JAVA_BIN="${JAVA_BIN:-java}"
JAVA_MAJOR=$("$JAVA_BIN" -version 2>&1 | sed -nE 's/.*version "([0-9]+)(\.[0-9]+)?.*/\1/p' | head -1)
if [[ -z "$JAVA_MAJOR" || "$JAVA_MAJOR" -lt 17 ]]; then
  echo "FAIL: the soak requires JDK 17+; set JAVA_HOME so Maven runs on it" >&2
  exit 2
fi
case "$DURATION" in
  PT24H)
    PROFILE=24h
    ;;
  PT1M)
    PROFILE=smoke
    ;;
  *)
    echo "FAIL unsupported soak duration: $DURATION" >&2
    echo "Use PT1M for the fast smoke or PT24H for the required acceptance run." >&2
    exit 2
    ;;
esac
# Windows logoff kills console-attached JVMs (exit code 0x40010004); -Xrs keeps
# the Maven JVM and the Surefire fork alive through logoff events.
export MAVEN_OPTS="${MAVEN_OPTS:+$MAVEN_OPTS }-Xrs"
OUTPUT="$ROOT_DIR/target/soak-$PROFILE"
REPORT="$ROOT_DIR/easy-redis-build-tests/target/surefire-reports/TEST-io.github.easyredis.buildtests.stress.SoakIT.xml"
SUMMARY="$OUTPUT/summary.properties"
mkdir -p "$OUTPUT"
rm -f "$REPORT" "$SUMMARY"

echo "==> Real multi-process soak: profile=$PROFILE duration=$DURATION"
if ! "$MVN" -pl easy-redis-build-tests -am -Pdocker-verify \
  -Dtest=SoakIT -Dsurefire.failIfNoSpecifiedTests=false -DargLine=-Xrs \
  -Deasy.redis.tests.soak=true -Deasy.redis.tests.soak-duration="$DURATION" \
  -Deasy.redis.tests.soak-output="$OUTPUT" test > "$OUTPUT/maven.log" 2>&1; then
  echo "FAIL: soak Maven run failed; see $OUTPUT/maven.log" >&2
  exit 1
fi
if [[ ! -f "$REPORT" || ! -f "$SUMMARY" ]]; then
  echo "FAIL: soak did not produce both a JUnit report and summary" >&2
  exit 1
fi
if grep -E '<testsuite[^>]*(tests="0"|failures="[1-9][0-9]*"|errors="[1-9][0-9]*"|skipped="[1-9][0-9]*")' "$REPORT" > /dev/null; then
  echo "FAIL: soak JUnit report is empty, skipped, or unsuccessful" >&2
  exit 1
fi
if ! grep -Fx 'status=PASS' "$SUMMARY" > /dev/null; then
  echo "FAIL: soak summary is not PASS" >&2
  exit 1
fi
REQUESTED=$(grep '^requestedMillis=' "$SUMMARY" | cut -d= -f2)
ACTUAL=$(grep '^actualMillis=' "$SUMMARY" | cut -d= -f2)
if [[ -z "$REQUESTED" || -z "$ACTUAL" || "$ACTUAL" -lt "$REQUESTED" ]]; then
  echo "FAIL: soak actual duration is shorter than requested" >&2
  exit 1
fi
if [[ "$PROFILE" == "24h" && "$REQUESTED" != "86400000" ]]; then
  echo "FAIL: 24h profile did not request exactly 86400000 ms" >&2
  exit 1
fi
cp "$REPORT" "$OUTPUT/junit.xml"
if [[ "$PROFILE" == "24h" ]]; then
  echo "PASS: real 24h soak completed; see $SUMMARY"
else
  echo "PASS: soak smoke only (NOT a 24h result); see $SUMMARY"
fi
