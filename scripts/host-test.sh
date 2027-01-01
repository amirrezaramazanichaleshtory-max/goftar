#!/usr/bin/env bash
# Verifies the real JNI bridge (app/src/main/cpp/goftar_jni.c) on the build machine, no phone needed:
# builds tinyasr for the host, links goftar_jni.c into a host .so, gunzips the models, and decodes test WAVs.
# Usage: scripts/host-test.sh [wav lang [context]]...   (default: every hosttest/audio/*.wav)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$ROOT/native/tinyasr-src"
OUT="$ROOT/build/hosttest"
mkdir -p "$OUT/models" "$OUT/classes"
[[ -d "$SRC" ]] || { echo "run native/build-tinyasr.sh first"; exit 1; }
( cd "$SRC" && cargo build --release --features c-api )
JH="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
cc -O2 -shared -fPIC -I"$JH/include" -I"$JH/include/linux" -I"$SRC/include" \
   "$ROOT/app/src/main/cpp/goftar_jni.c" "$SRC/target/release/libtinyasr.a" -lm -ldl -lpthread -o "$OUT/libgoftar_jni.so"
for f in en-fa.tzf silero_vad.onnx tinypar.tpar; do
  [[ -f "$OUT/models/$f" ]] || gunzip -c "$ROOT/models/$f.gz" > "$OUT/models/$f"
done
javac -encoding UTF-8 -d "$OUT/classes" "$ROOT"/hosttest/src/app/goftar/asr/TinyAsrNative.java "$ROOT"/hosttest/src/HostAsrTest.java
run() { echo "=== $1 ($2)"; java -cp "$OUT/classes" HostAsrTest "$OUT/libgoftar_jni.so" "$OUT/models" "$@"; }
if [[ $# -ge 2 ]]; then
  run "$@"
else
  for w in "$ROOT"/hosttest/audio/*.wav; do
    case "$(basename "$w")" in en*) run "$w" en ;; *) run "$w" fa ;; esac
  done
fi
