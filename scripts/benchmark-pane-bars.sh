#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
if [[ -z "${FOLD_ADB_ADDRESS:-}" && -f .adb.env ]]; then source .adb.env; fi
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
: "${FOLD_ADB_ADDRESS:?Set the device address}"
FOLD_ADB_BIN="${FOLD_ADB_BIN:-adb}"
probe_dir="$(mktemp -d)"
timeout_value="$("$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell settings get system screen_off_timeout)"
cleanup() {
  rm -rf -- "$probe_dir"
  "$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell rm -f /data/local/tmp/fold-bar-latency.jar /data/local/tmp/fold-bar-controller.apk || true
  "$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell settings put system screen_off_timeout "$timeout_value" || true
  "$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell am start -n com.termux/.app.TermuxActivity || true
}
trap cleanup EXIT
mkdir "$probe_dir/dex"
javac --release 17 -cp "$ANDROID_HOME/platforms/android-35/android.jar" -d "$probe_dir" docs/debug/PaneBarLatency.java
jar cf "$probe_dir/classes.jar" -C "$probe_dir" PaneBarLatency.class
java -cp "$ANDROID_HOME/build-tools/35.0.0/lib/d8.jar" com.android.tools.r8.D8 --min-api 32 \
  --lib "$ANDROID_HOME/platforms/android-35/android.jar" --output "$probe_dir/dex" "$probe_dir/classes.jar"
jar cf "$probe_dir/probe.jar" -C "$probe_dir/dex" classes.dex
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" push "$probe_dir/probe.jar" /data/local/tmp/fold-bar-latency.jar
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell chmod 444 /data/local/tmp/fold-bar-latency.jar
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell settings put system screen_off_timeout 600000
bar_classpath=/data/local/tmp/fold-bar-latency.jar
if [[ "${1:-}" == controller || "${1:-}" == transition ]]; then
  "$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" push app/build/outputs/apk/debug/app-debug.apk /data/local/tmp/fold-bar-controller.apk
  "$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell chmod 444 /data/local/tmp/fold-bar-controller.apk
  bar_classpath+=:/data/local/tmp/fold-bar-controller.apk
fi
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell "CLASSPATH=$bar_classpath" app_process /system/bin PaneBarLatency "${1:-5}" "${2:-350}"
