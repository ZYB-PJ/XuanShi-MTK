param(
    [string]$Ndk = 'C:\Users\29811\Desktop\项目\临时root\tools\ndk\android-ndk-r27c'
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$clang = Join-Path $Ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin\clang.exe'
if (!(Test-Path $clang)) { throw "clang not found: $clang" }
$sysroot = Join-Path $Ndk 'toolchains\llvm\prebuilt\windows-x86_64\sysroot'
$src = Join-Path $PSScriptRoot 'xuanshi_root_helper.c'
$outDir = Join-Path $root 'app\src\main\jniLibs'
$targets = @(
    @{ Abi = 'arm64-v8a'; Triple = 'aarch64-linux-android26' },
    @{ Abi = 'armeabi-v7a'; Triple = 'armv7a-linux-androideabi26' }
)
foreach ($t in $targets) {
    $out = Join-Path $outDir "$($t.Abi)\libxuanshi-root-helper.so"
    New-Item -ItemType Directory -Force (Split-Path -Parent $out) | Out-Null
    & $clang "--target=$($t.Triple)" "--sysroot=$sysroot" '-O2' '-fPIE' '-pie' '-Wl,--gc-sections' '-Wl,--strip-all' '-o' $out $src
    if ($LASTEXITCODE -ne 0) { throw "compile failed for $($t.Abi)" }
    Write-Output "$($t.Abi): $((Get-Item $out).Length) bytes"
}
