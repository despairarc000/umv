#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
NDK="${ANDROID_NDK_HOME:-$SDK/ndk/27.2.12479018}"
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
for spec in 'aarch64-linux-android arm64-v8a aarch64-linux-android' 'armv7-linux-androideabi armeabi-v7a armv7a-linux-androideabi' 'x86_64-linux-android x86_64 x86_64-linux-android'; do
 read -r target abi clang <<< "$spec"
 rustup target add "$target"
 linker="CARGO_TARGET_$(echo "$target" | tr '[:lower:]-' '[:upper:]_')_LINKER"
 env "$linker=$TOOLCHAIN/${clang}23-clang" cargo build --manifest-path native/Cargo.toml --release --target "$target"
 mkdir -p "app/src/main/jniLibs/$abi"
 cp "native/target/$target/release/libumv_core.so" "app/src/main/jniLibs/$abi/"
done
