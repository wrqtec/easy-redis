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

# Build two isolated copies of the same source tree and compare release artifacts.
set -Eeuo pipefail
IFS=$'\n\t'

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
REPORT_DIR="${REPRO_REPORT_DIR:-$ROOT_DIR/.reproducible-build}"

fail() {
  printf 'Reproducible-build error: %s\n' "$1" >&2
  exit 1
}

for command_name in bash tar mktemp find sort diff grep; do
  command -v "$command_name" >/dev/null 2>&1 || \
    fail "required command '$command_name' is not installed."
done
if command -v sha256sum >/dev/null 2>&1; then
  hash_file() { sha256sum "$1"; }
elif command -v shasum >/dev/null 2>&1; then
  hash_file() { shasum -a 256 "$1"; }
else
  fail "sha256sum or shasum is required."
fi
[[ -x "$ROOT_DIR/mvnw" ]] || fail "Maven Wrapper is missing or not executable: $ROOT_DIR/mvnw"
[[ -n "$REPORT_DIR" && "$REPORT_DIR" != "/" ]] || fail "unsafe REPRO_REPORT_DIR: $REPORT_DIR"
mkdir -p -- "$REPORT_DIR"
REPORT_DIR="$(cd -- "$REPORT_DIR" && pwd)"
rm -f -- "$REPORT_DIR"/{first-build.log,second-build.log,first.sha256,second.sha256,reproducibility.diff,source.txt,result.txt}

work_dir="$(mktemp -d "${TMPDIR:-/tmp}/easy-redis-repro.XXXXXX")"
trap 'rm -rf -- "$work_dir"' EXIT
first_source="$work_dir/source-first"
second_source="$work_dir/source-second"
repository="$work_dir/maven-repository"
mkdir -p -- "$first_source" "$second_source" "$repository"

# Excluding VCS metadata and previous outputs makes both builds independent of
# local Git state. Both copies originate from this one source tree/commit.
copy_source() {
  local destination="$1"
  (cd "$ROOT_DIR" && tar \
    --exclude='./.git' \
    --exclude='./.reproducible-build' \
    --exclude='target' \
    --exclude='*/target' \
    --exclude='.flattened-pom.xml' \
    --exclude='*/.flattened-pom.xml' \
    -cf - .) | (cd "$destination" && tar -xf -)
}
copy_source "$first_source"
copy_source "$second_source"

release_requested=false
if [[ -n "${RELEASE_OWNER:-}" || -n "${RELEASE_GROUP_ID:-}" || -n "${RELEASE_VERSION:-}" ]]; then
  release_requested=true
  for name in RELEASE_OWNER RELEASE_GROUP_ID RELEASE_VERSION; do
    [[ -n "${!name:-}" ]] || fail "$name is required when any release coordinate is supplied."
  done
fi

prepare_copy() {
  local source_dir="$1"
  if [[ "$release_requested" == true ]]; then
    (cd "$source_dir" && ./scripts/prepare-release.sh)
  fi
}
prepare_copy "$first_source"
prepare_copy "$second_source"

build_copy() {
  local source_dir="$1"
  local log_file="$2"
  local native_repository="$repository"
  if command -v cygpath >/dev/null 2>&1; then
    native_repository="$(cygpath -m "$repository")"
  fi
  # ADR-29: reproducibility covers exactly the supported 2.x publications;
  # frozen Boot 2/3 legacy modules are not part of the release artifact set.
  local published_modules
  published_modules="$(sed -e 's/#.*//' -e '/^[[:space:]]*$/d' \
    "$ROOT_DIR/config/release/published-modules.txt" | paste -sd, -)"
  [[ -n "$published_modules" ]] || fail "published-module list is empty"
  local maven_args=(--batch-mode --no-transfer-progress
    "-Dmaven.repo.local=$native_repository"
    -pl ".,$published_modules" -am
    -Pquality,release-artifacts clean verify)
  if [[ "$release_requested" == true ]]; then
    maven_args=("-Drevision=$RELEASE_VERSION" "-Downer=$RELEASE_OWNER" "${maven_args[@]}")
  fi
  printf 'Building isolated copy: %s\n' "$source_dir"
  (cd "$source_dir" && TZ=UTC LC_ALL=C ./mvnw "${maven_args[@]}") 2>&1 | tee "$log_file"
}

build_copy "$first_source" "$REPORT_DIR/first-build.log"
build_copy "$second_source" "$REPORT_DIR/second-build.log"

write_manifest() {
  local source_dir="$1"
  local output="$2"
  # Invoker clones (target/it) and their private local repository are test
  # scaffolding, not release artifacts: consumer JARs embed uncontrolled
  # timestamps. They must not pollute the release-artifact manifest.
  (cd "$source_dir" && \
    while IFS= read -r -d '' artifact; do
      hash_file "$artifact"
    done < <(find . -type f \
      \( -path '*/target/*.jar' -o -path '*/target/flattened-pom.xml' \
        -o -path './target/easy-redis-sbom.json' \) \
      ! -path '*/target/it/*' ! -path '*/target/local-repo/*' \
      ! -name 'original-*.jar' -print0 | LC_ALL=C sort -z)) > "$output"
  [[ -s "$output" ]] || fail "no JARs or flattened POMs were produced in $source_dir"
}

write_manifest "$first_source" "$REPORT_DIR/first.sha256"
write_manifest "$second_source" "$REPORT_DIR/second.sha256"

{
  if commit="$(git -C "$ROOT_DIR" rev-parse HEAD 2>/dev/null)"; then
    printf 'source_commit=%s\n' "$commit"
  else
    printf 'source_commit=unavailable (source archive; both copies use the same tree)\n'
  fi
  printf 'workflow_sha=%s\n' "${GITHUB_SHA:-unavailable}"
  java -version 2>&1
} > "$REPORT_DIR/source.txt"

if ! diff -u "$REPORT_DIR/first.sha256" "$REPORT_DIR/second.sha256" \
    > "$REPORT_DIR/reproducibility.diff"; then
  printf 'Artifacts differ between isolated builds. See %s\n' \
    "$REPORT_DIR/reproducibility.diff" >&2
  cat "$REPORT_DIR/reproducibility.diff" >&2
  exit 1
fi

artifact_count="$(wc -l < "$REPORT_DIR/first.sha256")"
artifact_count="${artifact_count//[[:space:]]/}"
printf 'PASS: %s artifacts are byte-for-byte reproducible.\n' "$artifact_count" | \
  tee "$REPORT_DIR/result.txt"
printf 'Manifests and build logs retained in %s\n' "$REPORT_DIR"
