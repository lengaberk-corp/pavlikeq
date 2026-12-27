#!/usr/bin/env bash
set -euo pipefail

# Runs the deterministic JVM DSP regression & reference harness suite.
# Usage: JAVA_HOME=/path/to/jdk21 ./tools/benchmarks/run_jvm_benchmarks.sh

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

if [[ -z "${JAVA_HOME:-}" && -d "/home/gami/.jdks/java-21-openjdk" ]]; then
    export JAVA_HOME="/home/gami/.jdks/java-21-openjdk"
fi

echo "=== PavlikEQ JVM DSP Suite ==="
echo "JAVA_HOME=${JAVA_HOME:-<default>}"
java -version 2>&1 | head -n 1

cd "${REPO_ROOT}"
./gradlew testDebugUnitTest --rerun-tasks --console=plain --info | grep -E "METRIC |BUILD SUCCESSFUL|FAILED" || true

echo "=== XML Test Summary ==="
for f in app/build/test-results/testDebugUnitTest/TEST-*.xml; do
    [[ -f "$f" ]] || continue
    head -n 2 "$f" | tr '\n' ' ' | sed -E 's/.*name="([^"]+)".*tests="([0-9]+)".*skipped="([0-9]+)".*failures="([0-9]+)".*errors="([0-9]+)".*time="([^"]+)".*/\1: tests=\2 fail=\4 err=\5 skip=\3 time=\6s/'
    echo
done
