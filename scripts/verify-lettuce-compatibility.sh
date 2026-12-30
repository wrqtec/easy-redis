#!/usr/bin/env bash
# Verify the exact supported Lettuce lines against the same production artifacts and
# real four-mode/fault-injection contracts. The compatibility revision is isolated
# from the project's normal Maven coordinates.
set -euo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
cd "$ROOT"

selection=${1:-all}
case "$selection" in
  all|6.1|7.8) ;;
  *)
    printf 'Usage: bash scripts/verify-lettuce-compatibility.sh [all|6.1|7.8]\n' >&2
    exit 2
    ;;
esac

java_cmd=java
javac_cmd=javac
if [[ -n ${JAVA_HOME:-} ]]; then
  java_cmd="$JAVA_HOME/bin/java"
  javac_cmd="$JAVA_HOME/bin/javac"
fi
[[ $("$javac_cmd" -version 2>&1) == 'javac 17'* ]] || {
  printf 'ER-525 compatibility verification requires JDK 17.\n' >&2
  exit 1
}
docker info >/dev/null 2>&1 || {
  printf 'ER-525 compatibility verification requires a working Docker daemon.\n' >&2
  exit 1
}
python_cmd=${PYTHON:-}
if [[ -z "$python_cmd" ]]; then
  if command -v python3 >/dev/null 2>&1 && python3 -c 'import sys' >/dev/null 2>&1; then
    python_cmd=python3
  else
    python_cmd=python
  fi
fi
"$python_cmd" -c 'import xml.etree.ElementTree' >/dev/null 2>&1 || {
  printf 'ER-525 compatibility verification requires Python with XML support.\n' >&2
  exit 1
}

output="$ROOT/target/lettuce-compatibility"
consumer="$ROOT/src/it/lettuce-compatibility-consumer"
if [[ $selection == all ]]; then
  rm -rf "$output"
else
  rm -rf "$output/$selection"
fi
mkdir -p "$output"
{
  "$java_cmd" -version 2>&1
  "$javac_cmd" -version 2>&1
  docker version --format 'dockerClient={{.Client.Version}} dockerServer={{.Server.Version}}'
  git rev-parse HEAD
} > "$output/environment.txt" 2>&1

project_version=$(./mvnw --batch-mode --no-transfer-progress -q -DforceStdout \
  -Dexpression=project.version help:evaluate)
# BEGIN RELEASE_LETTUCE_VERSION_SELECTION
project_version="${project_version//$'\r'/}"
base_version=${project_version%-SNAPSHOT}
requested_compat_revision="${base_version}-lettuce-compat-SNAPSHOT"
# prepare-release.sh runs versions:set to a literal release version, after which
# -Drevision cannot change module versions. Probe the version producer install
# will actually publish and pass that exact version to the external consumer.
resolved_compat_revision=$(./mvnw --batch-mode --no-transfer-progress -q -DforceStdout \
  -Dexpression=project.version "-Drevision=$requested_compat_revision" help:evaluate)
resolved_compat_revision="${resolved_compat_revision//$'\r'/}"
compat_revision="$requested_compat_revision"
if [[ "$resolved_compat_revision" != "$requested_compat_revision" ]]; then
  compat_revision="$project_version"
fi
# END RELEASE_LETTUCE_VERSION_SELECTION
printf 'projectVersion=%s\ncompatibilityRevision=%s\n' "$project_version" "$compat_revision" \
  > "$output/artifact-coordinates.properties"

# Compile and install complete main/test jars on the default line. -DskipTests still
# compiles the reusable contract sources. Do not select the root aggregator: its clean
# phase would delete the evidence directory created above.
./mvnw --batch-mode --no-transfer-progress \
  -pl easy-redis-test-support,easy-redis-core,easy-redis-monitor \
  "-Drevision=$compat_revision" -DskipTests clean install > "$output/install.log" 2>&1
grep -q 'Compiling .*source files' "$output/install.log" || {
  printf 'Default Lettuce production compilation did not compile source files.\n' >&2
  exit 1
}

copy_reports() {
  local destination=$1
  mkdir -p "$destination/reports"
  local reports=("$consumer/target/surefire-reports"/TEST-*CompatibilityIT.xml)
  if [[ -f ${reports[0]} ]]; then
    cp "${reports[@]}" "$destination/reports/"
  fi
  if [[ -f "$consumer/target/dependency-tree.txt" ]]; then
    cp "$consumer/target/dependency-tree.txt" "$destination/dependency-tree.txt"
  fi
  if [[ -d "$consumer/target/redis-test-diagnostics" ]]; then
    cp -R "$consumer/target/redis-test-diagnostics" "$destination/"
  fi
}

run_consumer() {
  local line=$1
  local lettuce=$2
  local netty=$3
  local destination="$output/$line"
  rm -rf "$destination"
  mkdir -p "$destination"

  local status=0
  ./mvnw --batch-mode --no-transfer-progress -f "$consumer/pom.xml" \
    "-Deasy.redis.version=$compat_revision" "-Dlettuce.version=$lettuce" \
    "-Dnetty.version=$netty" clean verify > "$destination/maven.log" 2>&1 || status=$?
  copy_reports "$destination"
  if [[ $status -ne 0 ]]; then
    printf 'status=FAIL\nexitCode=%s\n' "$status" > "$destination/summary.properties"
    return "$status"
  fi

  [[ -s "$destination/dependency-tree.txt" ]]
  local lettuce_entries
  lettuce_entries=$(grep 'io.lettuce:lettuce-core:jar:' "$destination/dependency-tree.txt" \
    | grep -v 'omitted for')
  [[ $(printf '%s\n' "$lettuce_entries" | wc -l) -eq 1 ]]
  grep -qF "io.lettuce:lettuce-core:jar:$lettuce:compile" <<< "$lettuce_entries"
  grep -qF "io.netty:netty-common:jar:$netty:compile" "$destination/dependency-tree.txt"
  if grep -E 'io.netty:netty-[^:]*:jar:[^:]*:compile' "$destination/dependency-tree.txt" \
      | grep -v 'omitted for' | grep -vF ":$netty:"; then
    printf 'A resolved Netty artifact does not match the selected line %s.\n' "$netty" >&2
    return 1
  fi

  local reports=("$destination/reports"/TEST-*CompatibilityIT.xml)
  [[ -f ${reports[0]} && ${#reports[@]} -eq 7 ]] || {
    printf 'Expected seven non-empty compatibility suites for Lettuce %s.\n' "$lettuce" >&2
    return 1
  }
  "$python_cmd" - "$destination" <<'PY'
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

root = Path(sys.argv[1])
expected = {
    'TEST-io.github.easyredis.core.contract.StandaloneCoreCompatibilityIT.xml',
    'TEST-io.github.easyredis.core.contract.MasterReplicaCoreCompatibilityIT.xml',
    'TEST-io.github.easyredis.core.contract.SentinelCoreCompatibilityIT.xml',
    'TEST-io.github.easyredis.core.contract.ClusterCoreCompatibilityIT.xml',
    'TEST-io.github.easyredis.core.contract.StandaloneFaultInjectionCompatibilityIT.xml',
    'TEST-io.github.easyredis.core.contract.SentinelFaultInjectionCompatibilityIT.xml',
    'TEST-io.github.easyredis.core.contract.ClusterReshardingCompatibilityIT.xml',
}
paths = sorted((root / 'reports').glob('TEST-*CompatibilityIT.xml'))
if {path.name for path in paths} != expected:
    raise SystemExit('Compatibility report set does not match the seven required suites.')
total = 0
for path in paths:
    if path.stat().st_size == 0:
        raise SystemExit(f'Empty compatibility report: {path}')
    suite = ET.parse(path).getroot()
    counts = {key: int(suite.attrib[key]) for key in ('tests', 'failures', 'errors', 'skipped')}
    if counts['tests'] <= 0 or any(counts[key] for key in ('failures', 'errors', 'skipped')):
        raise SystemExit(f'Non-passing compatibility report {path.name}: {counts}')
    total += counts['tests']
(root / 'report-verification.properties').write_text(
    f'status=PASS\ntestSuites={len(paths)}\ntests={total}\nfailures=0\nerrors=0\nskipped=0\n',
    encoding='ascii')
print(f'PASS_REPORTS_{root.name}: suites={len(paths)} tests={total} failures=0 errors=0 skipped=0')
PY
  printf 'status=PASS\nlettuceVersion=%s\nnettyVersion=%s\ntestSuites=%s\n' \
    "$lettuce" "$netty" "${#reports[@]}" > "$destination/summary.properties"
  printf 'PASS_LETTUCE_%s: seven real four-mode/fault suites, Netty %s\n' "$line" "$netty"
}

if [[ $selection == all || $selection == 6.1 ]]; then
  run_consumer 6.1 6.1.10.RELEASE 4.1.137.Final
fi

if [[ $selection == all || $selection == 7.8 ]]; then
  # Install the exact 7.8 main and test jars consumed below. Select modules rather
  # than the root aggregator so clean cannot delete the retained 6.1 evidence.
  ./mvnw --batch-mode --no-transfer-progress \
    -pl easy-redis-test-support,easy-redis-core,easy-redis-monitor \
    "-Drevision=$compat_revision" -Dlettuce.version=7.8.0.RELEASE \
    -Dnetty.version=4.2.20.Final -DskipTests clean install \
    > "$output/lettuce78-production-compile.log" 2>&1
  grep -q 'Compiling .*source files' "$output/lettuce78-production-compile.log" || {
    printf 'Lettuce 7.8 production compilation did not compile source files.\n' >&2
    exit 1
  }
  run_consumer 7.8 7.8.0.RELEASE 4.2.20.Final
fi
