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

# Compare complete reactor dependency graphs; registration is not compatibility proof.
set -Eeuo pipefail
IFS=$'\n\t'
SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)"
SCRIPT_PATH="$SCRIPT_DIR/$(basename -- "${BASH_SOURCE[0]}")"
PLUGIN='org.apache.maven.plugins:maven-dependency-plugin:3.8.1:tree'
HEADER=$'base_tree_sha256\thead_tree_sha256\treason\tcompatibility_impact\tverification'

fail() {
  printf 'Dependency review error: %s\n' "$1" >&2
  exit 1
}

absolute_dir() {
  local path="$1"
  [[ "$path" == /* ]] || fail "directory must be absolute: $path"
  [[ -d "$path" ]] || fail "directory does not exist: $path"
  (cd -- "$path" && pwd -P)
}

output_path() {
  local path="$1"
  [[ "$path" == /* ]] || fail "output directory must be absolute: $path"
  if [[ -e "$path" && ! -d "$path" ]]; then
    fail "output path is not a directory: $path"
  fi
  if [[ -d "$path" ]]; then
    (cd -- "$path" && pwd -P)
  else
    local parent
    parent="$(dirname -- "$path")"
    [[ -d "$parent" ]] || fail "output parent must already exist: $parent"
    (cd -- "$parent" && printf '%s/%s\n' "$(pwd -P)" "$(basename -- "$path")")
  fi
}

contains_path() {
  local parent="$1" child="$2"
  [[ "$child" == "$parent" || "$child" == "$parent/"* ]]
}

sha256_file() {
  local file="$1" hash
  if command -v sha256sum >/dev/null 2>&1; then
    hash="$(sha256sum "$file")"
  elif command -v shasum >/dev/null 2>&1; then
    hash="$(shasum -a 256 "$file")"
  else
    fail 'sha256sum or shasum is required'
  fi
  printf '%s\n' "${hash%% *}"
}

require_java17() {
  local java_bin version
  if [[ -n "${JAVA_HOME:-}" ]]; then
    java_bin="$JAVA_HOME/bin/java"
  else
    java_bin="$(command -v java || true)"
  fi
  [[ -n "$java_bin" && -x "$java_bin" ]] || fail 'JDK 17 java executable is required'
  version="$("$java_bin" -version 2>&1)" || fail 'unable to execute java -version'
  [[ "$version" == *'version "17.'* || "$version" == *'version "17"'* ]] || \
    fail "JDK 17 is required; java -version reported: ${version%%$'\n'*}"
}

read_revision() {
  local pom="$1" line revision=''
  while IFS= read -r line; do
    if [[ "$line" =~ \<revision\>([^<]+)\</revision\> ]]; then
      revision="${BASH_REMATCH[1]}"
      break
    fi
  done <"$pom"
  [[ "$revision" =~ ^[0-9A-Za-z._-]+$ ]] || fail "cannot read a safe revision from $pom"
  printf '%s\n' "$revision"
}

normalize_tree() {
  local input="$1" output="$2" line
  : >"$output"
  while IFS= read -r line || [[ -n "$line" ]]; do
    line="${line%$'\r'}"
    # Maven may add this annotation depending on resolver warmth. It does not
    # change the selected coordinate, scope, path or conflict resolution.
    printf '%s\n' "${line//; scope not updated to compile/}" >>"$output"
  done <"$input"
  [[ -s "$output" ]] || fail "Maven produced an empty dependency tree: $input"
  grep -Eq '^[[:space:]]*[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:' "$output" || \
    fail "Maven output is not a dependency tree: $input"
}

generate_tree() {
  local role="$1" source_dir="$2" revision="$3" raw="$4" log="$5"
  if ! (cd -- "$source_dir" && bash -- "$HEAD_DIR/mvnw" \
    --batch-mode --no-transfer-progress -f "$source_dir/pom.xml" \
    "-Drevision=$revision" "$PLUGIN" -Dverbose=true -DappendOutput=true \
    "-DoutputFile=$raw") >"$log" 2>&1; then
    fail "$role Maven dependency:tree failed; see $log"
  fi
  [[ -f "$raw" ]] || fail "$role Maven did not create $raw"
}

write_metadata() {
  local output="$1" base="$2" head="$3" revision="$4" base_hash="$5" head_hash="$6"
  {
    printf 'base_dir=%s\n' "$base"
    printf 'head_dir=%s\n' "$head"
    printf 'revision=%s\n' "$revision"
    printf 'plugin=%s\n' "$PLUGIN"
    printf 'base_tree_sha256=%s\n' "$base_hash"
    printf 'head_tree_sha256=%s\n' "$head_hash"
  } >"$output/metadata.properties"
}

validate_registry() {
  local registry="$1" expected_base="$2" expected_head="$3" match_output="$4"
  [[ -f "$registry" ]] || \
    fail "dependency graph changed; register the exact base/head hashes in $registry"
  local line raw rest field header line_number=1 matches=0
  local -a fields
  exec 3<"$registry"
  IFS= read -r header <&3 || fail "dependency registry is empty: $registry"
  header="${header%$'\r'}"
  [[ "$header" == "$HEADER" ]] || fail "invalid dependency registry header in $registry"
  : >"$match_output"
  while IFS= read -r raw <&3 || [[ -n "$raw" ]]; do
    ((line_number+=1))
    line="${raw%$'\r'}"
    [[ "$line" != *$'\r'* ]] || fail "embedded CR in $registry line $line_number"
    fields=()
    rest="$line"
    while [[ "$rest" == *$'\t'* ]]; do
      fields+=("${rest%%$'\t'*}")
      rest="${rest#*$'\t'}"
    done
    fields+=("$rest")
    [[ "${#fields[@]}" -eq 5 ]] || fail "$registry line $line_number must have exactly five TSV fields"
    for field in "${fields[@]}"; do
      [[ "$field" =~ [^[:space:]] ]] || fail "$registry line $line_number has an empty field"
    done
    [[ "${fields[0]}" =~ ^[0-9a-f]{64}$ ]] || fail "$registry line $line_number has an invalid base SHA-256 (length=${#fields[0]})"
    [[ "${fields[1]}" =~ ^[0-9a-f]{64}$ ]] || fail "$registry line $line_number has an invalid head SHA-256"
    if [[ "${fields[0]}" == "$expected_base" && "${fields[1]}" == "$expected_head" ]]; then
      printf '%s\n' "$line" >>"$match_output"
      ((matches+=1))
    fi
  done
  exec 3<&-
  [[ "$matches" -gt 0 ]] || \
    fail "no registry row matches base=$expected_base head=$expected_head"
}

run_review() {
  local base_arg='' head_arg='' output_arg=''
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --base-dir)
        [[ $# -ge 2 ]] || fail '--base-dir requires a value'
        base_arg="$2"
        shift 2
        ;;
      --head-dir)
        [[ $# -ge 2 ]] || fail '--head-dir requires a value'
        head_arg="$2"
        shift 2
        ;;
      --output-dir)
        [[ $# -ge 2 ]] || fail '--output-dir requires a value'
        output_arg="$2"
        shift 2
        ;;
      *) fail "unknown argument: $1" ;;
    esac
  done
  [[ -n "$base_arg" && -n "$head_arg" && -n "$output_arg" ]] || \
    fail 'usage: verify-dependency-diff.sh --base-dir DIR --head-dir DIR --output-dir DIR'
  command -v diff >/dev/null 2>&1 || fail 'diff is required'
  command -v cmp >/dev/null 2>&1 || fail 'cmp is required'

  BASE_DIR="$(absolute_dir "$base_arg")"
  HEAD_DIR="$(absolute_dir "$head_arg")"
  OUTPUT_DIR="$(output_path "$output_arg")"
  ! contains_path "$BASE_DIR" "$HEAD_DIR" && ! contains_path "$HEAD_DIR" "$BASE_DIR" || \
    fail 'base and head directories must be distinct and non-nested'
  ! contains_path "$BASE_DIR" "$OUTPUT_DIR" && ! contains_path "$HEAD_DIR" "$OUTPUT_DIR" && \
    ! contains_path "$OUTPUT_DIR" "$BASE_DIR" && ! contains_path "$OUTPUT_DIR" "$HEAD_DIR" || \
    fail 'output, base and head directories must not contain one another'
  [[ -f "$BASE_DIR/pom.xml" && -f "$HEAD_DIR/pom.xml" ]] || fail 'base and head must both contain pom.xml'
  [[ -f "$HEAD_DIR/mvnw" ]] || fail 'head Maven Wrapper is missing'

  if [[ -d "$OUTPUT_DIR" ]]; then
    local -a entries
    shopt -s nullglob dotglob
    entries=("$OUTPUT_DIR"/*)
    shopt -u nullglob dotglob
    [[ "${#entries[@]}" -eq 0 ]] || fail "output directory must be empty: $OUTPUT_DIR"
  else
    mkdir -- "$OUTPUT_DIR" || fail "cannot create output directory: $OUTPUT_DIR"
  fi
  require_java17
  local revision base_raw head_raw base_hash head_hash
  revision="$(read_revision "$HEAD_DIR/pom.xml")"
  base_raw="$OUTPUT_DIR/base-tree.raw.txt"
  head_raw="$OUTPUT_DIR/head-tree.raw.txt"
  # Cold verbose resolution can annotate the same scope differently. Warm both
  # sides before capture; retain those logs and never strip real graph details.
  generate_tree base "$BASE_DIR" "$revision" "$OUTPUT_DIR/base-warmup.raw.txt" "$OUTPUT_DIR/base-warmup-maven.log"
  generate_tree head "$HEAD_DIR" "$revision" "$OUTPUT_DIR/head-warmup.raw.txt" "$OUTPUT_DIR/head-warmup-maven.log"
  generate_tree base "$BASE_DIR" "$revision" "$base_raw" "$OUTPUT_DIR/base-maven.log"
  generate_tree head "$HEAD_DIR" "$revision" "$head_raw" "$OUTPUT_DIR/head-maven.log"
  normalize_tree "$base_raw" "$OUTPUT_DIR/base-tree.txt"
  normalize_tree "$head_raw" "$OUTPUT_DIR/head-tree.txt"
  base_hash="$(sha256_file "$OUTPUT_DIR/base-tree.txt")"
  head_hash="$(sha256_file "$OUTPUT_DIR/head-tree.txt")"
  printf '%s\n' "$base_hash" >"$OUTPUT_DIR/base-tree.sha256"
  printf '%s\n' "$head_hash" >"$OUTPUT_DIR/head-tree.sha256"
  write_metadata "$OUTPUT_DIR" "$BASE_DIR" "$HEAD_DIR" "$revision" "$base_hash" "$head_hash"

  if cmp -s "$OUTPUT_DIR/base-tree.txt" "$OUTPUT_DIR/head-tree.txt"; then
    : >"$OUTPUT_DIR/dependency.diff"
    printf 'PASS_NO_DEPENDENCY_CHANGE\n'
    return 0
  fi
  local diff_status=0
  diff -u "$OUTPUT_DIR/base-tree.txt" "$OUTPUT_DIR/head-tree.txt" >"$OUTPUT_DIR/dependency.diff" || diff_status=$?
  [[ "$diff_status" -eq 1 ]] || fail "diff failed with status $diff_status"
  validate_registry "$HEAD_DIR/config/compatibility/dependency-updates.tsv" \
    "$base_hash" "$head_hash" "$OUTPUT_DIR/registry-match.tsv"
  printf 'REGISTERED_DEPENDENCY_CHANGE — COMPATIBILITY NOT PROVEN\n'
}

run_self_test() {
  [[ $# -eq 0 ]] || fail '--self-test does not accept other arguments'
  local work fake_bin base head output tree
  work="$(mktemp -d "${TMPDIR:-/tmp}/easy-redis-dependency-review.XXXXXX")"
  trap 'rm -rf -- "$work"' EXIT
  fake_bin="$work/bin"
  base="$work/base"
  head="$work/head"
  mkdir -p "$fake_bin" "$base/config/compatibility" "$head/config/compatibility"
  cat >"$base/pom.xml" <<'EOF'
<project><properties><revision>1.2.3</revision></properties></project>
EOF
  cp "$base/pom.xml" "$head/pom.xml"
  cat >"$fake_bin/java" <<'SH'
#!/usr/bin/env bash
printf 'openjdk version "17.0.13" 2026-01-01\n' >&2
SH
  cat >"$head/mvnw" <<'SH'
#!/usr/bin/env bash
set -Eeuo pipefail
role=unknown
output=
original_args="$*"
printf 'wrapper=%s\n' "$0" >>"$FAKE_MAVEN_LOG"
while [[ $# -gt 0 ]]; do
  case "$1" in
    -f)
      [[ "$2" == */base/pom.xml ]] && role=base
      [[ "$2" == */head/pom.xml ]] && role=head
      shift 2
      ;;
    -DoutputFile=*) output="${1#*=}"; shift ;;
    *) shift ;;
  esac
done
printf 'role=%s args=%s output=%s\n' "$role" "$original_args" "$output" >>"$FAKE_MAVEN_LOG"
[[ "$role" != unknown && -n "$output" ]] || exit 64
printf '%s\n' "$original_args" >"$FAKE_ARGS_LOG.$role"
[[ "${FAKE_FAIL_ROLE:-}" != "$role" ]] || exit 42
if [[ "${FAKE_EMPTY_ROLE:-}" == "$role" ]]; then
  : >"$output"
  exit 0
fi
if [[ "$role" == base ]]; then
  source="$FAKE_BASE_TREE"
else
  source="$FAKE_HEAD_TREE"
fi
while IFS= read -r line || [[ -n "$line" ]]; do
  printf '%s\n' "$line" >>"$output"
done <"$source"
if [[ "${FAKE_COLD_VERBOSE:-0}" == 1 && "$role" == base ]]; then
  : >"$FAKE_COLD_MARKER"
  sed -i '$s/$/; scope not updated to compile/' "$output"
fi
SH
  chmod +x "$fake_bin/java" "$head/mvnw"
  export FAKE_MAVEN_LOG="$work/maven.log" FAKE_ARGS_LOG="$work/maven-args"
  export FAKE_BASE_TREE="$work/base-input.txt" FAKE_HEAD_TREE="$work/head-input.txt"
  cat >"$work/tree-v1.txt" <<'EOF'
io.github.easyredis:easy-redis-core:jar:1.2.3:compile
+- io.github.easyredis:easy-redis-spi:jar:1.2.3:compile
\- org.example:direct:jar:1.0:compile
   \- org.example:transitive:jar:1.0:runtime
EOF
  cp "$work/tree-v1.txt" "$FAKE_BASE_TREE"
  cp "$work/tree-v1.txt" "$FAKE_HEAD_TREE"

  run_review_test() {
    local name="$1" expected="$2"
    shift 2
    output="$work/output-$name"
    if env -u JAVA_HOME PATH="$fake_bin:$PATH" bash "$SCRIPT_PATH" \
      --base-dir "$base" --head-dir "$head" --output-dir "$output" \
      >"$work/$name.log" 2>&1; then
      [[ "$expected" == pass ]] || fail "self-test $name unexpectedly passed"
    else
      [[ "$expected" == fail ]] || {
        printf 'Self-test %s failed unexpectedly:\n' "$name" >&2
        while IFS= read -r line || [[ -n "$line" ]]; do printf '%s\n' "$line" >&2; done <"$work/$name.log"
        exit 1
      }
    fi
  }
  assert_log() {
    local name="$1" expected="$2"
    grep -qF -- "$expected" "$work/$name.log" || \
      fail "self-test $name did not report: $expected"
  }
  register_pair() {
    local source="$1"
    local base_hash head_hash
    base_hash="$(<"$source/base-tree.sha256")"
    head_hash="$(<"$source/head-tree.sha256")"
    printf '%s\n%s\t%s\t%s\t%s\t%s\n' "$HEADER" "$base_hash" "$head_hash" \
      'security patch' 'no public API change; runtime review required' 'self-test plus required CI matrix' \
      >"$head/config/compatibility/dependency-updates.tsv"
  }

  run_review_test unchanged pass
  grep -q 'PASS_NO_DEPENDENCY_CHANGE' "$work/unchanged.log" || fail 'self-test missing unchanged result'
  [[ ! -s "$work/output-unchanged/dependency.diff" ]] || fail 'self-test unchanged diff is not empty'
  for tree in base head; do
    grep -q -- '-Drevision=1.2.3' "$FAKE_ARGS_LOG.$tree" || fail "self-test $tree revision argument missing"
    grep -q -- 'org.apache.maven.plugins:maven-dependency-plugin:3.8.1:tree' "$FAKE_ARGS_LOG.$tree" || fail "self-test $tree plugin argument missing"
    grep -q -- '-Dverbose=true' "$FAKE_ARGS_LOG.$tree" || fail "self-test $tree verbose argument missing"
    grep -q -- '-DappendOutput=true' "$FAKE_ARGS_LOG.$tree" || fail "self-test $tree append argument missing"
    grep -q -- '--batch-mode' "$FAKE_ARGS_LOG.$tree" || fail "self-test $tree batch argument missing"
    grep -q -- '--no-transfer-progress' "$FAKE_ARGS_LOG.$tree" || fail "self-test $tree transfer argument missing"
  done
  [[ "$(grep -c 'wrapper=' "$FAKE_MAVEN_LOG")" -eq 4 ]] || fail 'self-test did not warm and capture both Maven trees'
  [[ "$(grep -c "wrapper=$head/mvnw" "$FAKE_MAVEN_LOG")" -eq 4 ]] || fail 'self-test did not use head Wrapper for both trees'
  cp "$fake_bin/java" "$work/java17"
  cat >"$fake_bin/java" <<'SH'
#!/usr/bin/env bash
printf 'openjdk version "1.8.0_462"\n' >&2
SH
  run_review_test wrong-jdk fail
  assert_log wrong-jdk 'JDK 17 is required'
  cp "$work/java17" "$fake_bin/java"
  FAKE_COLD_VERBOSE=1 FAKE_COLD_MARKER="$work/cold-marker" run_review_test cold-resolution pass
  [[ ! -s "$work/output-cold-resolution/dependency.diff" ]] || fail 'self-test cold resolution caused a false diff'
  grep -qF '; scope not updated to compile' "$work/output-cold-resolution/base-tree.raw.txt" \
    "$work/output-cold-resolution/head-tree.raw.txt" || \
    fail 'self-test did not preserve the raw Maven annotation'
  if grep -qF '; scope not updated to compile' "$work/output-cold-resolution/base-tree.txt" \
      "$work/output-cold-resolution/head-tree.txt"; then
    fail 'self-test retained the non-semantic Maven annotation in the normalized tree'
  fi
  mkdir "$work/output-precreated-empty"
  run_review_test precreated-empty pass

  sed 's/org.example:direct:jar:1.0/org.example:direct:jar:1.1/' "$work/tree-v1.txt" >"$FAKE_HEAD_TREE"
  run_review_test direct-unregistered fail
  assert_log direct-unregistered 'dependency graph changed; register the exact base/head hashes'
  grep -q '^+.*org.example:direct:jar:1.1' "$work/output-direct-unregistered/dependency.diff" || \
    fail 'self-test direct dependency change was not detected'
  register_pair "$work/output-direct-unregistered"
  run_review_test direct-registered pass
  grep -q 'REGISTERED_DEPENDENCY_CHANGE — COMPATIBILITY NOT PROVEN' "$work/direct-registered.log" || \
    fail 'self-test registered result is missing'
  [[ -s "$work/output-direct-registered/registry-match.tsv" ]] || fail 'self-test matching registration was not preserved'

  cp "$work/tree-v1.txt" "$FAKE_HEAD_TREE"
  sed 's/org.example:transitive:jar:1.0/org.example:transitive:jar:2.0/' "$work/tree-v1.txt" >"$FAKE_HEAD_TREE"
  run_review_test transitive fail
  grep -q 'org.example:transitive:jar:2.0' "$work/output-transitive/dependency.diff" || fail 'self-test missed transitive change'
  sed 's/org.example:transitive:jar:1.0:runtime/org.example:transitive:jar:1.0:compile/' "$work/tree-v1.txt" >"$FAKE_HEAD_TREE"
  run_review_test scope fail
  sed 's/   \\- org.example:transitive/      \\- org.example:transitive/' "$work/tree-v1.txt" >"$FAKE_HEAD_TREE"
  run_review_test module-path fail
  printf '%s\n' '      (org.example:conflict:jar:2.0:compile - omitted for conflict with 1.0)' >>"$FAKE_HEAD_TREE"
  run_review_test conflict fail
  grep -q 'omitted for conflict' "$work/output-conflict/dependency.diff" || fail 'self-test missed conflict omission change'

  register_pair "$work/output-direct-unregistered"
  run_review_test stale-pair fail
  assert_log stale-pair 'no registry row matches'
  : >"$head/config/compatibility/dependency-updates.tsv"
  run_review_test empty-registry fail
  assert_log empty-registry 'dependency registry is empty'
  printf '%s\n' "$HEADER" >"$head/config/compatibility/dependency-updates.tsv"
  run_review_test header-only-registry fail
  assert_log header-only-registry 'no registry row matches'
  printf '%s\n%s\t%s\t\timpact\ttest\n' "$HEADER" "$(printf 'a%.0s' {1..64})" "$(printf 'b%.0s' {1..64})" \
    >"$head/config/compatibility/dependency-updates.tsv"
  run_review_test empty-field fail
  assert_log empty-field 'has an empty field'
  printf '%s\nnot-a-hash\t%s\treason\timpact\ttest\n' "$HEADER" "$(printf 'b%.0s' {1..64})" \
    >"$head/config/compatibility/dependency-updates.tsv"
  run_review_test bad-hash fail
  assert_log bad-hash 'has an invalid base SHA-256'
  printf '%s\n%s\t%s\treason\timpact\n' "$HEADER" "$(printf 'a%.0s' {1..64})" "$(printf 'b%.0s' {1..64})" \
    >"$head/config/compatibility/dependency-updates.tsv"
  run_review_test four-fields fail
  assert_log four-fields 'exactly five TSV fields'
  printf 'wrong\theader\n' >"$head/config/compatibility/dependency-updates.tsv"
  run_review_test bad-header fail
  assert_log bad-header 'invalid dependency registry header'

  cp "$work/tree-v1.txt" "$FAKE_HEAD_TREE"
  while IFS= read -r line || [[ -n "$line" ]]; do printf '%s\r\n' "$line"; done <"$work/tree-v1.txt" >"$FAKE_BASE_TREE"
  run_review_test crlf pass
  cp "$work/tree-v1.txt" "$FAKE_BASE_TREE"
  FAKE_FAIL_ROLE=base run_review_test maven-base-failure fail
  assert_log maven-base-failure 'base Maven dependency:tree failed'
  FAKE_FAIL_ROLE=head run_review_test maven-head-failure fail
  assert_log maven-head-failure 'head Maven dependency:tree failed'
  FAKE_EMPTY_ROLE=head run_review_test empty-tree fail
  assert_log empty-tree 'Maven produced an empty dependency tree'

  cat >"$fake_bin/diff" <<'SH'
#!/usr/bin/env bash
exit 2
SH
  chmod +x "$fake_bin/diff"
  sed 's/org.example:direct:jar:1.0/org.example:direct:jar:1.1/' "$work/tree-v1.txt" >"$FAKE_HEAD_TREE"
  run_review_test diff-failure fail
  assert_log diff-failure 'diff failed with status 2'
  rm "$fake_bin/diff"

  mkdir "$work/nonempty"
  printf 'occupied\n' >"$work/nonempty/file"
  if env -u JAVA_HOME PATH="$fake_bin:$PATH" bash "$SCRIPT_PATH" \
    --base-dir "$base" --head-dir "$head" --output-dir "$work/nonempty" >/dev/null 2>&1; then
    fail 'self-test accepted a non-empty output directory'
  fi
  if env -u JAVA_HOME PATH="$fake_bin:$PATH" bash "$SCRIPT_PATH" \
    --base-dir "$base" --head-dir "$base" --output-dir "$work/same-output" >/dev/null 2>&1; then
    fail 'self-test accepted identical base/head directories'
  fi
  if env -u JAVA_HOME PATH="$fake_bin:$PATH" bash "$SCRIPT_PATH" \
    --base-dir "$base" --head-dir "$head" --output-dir "$head/nested-output" >/dev/null 2>&1; then
    fail 'self-test accepted output nested under head'
  fi
  mkdir "$base/nested-head"
  if env -u JAVA_HOME PATH="$fake_bin:$PATH" bash "$SCRIPT_PATH" \
    --base-dir "$base" --head-dir "$base/nested-head" --output-dir "$work/nested-source-output" >/dev/null 2>&1; then
    fail 'self-test accepted nested base/head source directories'
  fi
  if env -u JAVA_HOME PATH="$fake_bin:$PATH" bash "$SCRIPT_PATH" \
    --base-dir "$base" --head-dir "$head" --output-dir relative >/dev/null 2>&1; then
    fail 'self-test accepted a relative output directory'
  fi
  if bash "$SCRIPT_PATH" --self-test unexpected >/dev/null 2>&1; then
    fail 'self-test accepted extra --self-test arguments'
  fi
  trap - EXIT
  rm -rf -- "$work"
  printf 'PASS: dependency graph review self-tests are fail-closed.\n'
}

if [[ "${1:-}" == '--self-test' ]]; then
  shift
  run_self_test "$@"
else
  run_review "$@"
fi
