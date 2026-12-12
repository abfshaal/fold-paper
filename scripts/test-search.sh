#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd -- "$(dirname -- "$0")/.." && pwd)"
test_dir="$(mktemp -d)"
trap 'rm -rf -- "$test_dir"' EXIT
javac --release 17 -d "$test_dir" \
  "$project_dir/app/src/main/java/dev/foldlauncher/AppSearch.java" \
  "$project_dir/tests/AppSearchTest.java"
java -cp "$test_dir" AppSearchTest
