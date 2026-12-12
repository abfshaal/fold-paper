#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
checks_dir="$(mktemp -d)"
trap 'rm -rf -- "$checks_dir"' EXIT
javac --release 17 -d "$checks_dir" app/src/main/java/dev/foldlauncher/HomeLayout.java app/src/main/java/dev/foldlauncher/DoubleTapMinimise.java docs/debug/HomeLayoutChecks.java
java -cp "$checks_dir" dev.foldlauncher.HomeLayoutChecks
