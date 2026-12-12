#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
checks_dir="$(mktemp -d)"
trap 'rm -rf -- "$checks_dir"' EXIT
javac --release 17 -d "$checks_dir" app/src/main/java/dev/foldlauncher/HomeArcLayout.java docs/debug/HomeArcLayoutChecks.java
java -cp "$checks_dir" dev.foldlauncher.HomeArcLayoutChecks
