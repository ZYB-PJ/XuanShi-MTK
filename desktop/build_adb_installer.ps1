$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$python = 'C:\Users\29811\AppData\Local\Programs\Python\Python312\python.exe'
$platformTools = 'C:\Users\29811\AppData\Local\Android\Sdk\platform-tools'
$staging = Join-Path $root 'build\adb-installer-staging'
$work = Join-Path $root 'build\adb-installer-work'
$dist = Join-Path $root 'dist'

if (-not (Test-Path $python)) { throw "Python not found: $python" }
if (-not (Test-Path (Join-Path $platformTools 'adb.exe'))) { throw 'Android platform-tools adb.exe not found' }

& $python -c "import PyInstaller" 2>$null
if ($LASTEXITCODE -ne 0) {
    & $python -m pip install --disable-pip-version-check pyinstaller
    if ($LASTEXITCODE -ne 0) { throw 'PyInstaller installation failed' }
}

Remove-Item $staging -Recurse -Force -ErrorAction SilentlyContinue
New-Item $staging -ItemType Directory -Force | Out-Null
New-Item $dist -ItemType Directory -Force | Out-Null

$args = @(
    '-m', 'PyInstaller',
    '--noconfirm', '--clean', '--onefile', '--windowed',
    '--name', 'XuanShi-ADB-Install-v1.0.0',
    '--distpath', $dist,
    '--workpath', $work,
    '--specpath', $staging
)
foreach ($file in @('adb.exe', 'AdbWinApi.dll', 'AdbWinUsbApi.dll')) {
    $source = Join-Path $platformTools $file
    if (-not (Test-Path $source)) { throw "Missing platform-tools file: $source" }
    $args += @('--add-binary', "$source;platform-tools")
}
$args += (Join-Path $root 'desktop\xuanshi_desktop.py')

$log = Join-Path $staging 'pyinstaller.log'
$err = Join-Path $staging 'pyinstaller.err.log'
$proc = Start-Process -FilePath $python -ArgumentList $args -NoNewWindow -Wait -PassThru `
    -RedirectStandardOutput $log -RedirectStandardError $err
Get-Content $log -Tail 24 -ErrorAction SilentlyContinue
Get-Content $err -Tail 8 -ErrorAction SilentlyContinue
if ($proc.ExitCode -ne 0) { throw "PyInstaller build failed (exit $($proc.ExitCode))" }

$exe = Join-Path $dist 'XuanShi-ADB-Install-v1.0.0.exe'
if (-not (Test-Path $exe)) { throw "Expected EXE missing: $exe" }
$hash = (Get-FileHash $exe -Algorithm SHA256).Hash
"EXE=$exe"
"SIZE=$((Get-Item $exe).Length)"
"SHA256=$hash"
exit 0
