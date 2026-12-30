#!/usr/bin/env bash
# Manual build on a dev machine that already has Rust + Android SDK/NDK.
# DO NOT run this on the 2GB Termux sandbox — GitHub Actions does this (AGENTS.md).
set -euo pipefail
cd "$(dirname "$0")/.."

NDK="${ANDROID_NDK_HOME:-${ANDROID_HOME:-}/ndk/27.2.12479018}"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android35-clang"
export CC_aarch64_linux_android="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android35-clang"
export CXX_aarch64_linux_android="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android35-clang++"
export AR_aarch64_linux_android="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-ar"

cargo build --release --lib --target aarch64-linux-android --manifest-path rust/note_core/Cargo.toml
SO="$(find . -path '*aarch64-linux-android/release/libnote_core.so' | head -n 1)"
mkdir -p android/app/src/main/jniLibs/arm64-v8a
cp "$SO" android/app/src/main/jniLibs/arm64-v8a/libnote_core.so

# Generate from a host-arch build (the arm64 .so cannot be dlopen'ed on x86 hosts).
# The bindgen binary is built in-project from uniffi-bindgen.rs.
cargo build --release --manifest-path rust/note_core/Cargo.toml
HOST_SO="$(find rust -name 'libnote_core.so' -not -path '*aarch64*' | head -n 1)"
BINDGEN="$(find rust -name 'uniffi-bindgen' -type f -not -path '*aarch64*' | head -n 1)"
"$BINDGEN" generate \
  --library "$HOST_SO" \
  --language kotlin \
  --out-dir android/app/src/main/java

cd android
./gradlew :app:assembleDebug
