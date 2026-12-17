<#
    build.ps1 — 免 Gradle 构建 NativeSettings APK
    依赖：JDK 17（含 javac / keytool）与 Android build-tools（aapt2/d8/zipalign/apksigner）。
    默认自动探测：<项目上层>\.toolchain\jdk-17 与 <项目上层>\.toolchain\sdk
    用法：
      powershell -NoProfile -ExecutionPolicy Bypass -File build.ps1
      powershell -NoProfile -ExecutionPolicy Bypass -File build.ps1 -JdkHome "C:\jdk17" -SdkRoot "C:\Android\Sdk"
#>
[CmdletBinding()]
param(
    [string]$JdkHome = "",
    [string]$SdkRoot = "",
    [string]$VersionName = "1.0",
    [int]$VersionCode = 1,
    [int]$MinSdk = 24,
    [int]$TargetSdk = 28,
    [string]$KsPath = "",
    [string]$KsAlias = "androiddebugkey",
    [string]$KsPass = "android",
    [string]$KeyPass = "android"
)

$ErrorActionPreference = "Stop"
$Proj = $PSScriptRoot
$Build = Join-Path $Proj "build"
$Dist = Join-Path $Proj "dist"

function Invoke-Checked {
    param([string]$Exe, [string[]]$Arguments)
    & $Exe @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw ("命令失败（exit {0}）：{1}" -f $LASTEXITCODE, $Exe)
    }
}

# ---------- 定位 JDK ----------
if (-not $JdkHome) {
    $jdkCandidates = @(
        (Join-Path $Proj "..\.toolchain\jdk-17"),
        (Join-Path $Proj ".toolchain\jdk-17"),
        $env:JAVA_HOME
    )
    foreach ($c in $jdkCandidates) {
        if ($c -and (Test-Path (Join-Path $c "bin\javac.exe"))) { $JdkHome = (Resolve-Path $c).Path; break }
    }
}
if (-not $JdkHome) { throw "未找到 JDK。请用 -JdkHome 指定（需含 bin\javac.exe）。" }
$javac = Join-Path $JdkHome "bin\javac.exe"
$keytool = Join-Path $JdkHome "bin\keytool.exe"
if (-not (Test-Path $javac)) { throw "JDK 目录无效：$JdkHome" }
$env:JAVA_HOME = $JdkHome

# ---------- 定位 Android SDK ----------
if (-not $SdkRoot) {
    $sdkCandidates = @(
        (Join-Path $Proj "..\.toolchain\sdk"),
        (Join-Path $Proj ".toolchain\sdk"),
        $env:ANDROID_SDK_ROOT,
        $env:ANDROID_HOME,
        (Join-Path $env:LOCALAPPDATA "Android\Sdk")
    )
    foreach ($c in $sdkCandidates) {
        if ($c -and (Test-Path (Join-Path $c "build-tools"))) { $SdkRoot = (Resolve-Path $c).Path; break }
    }
}
if (-not $SdkRoot) { throw "未找到 Android SDK。请用 -SdkRoot 指定。" }

$bt = Get-ChildItem (Join-Path $SdkRoot "build-tools") -Directory |
    Where-Object { $_.Name -match '^\d+(\.\d+)+' } |
    Sort-Object { [version](($_.Name -split '-')[0]) } -Descending |
    Select-Object -First 1
if (-not $bt) { throw "SDK 下没有可用的 build-tools。" }
$aapt2 = Join-Path $bt.FullName "aapt2.exe"
$zipalign = Join-Path $bt.FullName "zipalign.exe"
$apksigner = Join-Path $bt.FullName "apksigner.bat"
$d8 = Join-Path $bt.FullName "d8.bat"
foreach ($t in @($aapt2, $zipalign, $apksigner, $d8)) {
    if (-not (Test-Path $t)) { throw "缺少构建工具：$t" }
}

$plat = Get-ChildItem (Join-Path $SdkRoot "platforms") -Directory |
    Where-Object { $_.Name -match '^android-\d+$' } |
    Sort-Object { [int]($_.Name -replace 'android-', '') } -Descending |
    Select-Object -First 1
if (-not $plat) { throw "SDK 下没有 android platform（android.jar）。" }
$AndroidJar = Join-Path $plat.FullName "android.jar"

Write-Host "JDK        : $JdkHome"
Write-Host "build-tools: $($bt.FullName)"
Write-Host "platform   : $($plat.FullName)"

# ---------- 清理 build 目录（校验在项目内） ----------
$buildFull = [System.IO.Path]::GetFullPath($Build)
$projFull = [System.IO.Path]::GetFullPath($Proj)
if (-not $buildFull.StartsWith($projFull, [System.StringComparison]::OrdinalIgnoreCase)) {
    throw "build 目录不在项目内，拒绝清理：$buildFull"
}
if (Test-Path $Build) {
    # 清理失败不要终止构建：某些中间产物可能删不掉（例如上一个会话在文件沙箱下生成的
    # classes.jar，其 ACL 只授权给当时那个沙箱标识）。
    Remove-Item -LiteralPath $Build -Recurse -Force -ErrorAction SilentlyContinue
    Get-ChildItem -LiteralPath $Build -Force -ErrorAction SilentlyContinue | ForEach-Object {
        Remove-Item -LiteralPath $_.FullName -Recurse -Force -ErrorAction SilentlyContinue
    }
    if (Test-Path $Build) {
        # 还有残留：整体挪开，另起一个干净的 build（jar.exe 是「写临时文件再改名」，
        # 目标文件被别人占着时会直接失败，所以必须给它一个空目录）。
        $stale = Join-Path $Proj ("build.stale-" + (Get-Date -Format "yyyyMMdd-HHmmss"))
        Move-Item -LiteralPath $Build -Destination $stale -ErrorAction SilentlyContinue
        if (Test-Path $Build) { Write-Host "    注意：旧 build 有删不掉的残留，本次复用该目录" }
        else { Write-Host ("    旧 build 挪至 {0}（内含删不掉的残留，可手动删除）" -f (Split-Path $stale -Leaf)) }
    }
}
New-Item -ItemType Directory -Force -Path $Build, $Dist | Out-Null

$manifest = Join-Path $Proj "src\main\AndroidManifest.xml"
$resDir = Join-Path $Proj "src\main\res"
$srcDir = Join-Path $Proj "src\main\java"

# ---------- 1) 编译资源 ----------
Write-Host "`n[1/6] aapt2 compile"
$resZip = Join-Path $Build "res.zip"
Invoke-Checked $aapt2 @("compile", "--dir", $resDir, "-o", $resZip)
$flatDir = Join-Path $Build "flat"
Expand-Archive -LiteralPath $resZip -DestinationPath $flatDir
$flatFiles = @(Get-ChildItem $flatDir -Recurse -Filter *.flat | ForEach-Object { $_.FullName })
Write-Host ("    资源碎片: {0} 个" -f $flatFiles.Count)

# ---------- 2) 链接资源 ----------
Write-Host "[2/6] aapt2 link"
$genDir = Join-Path $Build "gen"
New-Item -ItemType Directory -Force -Path $genDir | Out-Null
$unsigned = Join-Path $Build "unsigned.apk"
$assetsDir = Join-Path $Proj "src\main\assets"
$linkArgs = @(
    "link", "-o", $unsigned,
    "-I", $AndroidJar,
    "--manifest", $manifest,
    "--java", $genDir
)
if (Test-Path $assetsDir) {
    Write-Host ("    打包 assets: {0}" -f $assetsDir)
    $linkArgs += @("-A", $assetsDir)
}
$linkArgs += @(
    "--min-sdk-version", "$MinSdk",
    "--target-sdk-version", "$TargetSdk",
    "--version-code", "$VersionCode",
    "--version-name", $VersionName,
    "--auto-add-overlay"
)
$linkArgs += $flatFiles
Invoke-Checked $aapt2 $linkArgs

# ---------- 3) javac ----------
Write-Host "[3/6] javac"
$classesDir = Join-Path $Build "classes"
New-Item -ItemType Directory -Force -Path $classesDir | Out-Null
$sourceFiles = @(Get-ChildItem $srcDir -Recurse -Filter *.java | ForEach-Object { $_.FullName })
$sourceFiles += @(Get-ChildItem $genDir -Recurse -Filter *.java | ForEach-Object { $_.FullName })
$javacArgs = @("--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-classpath", $AndroidJar, "-d", $classesDir) + $sourceFiles
Invoke-Checked $javac $javacArgs

# ---------- 4) d8 ----------
Write-Host "[4/6] d8"
$dexDir = Join-Path $Build "dex"
New-Item -ItemType Directory -Force -Path $dexDir | Out-Null
$classFiles = @(Get-ChildItem $classesDir -Recurse -Filter *.class | ForEach-Object { $_.FullName })
if ($classFiles.Count -gt 25) {
    # 类文件（含匿名内部类）太多时命令行会超长：先打包成 jar 再交给 d8
    $classesJar = Join-Path $Build "classes.jar"
    $jarExe = Join-Path $JdkHome "bin\jar.exe"
    Invoke-Checked $jarExe @("--create", "--file", $classesJar, "-C", $classesDir, ".")
    $d8Args = @("--release", "--lib", $AndroidJar, "--min-api", "$MinSdk", "--output", $dexDir, $classesJar)
} else {
    $d8Args = @("--release", "--lib", $AndroidJar, "--min-api", "$MinSdk", "--output", $dexDir) + $classFiles
}
Invoke-Checked $d8 $d8Args
$dexFile = Join-Path $dexDir "classes.dex"
if (-not (Test-Path $dexFile)) { throw "d8 没有产出 classes.dex" }

# ---------- 5) 打包 + 对齐 ----------
Write-Host "[5/6] 打包 classes.dex 并 zipalign"
Add-Type -AssemblyName System.IO.Compression | Out-Null
Add-Type -AssemblyName System.IO.Compression.FileSystem | Out-Null
$combined = Join-Path $Build "combined.apk"
Copy-Item -LiteralPath $unsigned -Destination $combined
$zip = [System.IO.Compression.ZipFile]::Open($combined, [System.IO.Compression.ZipArchiveMode]::Update)
try {
    $old = $zip.GetEntry("classes.dex")
    if ($old) { $old.Delete() }
    [void][System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
        $zip, $dexFile, "classes.dex", [System.IO.Compression.CompressionLevel]::Optimal)
}
finally {
    $zip.Dispose()
}
$aligned = Join-Path $Build "aligned.apk"
Invoke-Checked $zipalign @("-f", "-p", "4", $combined, $aligned)

# ---------- 6) 签名 ----------
Write-Host "[6/6] apksigner"
if ($KsPath) {
    $ks = $KsPath
    if (-not (Test-Path $ks)) { throw "keystore 不存在：$ks" }
} else {
    $ksDir = Join-Path $Proj "keystore"
    $ks = Join-Path $ksDir "debug.keystore"
    if (-not (Test-Path $ks)) {
        New-Item -ItemType Directory -Force -Path $ksDir | Out-Null
        Invoke-Checked $keytool @(
            "-genkeypair", "-keystore", $ks,
            "-storepass", "android", "-keypass", "android",
            "-alias", "androiddebugkey", "-keyalg", "RSA", "-keysize", "2048",
            "-validity", "10000", "-dname", "CN=Android Debug,O=Android,C=US"
        )
    }
    $KsAlias = "androiddebugkey"; $KsPass = "android"; $KeyPass = "android"
}
$outApk = Join-Path $Dist ("NativeSettings-{0}.apk" -f $VersionName)
Invoke-Checked $apksigner @(
    "sign", "--ks", $ks, "--ks-key-alias", $KsAlias,
    "--ks-pass", "pass:$KsPass", "--key-pass", "pass:$KeyPass",
    "--v1-signing-enabled", "true", "--v2-signing-enabled", "true",
    "--out", $outApk, $aligned
)
Invoke-Checked $apksigner @("verify", "--verbose", $outApk)

Write-Host "`n==== 构建完成 ====" -ForegroundColor Green
Write-Host "APK: $outApk"
& $aapt2 dump badging $outApk | Select-String -Pattern "^package:|^application-label|^sdkVersion|^targetSdkVersion" | ForEach-Object { $_.Line }
Write-Host ("大小: {0:N1} KB" -f ((Get-Item $outApk).Length / 1KB))
Write-Host "`n安装： adb install -r `"$outApk`""
