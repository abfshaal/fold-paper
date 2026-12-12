#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd -- "$(dirname -- "$0")/.." && pwd)"
cd -- "$project_dir"
if [[ -z "${FOLD_ADB_ADDRESS:-}" && -f .adb.env ]]; then source .adb.env; fi
: "${FOLD_ADB_ADDRESS:?Run scripts/connect-phone.sh or set FOLD_ADB_ADDRESS first}"
: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK}"
export FOLD_ADB_BIN="${FOLD_ADB_BIN:-adb}" FOLD_ADB_ADDRESS
side="${1:-both}"
[[ "$side" == left || "$side" == right || "$side" == both ]] || { printf 'Use left, right, or both.\n' >&2; exit 2; }
./scripts/build-android.sh
probe_dir="$(mktemp -d)"
trap 'rm -rf -- "$probe_dir"' EXIT
mkdir "$probe_dir/dex"
classes=app/build/intermediates/compile_app_classes_jar/debug/bundleDebugClassesToCompileJar/classes.jar
javac --release 17 -cp "$classes:$ANDROID_HOME/platforms/android-35/android.jar" \
    -d "$probe_dir" docs/debug/PaneEngineProbe.java
jar cf "$probe_dir/probe-classes.jar" -C "$probe_dir" PaneEngineProbe.class
java -cp "$ANDROID_HOME/build-tools/35.0.0/lib/d8.jar" com.android.tools.r8.D8 \
    --min-api 32 --lib "$ANDROID_HOME/platforms/android-35/android.jar" --classpath "$classes" \
    --output "$probe_dir/dex" "$probe_dir/probe-classes.jar"
jar cf "$probe_dir/probe.jar" -C "$probe_dir/dex" classes.dex
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" install -r app/build/outputs/apk/debug/app-debug.apk
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell rm -f /data/local/tmp/fold-task-probe.jar /data/local/tmp/fold-launcher-test.apk
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" push "$probe_dir/probe.jar" /data/local/tmp/fold-task-probe.jar
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" push app/build/outputs/apk/debug/app-debug.apk /data/local/tmp/fold-launcher-test.apk
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell chmod 444 /data/local/tmp/fold-task-probe.jar /data/local/tmp/fold-launcher-test.apk
python3 scripts/probe-pane-control.py "$side"
