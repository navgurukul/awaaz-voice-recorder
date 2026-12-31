#!/usr/bin/env bash
# Builds libtinyasr.so (speech to text + spoken language detection) for each phone processor, from the pinned upstream
# commit. Run by .github/workflows/tinyasr-libs.yml, which has Rust and the Android NDK. The result is kept in
# app/src/main/cpp/tinyasr, so building the app needs no Rust.
#   ANDROID_NDK_HOME=... tools/build_tinyasr.sh <out folder>
set -euo pipefail
COMMIT=c2e03f26442ab2e4b9e14c3919a85eede2f86d84   # github.com/dkaraush/tinyasr, Apache-2.0
out=$(mkdir -p "$1" && cd "$1" && pwd)
src=$(mktemp -d)
# Only the code: the repository also holds 1.3 GB of models.
git -C "$src" init -q
git -C "$src" remote add origin https://github.com/dkaraush/tinyasr.git
git -C "$src" config core.sparseCheckout true
printf '/src/\n/include/\n/Cargo.toml\n/LICENSE\n' > "$src/.git/info/sparse-checkout"
git -C "$src" fetch -q --depth 1 --filter=blob:none origin "$COMMIT"
git -C "$src" checkout -q FETCH_HEAD

bin=$(echo "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin)
# 32-bit phones: the NEON target, since TinyASR's fast code for them is NEON assembly (every phone we support has it).
rustup target add aarch64-linux-android thumbv7neon-linux-androideabi x86_64-linux-android
# Only the C functions are visible; everything unused is dropped.
echo '{ global: tinyasr_*; tinylid_*; local: *; };' > "$src/exports.map"
# No folder names of the building computer inside the libraries.
export CARGO_TARGET_DIR="$src/target" RUSTFLAGS="--remap-path-prefix=$src=tinyasr --remap-path-prefix=${CARGO_HOME:-$HOME/.cargo}=cargo"
build() { # <rust target> <clang prefix> <android abi>
  (cd "$src" && cargo rustc --release --features c-api --target "$1" --crate-type staticlib)
  mkdir -p "$out/$3"
  "$bin/$2-clang" -shared -o "$out/$3/libtinyasr.so" -Wl,--whole-archive "$CARGO_TARGET_DIR/$1/release/libtinyasr.a" \
    -Wl,--no-whole-archive -Wl,--gc-sections -Wl,-s -Wl,--version-script="$src/exports.map" -Wl,-soname,libtinyasr.so \
    -Wl,-z,max-page-size=16384 -Wl,-z,defs -ldl -lm -lc
}
build thumbv7neon-linux-androideabi armv7a-linux-androideabi26 armeabi-v7a
build aarch64-linux-android         aarch64-linux-android26    arm64-v8a
build x86_64-linux-android          x86_64-linux-android26     x86_64
cp -r "$src/include" "$src/LICENSE" "$out/"
echo "$COMMIT" > "$out/COMMIT"
find "$out" -type f | xargs ls -l
"$bin/llvm-nm" -D --defined-only "$out/arm64-v8a/libtinyasr.so"
