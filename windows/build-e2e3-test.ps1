# Build + run the E2E3 conformance test for the Windows core.
#
#   powershell -File windows\build-e2e3-test.ps1
#
# Then check that the web reference can read what Windows wrote:
#   node tools\verify-android-e2e3.js windows\build\e2e3-win-out.json
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$repo = Split-Path -Parent $root
$core = Join-Path $root "core"
$out  = Join-Path $root "build"
New-Item -ItemType Directory -Force -Path $out | Out-Null

$vswhere = "${env:ProgramFiles(x86)}\Microsoft Visual Studio\Installer\vswhere.exe"
$vsPath = & $vswhere -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
if (-not $vsPath) {
  $vsPath = & $vswhere -products Microsoft.VisualStudio.Product.BuildTools -property installationPath | Select-Object -First 1
}
if (-not $vsPath) { throw "No MSVC toolset found (need 'Desktop development with C++')." }
$vcvars = Join-Path $vsPath "VC\Auxiliary\Build\vcvars64.bat"

$sources = @(
  (Join-Path $core "src\crypto_cng.cpp"),
  (Join-Path $core "src\e2e.cpp"),
  (Join-Path $core "src\e2e3.cpp"),
  (Join-Path $core "src\http_winhttp.cpp"),
  (Join-Path $core "src\api.cpp"),
  (Join-Path $core "tests\e2e3_test.cpp")
) -join " "
$inc1 = Join-Path $core "include"
$inc2 = Join-Path $core "third_party"
$exe  = Join-Path $out "e2e3_test.exe"

$cl = "cl /nologo /EHsc /std:c++20 /utf-8 /W3 /I `"$inc1`" /I `"$inc2`" $sources /Fe`"$exe`" /Fo`"$out\\`" winhttp.lib"
cmd /c "call `"$vcvars`" >nul && $cl"
if ($LASTEXITCODE -ne 0) { throw "Compilation failed (exit $LASTEXITCODE)." }

& $exe $repo
exit $LASTEXITCODE
