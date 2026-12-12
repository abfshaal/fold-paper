#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
if [[ -z "${FOLD_ADB_ADDRESS:-}" && -f .adb.env ]]; then source .adb.env; fi
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
: "${FOLD_ADB_ADDRESS:?Set the device address}"
FOLD_ADB_BIN="${FOLD_ADB_BIN:-adb}"
shader_apk="${FOLD_SHADER_APK:-app/build/outputs/apk/debug/app-debug.apk}"
probe_dir="$(mktemp -d)"
cleanup() {
  rm -rf -- "$probe_dir"
  "$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell rm -f /data/local/tmp/fold-shader-check.jar /data/local/tmp/fold-shader-source.apk || true
}
trap cleanup EXIT
mkdir "$probe_dir/dex"
javac --release 17 -cp "$ANDROID_HOME/platforms/android-35/android.jar" -d "$probe_dir" docs/debug/FoldShaderCheck.java
jar cf "$probe_dir/classes.jar" -C "$probe_dir" FoldShaderCheck.class
java -cp "$ANDROID_HOME/build-tools/35.0.0/lib/d8.jar" com.android.tools.r8.D8 --min-api 33 \
  --lib "$ANDROID_HOME/platforms/android-35/android.jar" --output "$probe_dir/dex" "$probe_dir/classes.jar"
jar cf "$probe_dir/probe.jar" -C "$probe_dir/dex" classes.dex
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" push "$probe_dir/probe.jar" /data/local/tmp/fold-shader-check.jar
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" push "$shader_apk" /data/local/tmp/fold-shader-source.apk
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell chmod 444 /data/local/tmp/fold-shader-check.jar /data/local/tmp/fold-shader-source.apk
"$FOLD_ADB_BIN" -s "$FOLD_ADB_ADDRESS" shell \
  CLASSPATH=/data/local/tmp/fold-shader-check.jar:/data/local/tmp/fold-shader-source.apk \
  app_process /system/bin FoldShaderCheck
