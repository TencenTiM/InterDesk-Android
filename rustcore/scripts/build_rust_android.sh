#!/usr/bin/env bash
set -euo pipefail

# Cross-compiles InterDesk-rust (interdesk-ffi cdylib) into Android jniLibs with 16KB page-size alignment.
# IMPORTANT: Copies InterDesk-rust to a temporary build dir so WebDAV / read-only sources are NEVER modified.

SRC_DIR="${1:-/Volumes/ff1b5d08b562076257c62dfd23feb1a583f2ea66368c210c/InterDesk-rust}"
BUILD_X86_64="${BUILD_X86_64:-0}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MODULE_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
NDK_HOME="${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/27.3.13750724}"
HOST_TAG="darwin-x86_64"
TOOLCHAIN="$NDK_HOME/toolchains/llvm/prebuilt/$HOST_TAG/bin"

if [[ ! -d "$SRC_DIR" ]]; then
  echo "ERROR: InterDesk-rust source directory not found: $SRC_DIR" >&2
  echo "Please mount WebDAV or pass the InterDesk-rust path as the first argument." >&2
  exit 1
fi

if [[ ! -x "$TOOLCHAIN/aarch64-linux-android26-clang" ]]; then
  echo "ERROR: Android NDK clang not found at $TOOLCHAIN/aarch64-linux-android26-clang" >&2
  exit 1
fi

TMP_DIR="$(mktemp -d /tmp/interdesk-rust-android.XXXXXX)"
trap 'rm -rf "$TMP_DIR"' EXIT

echo "[1/4] Copying InterDesk-rust to temp build dir: $TMP_DIR"
rsync -a --exclude target --exclude .git "$SRC_DIR/" "$TMP_DIR/"

cd "$TMP_DIR"

build_target() {
  local RUST_TARGET="$1"
  local ABI_DIR="$2"
  local CLANG_PREFIX="$3"
  local ENV_TARGET
  ENV_TARGET="$(echo "$RUST_TARGET" | tr '[:lower:]-' '[:upper:]_')"

  echo "[2/4] Building interdesk-ffi for $RUST_TARGET ($ABI_DIR) with 16KB page alignment..."
  export "CC_${RUST_TARGET//-/_}=$TOOLCHAIN/${CLANG_PREFIX}26-clang"
  export "CXX_${RUST_TARGET//-/_}=$TOOLCHAIN/${CLANG_PREFIX}26-clang++"
  export "AR_${RUST_TARGET//-/_}=$TOOLCHAIN/llvm-ar"
  export "CARGO_TARGET_${ENV_TARGET}_LINKER=$TOOLCHAIN/${CLANG_PREFIX}26-clang"
  export "CARGO_TARGET_${ENV_TARGET}_RUSTFLAGS=-C link-arg=-Wl,-z,max-page-size=16384"

  cargo build --release -p interdesk-ffi --target "$RUST_TARGET"

  local OUT_SO="$TMP_DIR/target/$RUST_TARGET/release/libinterdesk_ffi.so"
  if [[ ! -f "$OUT_SO" ]]; then
    echo "ERROR: Expected shared library not produced: $OUT_SO" >&2
    exit 1
  fi

  mkdir -p "$MODULE_DIR/src/main/jniLibs/$ABI_DIR"
  cp "$OUT_SO" "$MODULE_DIR/src/main/jniLibs/$ABI_DIR/libinterdesk_ffi.so"
  "$TOOLCHAIN/llvm-strip" --strip-unneeded "$MODULE_DIR/src/main/jniLibs/$ABI_DIR/libinterdesk_ffi.so" || true

  echo "[3/4] Verifying 16KB ELF LOAD alignment for $ABI_DIR/libinterdesk_ffi.so:"
  "$TOOLCHAIN/llvm-readelf" -l "$MODULE_DIR/src/main/jniLibs/$ABI_DIR/libinterdesk_ffi.so" | grep -E "LOAD|Align" || true
}

build_target "aarch64-linux-android" "arm64-v8a" "aarch64-linux-android"

if [[ "$BUILD_X86_64" == "1" ]]; then
  build_target "x86_64-linux-android" "x86_64" "x86_64-linux-android"
fi

echo "[4/4] Done! Output written to $MODULE_DIR/src/main/jniLibs/"
ls -lh "$MODULE_DIR/src/main/jniLibs/arm64-v8a/libinterdesk_ffi.so"
