$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$parent = Split-Path -Parent $root
$clang = Join-Path $parent 'toolchains\android-ndk-r29\toolchains\llvm\prebuilt\windows-x86_64\bin\clang.exe'
$sysroot = Join-Path $parent 'rust-android-std\rust-std-1.98.1-aarch64-linux-android\rust-std-aarch64-linux-android'
$vendor = ((Join-Path $parent 'cargo-vendor') -replace '\\','/')
$target = Join-Path $parent 'iDroid-79c6d6e8205490c7954fe62907a6a0f9c4655f6a\work\src\reims-vgpu\target'
$config = Join-Path $root 'build\cargo-offline.toml'
@"
[source.crates-io]
replace-with = "vendored-sources"
[source.vendored-sources]
directory = "$vendor"
"@ | Set-Content -LiteralPath $config -Encoding utf8
$env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = $clang
$env:RUSTFLAGS = "--sysroot=$sysroot -Clink-arg=--target=aarch64-linux-android33"
$env:CARGO_TARGET_DIR = $target
$env:RUSTC_BOOTSTRAP = '1'
Push-Location (Join-Path $root 'build\gpu-src\reims-vgpu')
try {
  cargo +1.98.1 build --offline --locked --config $config --target aarch64-linux-android --release -p reims-vgpu-c --no-default-features --features vulkan
  if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
  cargo +1.98.1 build --offline --locked --config $config --target aarch64-linux-android --release -p reims-vgpu-vulkan --bin reims-vgpu-compile --no-default-features
  if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
  $out = Join-Path $root 'build\rust'
  New-Item -ItemType Directory -Force -Path $out | Out-Null
  $release = Join-Path $target 'aarch64-linux-android\release'
  Copy-Item -LiteralPath "$release\libreims_vgpu_c.so" -Destination "$out\libreims_vgpu.so"
  Copy-Item -LiteralPath "$release\reims-vgpu-compile" -Destination "$out\libreims_vgpu_compile.so"
  $strip = Join-Path (Split-Path -Parent $clang) 'llvm-strip.exe'
  & $strip --strip-unneeded "$out\libreims_vgpu.so" "$out\libreims_vgpu_compile.so"
  if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} finally {
  Pop-Location
}

