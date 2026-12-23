#!/usr/bin/env bash
# Run inside the builder. /work holds the LinDo native-ech crate.
set -euo pipefail
export ANDROID_NDK_HOME=/opt/android-ndk-r27c
export ANDROID_NDK="$ANDROID_NDK_HOME"
export BORING_BSSL_RUST_CPPLIB=c++_shared CMAKE_GENERATOR=Ninja
tc="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64"
export PATH="$tc/bin:$PATH"
export CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER="$tc/bin/armv7a-linux-androideabi30-clang"
export CC_armv7_linux_androideabi="$CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER"
export CXX_armv7_linux_androideabi="$CC_armv7_linux_androideabi++"
export AR_armv7_linux_androideabi="$tc/bin/llvm-ar"
cargo build --locked --offline --release --target armv7-linux-androideabi -j 8
lib=target/armv7-linux-androideabi/release/liblindo_ech.so
llvm-readelf -h -d "$lib" > /tmp/arm-elf.txt
grep -E 'Class:|Machine:|NEEDED' /tmp/arm-elf.txt
grep -q 'ELF32' /tmp/arm-elf.txt
grep -Eq 'Machine: +ARM$' /tmp/arm-elf.txt
llvm-nm -D "$lib" | grep ' T Java_do_1_linux_lindo_ech_NativeEchBridge_nativeStartGatewayWithMode$'
mkdir -p /out
cp "$lib" /out/
if grep -Fq 'libc++_shared.so' /tmp/arm-elf.txt; then
    cp "$tc/sysroot/usr/lib/arm-linux-androideabi/libc++_shared.so" /out/
    llvm-strip --strip-unneeded /out/libc++_shared.so
fi
sha256sum /out/*.so
