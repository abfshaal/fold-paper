#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd -- "$(dirname -- "$0")/.." && pwd)"
cd -- "$project_dir"
if [[ -z "${FOLD_ADB_ADDRESS:-}" && -f .adb.env ]]; then source .adb.env; fi
: "${FOLD_ADB_ADDRESS:?Set the current wireless debugging address}"
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
export FOLD_ADB_BIN="${FOLD_ADB_BIN:-adb}" FOLD_ADB_ADDRESS
probe_dir="$(mktemp -d)"
cleanup() {
  rm -rf -- "$probe_dir"
  "$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell rm -f /data/local/tmp/fold-keyboard-ui.jar || true
}
trap cleanup EXIT
mkdir "$probe_dir/dex"
javac --release 17 -cp "$ANDROID_HOME/platforms/android-35/android.jar" -d "$probe_dir" docs/debug/KeyboardUiDump.java
jar cf "$probe_dir/classes.jar" -C "$probe_dir" KeyboardUiDump.class
java -cp "$ANDROID_HOME/build-tools/35.0.0/lib/d8.jar" com.android.tools.r8.D8 \
    --min-api 32 --lib "$ANDROID_HOME/platforms/android-35/android.jar" \
    --output "$probe_dir/dex" "$probe_dir/classes.jar"
jar cf "$probe_dir/ui.jar" -C "$probe_dir/dex" classes.dex
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell rm -f /data/local/tmp/fold-keyboard-ui.jar
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" push "$probe_dir/ui.jar" /data/local/tmp/fold-keyboard-ui.jar
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell chmod 444 /data/local/tmp/fold-keyboard-ui.jar
python3 scripts/test-work-profile.py
