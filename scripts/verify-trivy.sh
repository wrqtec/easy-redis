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

ROOT_DIR=$(cd "$(dirname "$0")/.." && pwd)
SBOM=${1:-"$ROOT_DIR/target/easy-redis-sbom.json"}
case "$SBOM" in
  /*|[A-Za-z]:*) ;;
  *) SBOM="$ROOT_DIR/$SBOM" ;;
esac
SBOM_REL=${SBOM#"$ROOT_DIR"/}
REPORT_DIR=${2:-"$ROOT_DIR/target/trivy"}
case "$REPORT_DIR" in
  /*|[A-Za-z]:*) ;;
  *) REPORT_DIR="$ROOT_DIR/$REPORT_DIR" ;;
esac
IMAGE=${TRIVY_IMAGE:-aquasec/trivy:0.58.1@sha256:ab70a02200597efa04748f210f793936eb647cbcdb0ea69cc30b226d6f5a22c7}
mkdir -p "$REPORT_DIR"
REPORT_REL=${REPORT_DIR#"$ROOT_DIR"/}
if [[ "$REPORT_REL" = "$REPORT_DIR" || "$REPORT_REL" = /* ]]; then
    echo 'FAIL report directory must be inside the repository for the container mount' >&2
    exit 2
fi
if [[ "$SBOM_REL" = "$SBOM" || "$SBOM_REL" = /* ]]; then
    echo 'FAIL SBOM must be inside the repository for the container mount' >&2
    exit 2
fi
if [[ ! -s "$SBOM" ]]; then
    printf 'FAIL missing release SBOM: %s\n' "$SBOM" >&2
    exit 2
fi
if ! docker info >/dev/null 2>&1; then
    echo 'FAIL Docker is required for the pinned Trivy scanner' >&2
    exit 2
fi
DB_ARGS=()
if [[ -n ${TRIVY_DB_REPOSITORY:-} ]]; then
    DB_ARGS=(--db-repository "$TRIVY_DB_REPOSITORY")
fi
run_trivy() {
    MSYS_NO_PATHCONV=1 docker run --rm \
        -v "$ROOT_DIR:/src" \
        -v easy-redis-trivy-cache:/root/.cache \
        -w /src "$IMAGE" "$@"
}
# The filesystem scan covers npm locks and other non-Maven inputs. The release
# SBOM scan also covers Maven optional/test dependencies omitted by Trivy's
# default filesystem development-dependency suppression.
FS_STATUS=0
SBOM_STATUS=0
SECRET_STATUS=0
run_trivy fs --scanners vuln --severity HIGH,CRITICAL --exit-code 1 \
    --skip-dirs .git --skip-dirs target --skip-files '**/target/**' \
    "${DB_ARGS[@]}" --format sarif --output "/src/$REPORT_REL/fs.sarif" . || FS_STATUS=$?
if [[ ! -s "$REPORT_DIR/fs.sarif" ]]; then
    echo 'FAIL Trivy did not create the filesystem SARIF report' >&2
    if (( FS_STATUS == 0 )); then FS_STATUS=1; fi
fi
run_trivy sbom --severity HIGH,CRITICAL --exit-code 1 "${DB_ARGS[@]}" \
    --format sarif --output "/src/$REPORT_REL/sbom.sarif" "/src/$SBOM_REL" || SBOM_STATUS=$?
if [[ ! -s "$REPORT_DIR/sbom.sarif" ]]; then
    echo 'FAIL Trivy did not create the SBOM SARIF report' >&2
    if (( SBOM_STATUS == 0 )); then SBOM_STATUS=1; fi
fi
# Secret leakage has no acceptable severity threshold: every finding must be
# investigated. Keep this independent from both vulnerability scans.
run_trivy fs --scanners secret --exit-code 1 \
    --skip-dirs .git --skip-dirs target --skip-files '**/target/**' \
    "${DB_ARGS[@]}" --format sarif --output "/src/$REPORT_REL/secret.sarif" . || SECRET_STATUS=$?
if [[ ! -s "$REPORT_DIR/secret.sarif" ]]; then
    echo 'FAIL Trivy did not create the secret SARIF report' >&2
    if (( SECRET_STATUS == 0 )); then SECRET_STATUS=1; fi
fi
if (( FS_STATUS != 0 || SBOM_STATUS != 0 || SECRET_STATUS != 0 )); then
    printf 'FAIL Trivy scans: filesystem exit=%d, SBOM exit=%d, secret exit=%d\n' \
        "$FS_STATUS" "$SBOM_STATUS" "$SECRET_STATUS" >&2
    exit 1
fi
printf 'PASS Trivy filesystem and release SBOM vulnerability scans: no HIGH/CRITICAL findings; secret scan: no findings\n'
