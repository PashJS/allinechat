# Build + run the Alline Chat Windows native core smoke test.
#
# Uses the MSVC toolset from Build Tools 2022 (the compiler that's installed
# today) — no Windows App SDK / WinUI needed for the core. Once the C++ +
# Windows App SDK workloads are added to VS 2026, the UI project builds via
# MSBuild separately; this script stays as the fast core/unit build.
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$core = Join-Path $root "core"
$out  = Join-Path $root "build"
New-Item -ItemType Directory -Force -Path $out | Out-Null

# Locate a vcvars64.bat from any installed VS/BuildTools via vswhere.
$vswhere = "${env:ProgramFiles(x86)}\Microsoft Visual Studio\Installer\vswhere.exe"
$vsPath = & $vswhere -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
if (-not $vsPath) {
  # Fall back to Build Tools explicitly.
  $vsPath = & $vswhere -products Microsoft.VisualStudio.Product.BuildTools -property installationPath | Select-Object -First 1
}
if (-not $vsPath) { throw "No MSVC toolset found (need 'Desktop development with C++')." }
$vcvars = Join-Path $vsPath "VC\Auxiliary\Build\vcvars64.bat"
if (-not (Test-Path $vcvars)) { throw "vcvars64.bat not found at $vcvars" }
Write-Host "Using MSVC at: $vsPath" -ForegroundColor Cyan

$sources = @(
  (Join-Path $core "src\http_winhttp.cpp"),
  (Join-Path $core "src\api.cpp"),
  (Join-Path $core "tests\smoke.cpp")
) -join " "

$inc1 = Join-Path $core "include"
$inc2 = Join-Path $core "third_party"
$exe  = Join-Path $out "alline_smoke.exe"

# Compile inside the MSVC dev environment. /EHsc for C++ exceptions (json),
# /std:c++20 for namespace-alline syntax, /utf-8 so string literals are UTF-8.
$cl = "cl /nologo /EHsc /std:c++20 /utf-8 /W3 /I `"$inc1`" /I `"$inc2`" $sources /Fe`"$exe`" /Fo`"$out\\`""
$cmd = "call `"$vcvars`" >nul && $cl"
Write-Host "Compiling native core..." -ForegroundColor Cyan
cmd /c $cmd
if ($LASTEXITCODE -ne 0) { throw "Compilation failed (exit $LASTEXITCODE)." }

Write-Host "`nBuilt: $exe" -ForegroundColor Green
Write-Host "Running smoke test...`n" -ForegroundColor Cyan
& $exe
$rc = $LASTEXITCODE
$col = "Red"; if ($rc -eq 0) { $col = "Green" }
Write-Host "`nSmoke exit code: $rc" -ForegroundColor $col
exit $rc
