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
# Real independent-JVM lock/idempotency/cache correctness verification.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
JAVA_HOME="${JAVA_HOME:-C:/Program Files/Java/jdk-17}"
if command -v cygpath >/dev/null 2>&1; then
  JAVA_HOME="$(cygpath -u "$JAVA_HOME")"
fi
JAVA_MAJOR=$("$JAVA_HOME/bin/java" -version 2>&1 | sed -nE 's/.*version "([0-9]+)(\.[0-9]+)?.*/\1/p' | head -1)
if [[ -z "$JAVA_MAJOR" || "$JAVA_MAJOR" -lt 17 ]]; then
  echo "FAIL: multi-process stress requires JDK 17+; set JAVA_HOME accordingly" >&2
  exit 2
fi
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
REPORT_DIR="$ROOT/target/multiprocess-stress"
LOG="$REPORT_DIR/maven.log"
XML="$ROOT/easy-redis-build-tests/target/surefire-reports/TEST-io.github.easyredis.buildtests.stress.MultiProcessStressIT.xml"

cd "$ROOT"
mkdir -p "$REPORT_DIR"
rm -f "$XML"
mvn -pl easy-redis-build-tests -am \
  -Dtest=MultiProcessStressIT -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest.redirectTestOutputToFile=true test >"$LOG" 2>&1 || {
  echo "FAIL: multi-process stress; see $LOG" >&2
  exit 1
}
if [[ ! -s "$XML" ]]; then
  echo "FAIL: missing multi-process Surefire report" >&2
  exit 1
fi
TESTS=$(perl -ne 'if (/<testsuite\b[^>]*\btests="(\d+)"/) { print $1; exit }' "$XML")
FAILURES=$(perl -ne 'if (/<testsuite\b[^>]*\bfailures="(\d+)"/) { print $1; exit }' "$XML")
ERRORS=$(perl -ne 'if (/<testsuite\b[^>]*\berrors="(\d+)"/) { print $1; exit }' "$XML")
SKIPPED=$(perl -ne 'if (/<testsuite\b[^>]*\bskipped="(\d+)"/) { print $1; exit }' "$XML")
if [[ "${TESTS:-0}" -ne 3 || "${FAILURES:-1}" -ne 0 || "${ERRORS:-1}" -ne 0 || "${SKIPPED:-1}" -ne 0 ]]; then
  echo "FAIL: invalid multi-process result tests=${TESTS:-0} failures=${FAILURES:-1} errors=${ERRORS:-1} skipped=${SKIPPED:-1}" >&2
  exit 1
fi
cp "$XML" "$REPORT_DIR/MultiProcessStressIT.xml"
echo "PASS: 4 independent JVMs per component; see $REPORT_DIR/MultiProcessStressIT.xml"
