param([string]$Sdk = $env:ANDROID_HOME, [string]$Source = "", [int]$Jobs = 3)
$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot -Parent
if (-not $Sdk) { throw 'Set ANDROID_HOME or pass -Sdk' }
$ndk = Join-Path $Sdk 'ndk\28.2.13676358'
$cmake = Join-Path $Sdk 'cmake\3.22.1\bin'
$work = Join-Path $root '.local'
[IO.Directory]::CreateDirectory($work) | Out-Null
$commit='7b923e60af99239b876f33c192b736623ab573cf'
$hash='9e050f809e9e798aaf76231f9b991739046a5e5aff29a66a7c14d321bc398aaa'
if (!$Source) {
    $zip=Join-Path $work 'llama.zip'
    if (!(Test-Path $zip)) {
        Invoke-WebRequest -Uri "https://codeload.github.com/ggml-org/llama.cpp/zip/$commit" -OutFile $zip
    }
    if ((Get-FileHash $zip -Algorithm SHA256).Hash -ne $hash) { throw 'llama.cpp archive hash mismatch' }
    $Source = Join-Path $work "llama.cpp-$commit"
    if (!(Test-Path "$Source\include\llama.h")) { Expand-Archive -LiteralPath $zip -DestinationPath $work }
}
foreach ($abi in @('arm64-v8a','x86_64')) {
    $dir = Join-Path $work "obj\$abi"
    & "$cmake\cmake.exe" -S $PSScriptRoot -B $dir -G Ninja "-DCMAKE_MAKE_PROGRAM=$cmake\ninja.exe" "-DCMAKE_TOOLCHAIN_FILE=$ndk\build\cmake\android.toolchain.cmake" "-DANDROID_ABI=$abi" "-DANDROID_PLATFORM=android-28" "-DANDROID_STL=c++_static" "-DLLAMA_SRC=$Source" "-DCMAKE_BUILD_TYPE=Release" "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384"
    if ($LASTEXITCODE) { throw 'CMake configure failed' }
    & "$cmake\cmake.exe" --build $dir --target mate -j $Jobs
    if ($LASTEXITCODE) { throw 'CMake build failed' }
    $target = Join-Path $root "app\src\main\jniLibs\$abi"
    [IO.Directory]::CreateDirectory($target) | Out-Null
    & "$ndk\toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-strip.exe" --strip-unneeded -o "$target\libmate.so" "$dir\libmate.so"
    if ($LASTEXITCODE) { throw 'strip failed' }
    Get-FileHash "$target\libmate.so"
}
