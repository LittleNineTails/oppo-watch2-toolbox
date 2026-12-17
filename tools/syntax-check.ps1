# Syntax/interface check only: compile src\main\java with javac into a temp dir.
# Does NOT touch build\ or dist\, so it is safe to run while someone else builds.
$ErrorActionPreference = "Stop"
$Proj = Split-Path -Parent $PSScriptRoot
$Toolchain = Join-Path (Split-Path -Parent $Proj) ".toolchain"
$jdk = Join-Path $Toolchain "jdk-17"
if (-not (Test-Path (Join-Path $jdk "bin\javac.exe"))) { throw "JDK not found: $jdk" }
$plat = Get-ChildItem (Join-Path $Toolchain "sdk\platforms") -Directory |
    Sort-Object { [int]($_.Name -replace 'android-', '') } -Descending |
    Select-Object -First 1
$aj = Join-Path $plat.FullName "android.jar"
$out = Join-Path $env:TEMP ("nsx-syntax-" + (Get-Random))
New-Item -ItemType Directory -Force -Path $out | Out-Null
$files = (Get-ChildItem -Recurse (Join-Path $Proj "src\main\java") -Filter *.java).FullName
$gen = Join-Path $Proj "build\gen"
if (Test-Path $gen) {
    $files += (Get-ChildItem -Recurse $gen -Filter *.java).FullName
}
Write-Host ("javac " + $files.Count + " files -> " + $out)
& (Join-Path $jdk "bin\javac.exe") -nowarn -encoding UTF-8 -source 8 -target 8 `
    -bootclasspath $aj -d $out @files
$code = $LASTEXITCODE
if ($code -eq 0) { Write-Host "SYNTAX OK" } else { Write-Host ("SYNTAX FAILED (exit " + $code + ")") }
exit $code
