# Rebuild the Android JNI libraries using cargo and an extracted Android NDK r27 or later.
param([Parameter(Mandatory)][string]$Ndk, [string[]]$Architectures = @('arm64-v8a','armeabi-v7a','x86','x86_64'))
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$targets = @{
    'arm64-v8a' = @('aarch64-linux-android','aarch64-linux-android')
    'armeabi-v7a' = @('armv7-linux-androideabi','armv7a-linux-androideabi')
    'x86' = @('i686-linux-android','i686-linux-android')
    'x86_64' = @('x86_64-linux-android','x86_64-linux-android')
}
$clang = (Resolve-Path "$Ndk/toolchains/llvm/prebuilt/windows-x86_64/bin/clang.exe").Path
$out = "$root/app/build/adblock"
foreach ($abi in $Architectures) {
    $target, $android = $targets[$abi]
    $key = 'CARGO_TARGET_' + $target.ToUpperInvariant().Replace('-','_')
    Set-Item "env:${key}_LINKER" $clang
    Set-Item "env:${key}_RUSTFLAGS" "-C link-arg=--target=${android}23 -C link-arg=-Wl,-z,max-page-size=16384"
    cargo build --locked --release --manifest-path "$root/app/src/adblock/Cargo.toml" --target-dir $out --target $target
    if ($LASTEXITCODE) { throw "cargo failed for $abi" }
    $dir = New-Item -ItemType Directory -Force "$root/app/src/adblock/jniLibs/$abi"
    Copy-Item "$out/$target/release/libcandy_adblock.so" $dir.FullName
}
