#!/usr/bin/env bash
# Builds Telegram's TinyASR (dkaraush/tinyasr, Apache-2.0) from source for Android and puts the
# static library where the JNI shim's CMake expects it:
#
#   app/src/main/jniLibs/<abi>/libtinyasr.a
#
# Like the sherpa-onnx libs this is a reproducible build artifact, NOT committed to git
# (see .gitignore). Run once after cloning, and whenever PINNED_COMMIT changes.
#
# Usage: tools/build-tinyasr.sh [arm64-v8a|armeabi-v7a]   (default arm64-v8a)
#
# Needs: git, curl, a Rust toolchain (rustup is installed if cargo is missing) and the Android
# NDK (ANDROID_NDK_HOME, or $ANDROID_HOME/ndk/*, or sdkmanager installs the pinned one).
set -euo pipefail

PINNED_COMMIT="c2e03f26442ab2e4b9e14c3919a85eede2f86d84"
REPO_URL="https://github.com/dkaraush/tinyasr"
NDK_VERSION="29.0.14206865"
API_LEVEL=26

ABI="${1:-arm64-v8a}"
case "$ABI" in
  arm64-v8a)   RUST_TARGET="aarch64-linux-android";   CLANG_PREFIX="aarch64-linux-android" ;;
  armeabi-v7a) RUST_TARGET="armv7-linux-androideabi"; CLANG_PREFIX="armv7a-linux-androideabi" ;;
  *) echo "Unsupported ABI: $ABI (arm64-v8a or armeabi-v7a)" >&2; exit 1 ;;
esac

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DST_DIR="$REPO_ROOT/app/src/main/jniLibs/$ABI"
DST="$DST_DIR/libtinyasr.a"

if [[ -f "$DST" && "${2:-}" != "--force" ]]; then
  echo "✓ TinyASR already built for $ABI (use --force to rebuild)."
  exit 0
fi

# --- Rust toolchain ---------------------------------------------------------
if ! command -v cargo >/dev/null 2>&1; then
  echo "↓ Installing Rust toolchain (rustup) …"
  curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh -s -- -y --profile minimal
  # shellcheck disable=SC1091
  source "$HOME/.cargo/env"
fi
rustup target add "$RUST_TARGET"

# --- Android NDK ------------------------------------------------------------
NDK_HOME="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [[ -z "$NDK_HOME" && -n "${ANDROID_HOME:-}" && -d "$ANDROID_HOME/ndk" ]]; then
  NDK_HOME="$(ls -d "$ANDROID_HOME"/ndk/* 2>/dev/null | sort -V | tail -1 || true)"
fi
if [[ -z "$NDK_HOME" || ! -d "$NDK_HOME" ]]; then
  if command -v sdkmanager >/dev/null 2>&1; then
    echo "↓ Installing Android NDK $NDK_VERSION …"
    yes | sdkmanager --install "ndk;$NDK_VERSION" >/dev/null
    NDK_HOME="${ANDROID_HOME:?ANDROID_HOME not set}/ndk/$NDK_VERSION"
  else
    echo "Android NDK not found: set ANDROID_NDK_HOME or ANDROID_HOME." >&2
    exit 1
  fi
fi
case "$(uname -s)" in
  Darwin) HOST_TAG="darwin-x86_64" ;;
  *)      HOST_TAG="linux-x86_64" ;;
esac
TOOLCHAIN="$NDK_HOME/toolchains/llvm/prebuilt/$HOST_TAG/bin"
LINKER="$TOOLCHAIN/${CLANG_PREFIX}${API_LEVEL}-clang"
[[ -x "$LINKER" ]] || { echo "NDK clang not found: $LINKER" >&2; exit 1; }

# --- Fetch pinned source ----------------------------------------------------
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
echo "↓ Fetching TinyASR @ $PINNED_COMMIT …"
git clone --quiet "$REPO_URL" "$TMP/tinyasr"
git -C "$TMP/tinyasr" checkout --quiet "$PINNED_COMMIT"
# Expose the library's own Silero VAD in the C API (upstream has it only in the Rust API),
# so SpeechGate/LiveSpeechSplitter run on TinyASR instead of sherpa-onnx/ONNX Runtime.
git -C "$TMP/tinyasr" apply "$REPO_ROOT/tools/tinyasr-vad.patch"

# --- Build ------------------------------------------------------------------
echo "· Building libtinyasr.a for $ABI ($RUST_TARGET) …"
cd "$TMP/tinyasr"
TARGET_ENV="$(echo "$RUST_TARGET" | tr 'a-z-' 'A-Z_')"
env \
  "CARGO_TARGET_${TARGET_ENV}_LINKER=$LINKER" \
  "CC_${RUST_TARGET//-/_}=$LINKER" \
  "AR_${RUST_TARGET//-/_}=$TOOLCHAIN/llvm-ar" \
  cargo build --release --features c-api --target "$RUST_TARGET"

mkdir -p "$DST_DIR"
cp "target/$RUST_TARGET/release/libtinyasr.a" "$DST"
echo "✓ TinyASR ready: $DST ($(stat -c%s "$DST" 2>/dev/null || stat -f%z "$DST") bytes)"
