#!/usr/bin/env bash
# Builds libtinyasr.a for Android (arm64-v8a, x86_64) from the pinned tinyasr commit, and copies the
# models Goftar ships into ../models/ (gzipped, exactly as published in the tinyasr repository).
#
# Requirements: git, Rust (rustup) with targets aarch64-linux-android and x86_64-linux-android,
# cargo-ndk (cargo install cargo-ndk), ANDROID_NDK_HOME pointing at an NDK (r27c tested).
#
# Usage: native/build-tinyasr.sh [--skip-models] [--abis "arm64-v8a x86_64"]
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/.." && pwd)"
COMMIT="$(tr -d '[:space:]' < "$HERE/TINYASR_COMMIT")"
SRC="$HERE/tinyasr-src"
OUT="$HERE/out"
ABIS="arm64-v8a x86_64"
SKIP_MODELS=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --skip-models) SKIP_MODELS=1 ;;
    --abis) ABIS="$2"; shift ;;
    *) echo "unknown option $1" >&2; exit 2 ;;
  esac
  shift
done

: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to your NDK directory}"

if [[ ! -d "$SRC/.git" ]]; then
  echo ">> cloning tinyasr"
  # The repository holds every language model (~3 GiB); fetch only what Goftar needs.
  # The directory may already exist without .git (CI's Rust cache restores target/ into it): clone beside it and
  # move the repository in, keeping the cached build.
  rm -rf "$SRC.clone"
  git clone --filter=blob:none --no-checkout https://github.com/dkaraush/tinyasr.git "$SRC.clone"
  mkdir -p "$SRC"
  mv "$SRC.clone/.git" "$SRC/.git"
  rm -rf "$SRC.clone"
  git -C "$SRC" sparse-checkout init --no-cone
  git -C "$SRC" sparse-checkout set /Cargo.toml /Cargo.lock /LICENSE /README.md /INTEGRATION.md /src/ /include/ \
    /models/en-fa.tzf.gz /models/fa.tzf.gz /models/silero_vad.onnx.gz /models/tinypar.tpar.gz
fi
git -C "$SRC" fetch --quiet origin "$COMMIT" 2>/dev/null || git -C "$SRC" fetch --quiet origin
git -C "$SRC" -c advice.detachedHead=false checkout --quiet --force "$COMMIT"
echo ">> tinyasr at $(git -C "$SRC" rev-parse HEAD)"

# Header and license come from the pinned commit (source of truth).
mkdir -p "$OUT/include"
cp "$SRC/include/tinyasr.h" "$OUT/include/"
cp "$SRC/LICENSE" "$ROOT/licenses/TINYASR_LICENSE"

TARGET_ARGS=()
for abi in $ABIS; do TARGET_ARGS+=(-t "$abi"); done

echo ">> cargo ndk build ($ABIS)"
(
  cd "$SRC"
  # Enable the ARM dot-product / i8mm kernels only where the library detects them at run time;
  # we do not force target features so the library runs on every arm64 phone.
  cargo ndk "${TARGET_ARGS[@]}" --platform 29 build --release --features c-api
)

for abi in $ABIS; do
  case "$abi" in
    arm64-v8a) triple=aarch64-linux-android ;;
    x86_64) triple=x86_64-linux-android ;;
    armeabi-v7a) triple=armv7-linux-androideabi ;;
    x86) triple=i686-linux-android ;;
    *) echo "unsupported abi $abi" >&2; exit 2 ;;
  esac
  mkdir -p "$OUT/$abi"
  cp "$SRC/target/$triple/release/libtinyasr.a" "$OUT/$abi/libtinyasr.a"
  echo ">> $OUT/$abi/libtinyasr.a ($(du -h "$OUT/$abi/libtinyasr.a" | cut -f1))"
done

if [[ $SKIP_MODELS -eq 0 ]]; then
  echo ">> copying models"
  mkdir -p "$ROOT/models"
  for f in en-fa.tzf.gz fa.tzf.gz silero_vad.onnx.gz tinypar.tpar.gz; do
    cp "$SRC/models/$f" "$ROOT/models/$f"
  done
  ls -la "$ROOT/models"
fi
echo ">> done"
