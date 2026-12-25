# Rebuild app/src/main/assets/adb/install-agent.dex with the Android SDK.
# JDK 17+ (javac) and Android build-tools 36.0.0 (d8) are required.
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$sdk = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } elseif ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$platform = Join-Path $sdk 'platforms\android-37.0\android.jar'
$d8 = Join-Path $sdk 'build-tools\36.0.0\d8.bat'
$javaHome = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { Split-Path (Split-Path (Get-Command javac.exe).Source) }
$javac = Join-Path $javaHome 'bin\javac.exe'
$jarExe = Join-Path $javaHome 'bin\jar.exe'
if (-not (Test-Path $platform)) { throw "android.jar not found: $platform" }
if (-not (Test-Path $d8)) { throw "d8 not found: $d8" }

$build = Join-Path ([IO.Path]::GetTempPath()) 'xuanshi-install-agent'
$classes = Join-Path $build 'classes'
$dexOut = Join-Path $build 'dex'
Remove-Item -Recurse -Force $classes, $dexOut -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $classes, $dexOut | Out-Null
$source = Join-Path $PSScriptRoot 'src\com\xuanshi\mtk\install\InstallAgent.java'
& $javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -classpath $platform -d $classes $source
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
$jar = Join-Path $build 'agent.jar'
& $jarExe cf $jar -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'jar failed' }
& $d8 --min-api 29 --lib $platform --output $dexOut $jar
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }
$assetDir = Join-Path $root 'app\src\main\assets\adb'
New-Item -ItemType Directory -Force $assetDir | Out-Null
Copy-Item (Join-Path $dexOut 'classes.dex') (Join-Path $assetDir 'install-agent.dex') -Force
Get-FileHash (Join-Path $assetDir 'install-agent.dex') -Algorithm SHA256
