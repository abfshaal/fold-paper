#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd -- "$(dirname -- "$0")/.." && pwd)"
args=(assembleDebug lintDebug --console=plain)
# An ARM64 build host may need an AOSP-derived native AAPT2, supplied by the caller.
if [[ -n "${AAPT2:-}" ]]; then
  args+=("-Pandroid.aapt2FromMavenOverride=$AAPT2")
fi
cd -- "$project_dir"
exec ./gradlew "${args[@]}" "$@"
