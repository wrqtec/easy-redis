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
REPORT_DIR=${2:-"$ROOT_DIR/target/trivy"}
VEX=${3:-"$ROOT_DIR/docs/security/easy-redis.openvex.json"}
resolve_repository_path() {
    local value=$1
    case "$value" in
      /*|[A-Za-z]:*) ;;
      *) value="$ROOT_DIR/$value" ;;
    esac
    printf '%s\n' "$value"
}
SBOM=$(resolve_repository_path "$SBOM")
REPORT_DIR=$(resolve_repository_path "$REPORT_DIR")
VEX=$(resolve_repository_path "$VEX")
SBOM_REL=${SBOM#"$ROOT_DIR"/}
REPORT_REL=${REPORT_DIR#"$ROOT_DIR"/}
VEX_REL=${VEX#"$ROOT_DIR"/}
IMAGE=${TRIVY_IMAGE:-aquasec/trivy:0.58.1@sha256:ab70a02200597efa04748f210f793936eb647cbcdb0ea69cc30b226d6f5a22c7}
mkdir -p "$REPORT_DIR"
for entry in "report directory:$REPORT_REL:$REPORT_DIR" "SBOM:$SBOM_REL:$SBOM" "OpenVEX:$VEX_REL:$VEX"; do
    IFS=: read -r label relative absolute <<<"$entry"
    if [[ "$relative" = "$absolute" || "$relative" = /* ]]; then
        printf 'FAIL %s must be inside the repository for the container mount\n' "$label" >&2
        exit 2
    fi
done
if [[ ! -s "$SBOM" ]]; then
    printf 'FAIL missing release SBOM: %s\n' "$SBOM" >&2
    exit 2
fi
if [[ ! -s "$VEX" ]]; then
    printf 'FAIL missing OpenVEX assessment: %s\n' "$VEX" >&2
    exit 2
fi
if ! command -v python >/dev/null 2>&1; then
    echo 'FAIL python is required to validate raw findings against OpenVEX' >&2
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
require_report() {
    local report=$1
    local status=$2
    if [[ ! -s "$report" ]]; then
        printf 'FAIL Trivy did not create %s\n' "$report" >&2
        return 1
    fi
    return "$status"
}
# Raw scans remain available for audit. They deliberately use exit-code 0 so
# findings do not stop later scans; operational scanner errors still fail.
FS_STATUS=0
SBOM_STATUS=0
FS_VEX_STATUS=0
SBOM_VEX_STATUS=0
SECRET_STATUS=0
MISCONFIG_STATUS=0
ASSESSMENT_STATUS=0
run_trivy fs --scanners vuln --severity HIGH,CRITICAL --exit-code 0 \
    --skip-dirs .git --skip-dirs .release-evidence --skip-dirs target --skip-files '**/target/**' \
    "${DB_ARGS[@]}" --format sarif --output "/src/$REPORT_REL/fs.sarif" . || FS_STATUS=$?
require_report "$REPORT_DIR/fs.sarif" "$FS_STATUS" || FS_STATUS=$?
run_trivy sbom --severity HIGH,CRITICAL --exit-code 0 "${DB_ARGS[@]}" \
    --format sarif --output "/src/$REPORT_REL/sbom.sarif" "/src/$SBOM_REL" || SBOM_STATUS=$?
require_report "$REPORT_DIR/sbom.sarif" "$SBOM_STATUS" || SBOM_STATUS=$?
# Only exact source-reviewed not_affected statements may filter findings. The
# validator below rejects both unassessed raw findings and stale VEX entries.
run_trivy fs --scanners vuln --severity HIGH,CRITICAL --exit-code 1 \
    --skip-dirs .git --skip-dirs .release-evidence --skip-dirs target --skip-files '**/target/**' \
    --vex "/src/$VEX_REL" "${DB_ARGS[@]}" \
    --format sarif --output "/src/$REPORT_REL/fs.vex.sarif" . || FS_VEX_STATUS=$?
require_report "$REPORT_DIR/fs.vex.sarif" "$FS_VEX_STATUS" || FS_VEX_STATUS=$?
run_trivy sbom --severity HIGH,CRITICAL --exit-code 1 --vex "/src/$VEX_REL" \
    "${DB_ARGS[@]}" --format sarif --output "/src/$REPORT_REL/sbom.vex.sarif" \
    "/src/$SBOM_REL" || SBOM_VEX_STATUS=$?
require_report "$REPORT_DIR/sbom.vex.sarif" "$SBOM_VEX_STATUS" || SBOM_VEX_STATUS=$?
# Secret leakage has no acceptable severity threshold: every finding must be
# investigated. Keep this independent from vulnerability scans and VEX.
run_trivy fs --scanners secret --exit-code 1 \
    --skip-dirs .git --skip-dirs .release-evidence --skip-dirs target --skip-files '**/target/**' \
    "${DB_ARGS[@]}" --format sarif --output "/src/$REPORT_REL/secret.sarif" . || SECRET_STATUS=$?
require_report "$REPORT_DIR/secret.sarif" "$SECRET_STATUS" || SECRET_STATUS=$?
# Configuration findings use their own report and are not filtered by OpenVEX.
run_trivy fs --scanners misconfig --severity HIGH,CRITICAL --exit-code 1 \
    --skip-dirs .git --skip-dirs .release-evidence --skip-dirs target --skip-files '**/target/**' \
    "${DB_ARGS[@]}" --format sarif --output "/src/$REPORT_REL/misconfig.sarif" . || MISCONFIG_STATUS=$?
require_report "$REPORT_DIR/misconfig.sarif" "$MISCONFIG_STATUS" || MISCONFIG_STATUS=$?
if [[ -s "$REPORT_DIR/fs.sarif" && -s "$REPORT_DIR/sbom.sarif" \
    && -s "$REPORT_DIR/fs.vex.sarif" && -s "$REPORT_DIR/sbom.vex.sarif" ]]; then
    python "$ROOT_DIR/scripts/verify-vex.py" "$VEX" \
        --raw "$REPORT_DIR/fs.sarif" --raw "$REPORT_DIR/sbom.sarif" \
        --filtered "$REPORT_DIR/fs.vex.sarif" --filtered "$REPORT_DIR/sbom.vex.sarif" \
        || ASSESSMENT_STATUS=$?
else
    ASSESSMENT_STATUS=1
fi
if (( FS_STATUS != 0 || SBOM_STATUS != 0 || FS_VEX_STATUS != 0 \
    || SBOM_VEX_STATUS != 0 || SECRET_STATUS != 0 || MISCONFIG_STATUS != 0 || ASSESSMENT_STATUS != 0 )); then
    printf 'FAIL Trivy scans: filesystem exit=%d, SBOM exit=%d, VEX filesystem exit=%d, VEX SBOM exit=%d, secret exit=%d, misconfig exit=%d, assessment exit=%d\n' \
        "$FS_STATUS" "$SBOM_STATUS" "$FS_VEX_STATUS" "$SBOM_VEX_STATUS" \
        "$SECRET_STATUS" "$MISCONFIG_STATUS" "$ASSESSMENT_STATUS" >&2
    exit 1
fi
printf 'PASS Trivy raw findings exactly match OpenVEX; filtered FS/SBOM vulnerability scans and secret/misconfig scans contain no findings\n'
