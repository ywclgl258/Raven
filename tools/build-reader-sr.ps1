# Rebuild the small JNI bridge. The verified ncnn runtime is installed separately on device.
param([string]$Ndk = "$env:ANDROID_HOME/ndk/28.2.13676358")
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$media = "$root/core/media/src/main"
$engine = "$root/deploy/models/engine/libncnn-arm64-v8a.so"
$catalog = Get-Content "$media/assets/raven_sr/model_catalog.json" -Raw | ConvertFrom-Json
if ((Get-FileHash -LiteralPath $engine).Hash -ne $catalog.engines[0].sha256) { throw "Unexpected ncnn binary" }
& "$Ndk/toolchains/llvm/prebuilt/windows-x86_64/bin/clang++.exe" --target=aarch64-linux-android24 `
    -std=c++17 -static-libstdc++ -fPIC -shared -O2 -fvisibility=hidden -Wall -Wextra -Werror `
    '-Wl,-z,max-page-size=16384' '-Wl,-soname,libraven_sr.so' '-Wl,--exclude-libs,ALL' '-Wl,--no-undefined' `
    -o "$media/jniLibs/arm64-v8a/libraven_sr.so" "$media/cpp/quick_sr.cpp" $engine -ljnigraphics -llog -s
if ($LASTEXITCODE -ne 0) { throw "JNI build failed" }
