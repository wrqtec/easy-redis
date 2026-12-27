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
# Reproducible real-Redis performance matrix. Short runs are tool smoke only.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DURATION="${1:-PT10S}"
WARMUP="${2:-PT2S}"
JAVA_HOME="${JAVA_HOME:-C:/Program Files/Java/jdk-17}"
if command -v cygpath >/dev/null 2>&1; then
  JAVA_HOME="$(cygpath -u "$JAVA_HOME")"
fi
JAVA_MAJOR=$("$JAVA_HOME/bin/java" -version 2>&1 | sed -nE 's/.*version "([0-9]+)(\.[0-9]+)?.*/\1/p' | head -1)
if [[ -z "$JAVA_MAJOR" || "$JAVA_MAJOR" -lt 17 ]]; then
  echo "FAIL: performance verification requires JDK 17+; set JAVA_HOME accordingly" >&2
  exit 2
fi
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
REPORT_DIR="$ROOT/target/performance"
LOG="$REPORT_DIR/maven.log"

cd "$ROOT"
mkdir -p "$REPORT_DIR"
mvn -pl easy-redis-build-tests -am \
  -Dtest=PerformanceBenchmarkIT -Dsurefire.failIfNoSpecifiedTests=false \
  -Deasy.redis.tests.performance=true \
  -Deasy.redis.tests.performance.duration="$DURATION" \
  -Deasy.redis.tests.performance.warmup="$WARMUP" \
  -Deasy.redis.tests.performance.output="$REPORT_DIR" \
  -DargLine="-Xms256m -Xmx256m -XX:+UseG1GC" \
  test >"$LOG" 2>&1 || {
  echo "FAIL: real performance matrix; see $LOG" >&2
  exit 1
}

test -s "$REPORT_DIR/summary.tsv" || { echo "FAIL: no performance summary" >&2; exit 1; }
JMH_LOG="$REPORT_DIR/jmh-maven.log"
mvn -q -pl easy-redis-build-tests -am \
  -Dtest=SerializerBenchmarkIT -Dsurefire.failIfNoSpecifiedTests=false \
  -Deasy.redis.tests.jmh=true -Deasy.redis.tests.performance.output="$REPORT_DIR" \
  -DargLine="-Xms256m -Xmx256m -XX:+UseG1GC" \
  test >"$JMH_LOG" 2>&1 || {
  echo "FAIL: JMH serializer benchmark; see $JMH_LOG" >&2
  exit 1
}
test -s "$REPORT_DIR/jmh-serializer.json" || { echo "FAIL: no JMH result" >&2; exit 1; }
SCENARIOS=$(($(wc -l <"$REPORT_DIR/summary.tsv") - 1))
if [[ "$SCENARIOS" -lt 27 ]]; then
  echo "FAIL: incomplete performance matrix: $SCENARIOS scenarios" >&2
  exit 1
fi

COMPARISON="$REPORT_DIR/lettuce-comparison.tsv"
printf 'scenario\tvalueBytes\trawThroughput\teasyThroughput\tthroughputOverheadPct\trawP50Nanos\teasyP50Nanos\tp50OverheadPct\n' >"$COMPARISON"
ENFORCE=0
[[ "$DURATION" == "PT10S" ]] && ENFORCE=1
property() {
  awk -F= -v key="$2" '$1 == key { print substr($0, index($0, "=") + 1) }' "$1"
}
compare_with_lettuce() {
  local scenario="$1" bytes="$2"
  local raw="$REPORT_DIR/standalone-lettuce-raw-$scenario-$bytes.properties"
  local easy="$REPORT_DIR/standalone-easy-redis-$scenario-$bytes.properties"
  [[ -s "$raw" && -s "$easy" ]] || { echo "FAIL: missing Lettuce baseline for $scenario/$bytes" >&2; exit 1; }
  local raw_ops easy_ops raw_p50 easy_p50
  raw_ops=$(property "$raw" throughputOpsPerSecond)
  easy_ops=$(property "$easy" throughputOpsPerSecond)
  raw_p50=$(property "$raw" p50Nanos)
  easy_p50=$(property "$easy" p50Nanos)
  if ! LC_ALL=C awk -v scenario="$scenario" -v bytes="$bytes" \
    -v raw_ops="$raw_ops" -v easy_ops="$easy_ops" -v raw_p50="$raw_p50" -v easy_p50="$easy_p50" \
    -v enforce="$ENFORCE" 'BEGIN {
      if (raw_ops <= 0 || easy_ops <= 0 || raw_p50 <= 0 || easy_p50 <= 0) exit 2;
      throughput = (raw_ops - easy_ops) * 100 / raw_ops;
      latency = (easy_p50 - raw_p50) * 100 / raw_p50;
      printf "%s\t%s\t%.6f\t%.6f\t%.3f\t%s\t%s\t%.3f\n", scenario, bytes, raw_ops, easy_ops, throughput, raw_p50, easy_p50, latency;
      if (enforce && (throughput >= 5 || latency >= 5)) exit 1;
    }' >>"$COMPARISON"; then
    echo "FAIL: easy-redis exceeded the 5% Lettuce overhead target for $scenario/$bytes; see $COMPARISON" >&2
    exit 1
  fi
}
for VALUE_BYTES in 64 4096; do
  compare_with_lettuce sync-1 "$VALUE_BYTES"
  compare_with_lettuce async-8 "$VALUE_BYTES"
done

if [[ "$DURATION" == "PT10S" ]]; then
  echo "PASS: full-duration real performance matrix; see $REPORT_DIR/summary.tsv"
else
  echo "PASS: custom-duration matrix completed; validate environment before treating it as release evidence: $REPORT_DIR/summary.tsv"
fi
