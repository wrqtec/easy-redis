#!/usr/bin/env bash
# Copyright 2026 easy-redis contributors
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
set -euo pipefail

ROOT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
cd "$ROOT_DIR"
MVN=${MVN:-mvn}
REPORT_ROOT="$ROOT_DIR/target/failure-matrix"
mkdir -p "$REPORT_ROOT"
SUMMARY="$REPORT_ROOT/summary.tsv"
: > "$SUMMARY"
printf 'group\tstatus\treports\n' >> "$SUMMARY"

run_group() {
  local group=$1
  local modules=$2
  local tests=$3
  shift 3
  local reports=("$@")
  for report in "${reports[@]}"; do
    rm -f "$ROOT_DIR/$report"
  done
  local group_dir="$REPORT_ROOT/$group"
  local log="$REPORT_ROOT/$group.log"
  rm -rf "$group_dir"
  mkdir -p "$group_dir"
  echo "==> Real failure matrix: $group"
  if ! "$MVN" -pl "$modules" -am -Dtest="$tests" -Dsurefire.failIfNoSpecifiedTests=false test > "$log" 2>&1; then
    printf '%s\tFAIL\tmaven-exit\n' "$group" >> "$SUMMARY"
    echo "FAIL: $group Maven run failed; see $log" >&2
    return 1
  fi
  local count=0
  local module
  local report
  local destination
  for report in "${reports[@]}"; do
    module=${report%%/*}
    if [[ ! -f "$ROOT_DIR/$report" ]]; then
      printf '%s\tFAIL\tmissing-report\n' "$group" >> "$SUMMARY"
      echo "FAIL: $group did not produce $report" >&2
      return 1
    fi
    if grep -E '<testsuite[^>]*(tests="0"|failures="[1-9][0-9]*"|errors="[1-9][0-9]*"|skipped="[1-9][0-9]*")' "$ROOT_DIR/$report" > /dev/null; then
      printf '%s\tFAIL\tnonzero-result\n' "$group" >> "$SUMMARY"
      echo "FAIL: $group contains a failure, error, or skipped test in $report" >&2
      return 1
    fi
    destination="$group_dir/$(basename "$module")-$(basename "$report")"
    cp "$ROOT_DIR/$report" "$destination"
    count=$((count + 1))
  done
  printf '%s\tPASS\t%s\n' "$group" "$count" >> "$SUMMARY"
  echo "PASS: $group ($count real test reports)"
}

run_core() {
  run_group core easy-redis-core \
    StandaloneFaultInjectionContractIT,SentinelFaultInjectionContractIT,ClusterReshardingFaultInjectionContractIT \
    easy-redis-core/target/surefire-reports/TEST-io.github.easyredis.core.contract.StandaloneFaultInjectionContractIT.xml \
    easy-redis-core/target/surefire-reports/TEST-io.github.easyredis.core.contract.SentinelFaultInjectionContractIT.xml \
    easy-redis-core/target/surefire-reports/TEST-io.github.easyredis.core.contract.ClusterReshardingFaultInjectionContractIT.xml
}

run_components() {
  run_group components easy-redis-cache,easy-redis-idempotency,easy-redis-bloom,easy-redis-lock,easy-redis-ratelimit \
    CacheFaultInjectionIT,IdempotencyFaultInjectionIT,BloomFilterFaultInjectionIT,RedisLockFailureIT,RedisRateLimitIT \
    easy-redis-cache/target/surefire-reports/TEST-io.github.easyredis.cache.CacheFaultInjectionIT.xml \
    easy-redis-idempotency/target/surefire-reports/TEST-io.github.easyredis.idempotency.IdempotencyFaultInjectionIT.xml \
    easy-redis-bloom/target/surefire-reports/TEST-io.github.easyredis.bloom.BloomFilterFaultInjectionIT.xml \
    easy-redis-lock/target/surefire-reports/TEST-io.github.easyredis.lock.RedisLockFailureIT.xml \
    easy-redis-ratelimit/target/surefire-reports/TEST-io.github.easyredis.ratelimit.RedisRateLimitIT.xml
}

run_boot() {
  run_group boot easy-redis-autoconfigure-boot2,easy-redis-autoconfigure-boot3,easy-redis-autoconfigure-boot4 \
    EasyRedisGenerationRefreshIT \
    easy-redis-autoconfigure-boot2/target/surefire-reports/TEST-io.github.easyredis.autoconfigure.boot2.EasyRedisGenerationRefreshIT.xml \
    easy-redis-autoconfigure-boot3/target/surefire-reports/TEST-io.github.easyredis.autoconfigure.boot3.EasyRedisGenerationRefreshIT.xml \
    easy-redis-autoconfigure-boot4/target/surefire-reports/TEST-io.github.easyredis.autoconfigure.boot4.EasyRedisGenerationRefreshIT.xml
}

MODE=${1:-all}
case "$MODE" in
  core) run_core ;;
  components) run_components ;;
  boot) run_boot ;;
  all)
    run_core
    run_components
    run_boot
    ;;
  *)
    echo "Usage: $0 [core|components|boot|all]" >&2
    exit 2
    ;;
esac
cat "$SUMMARY"
