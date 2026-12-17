<#
    verify-wifiadb.ps1 — 安装 v3.2 并验证「一键启用无线 ADB」端到端流程

    用法（PC 已连手表，USB 或无线任选）：
      powershell -NoProfile -ExecutionPolicy Bypass -File verify-wifiadb.ps1
      powershell -NoProfile -ExecutionPolicy Bypass -File verify-wifiadb.ps1 -Ip 192.168.0.134

    脚本做的事：
      1. 找到设备（USB 序列号 de56882 → 无线 5555 → 无线 6776，依次尝试）
      2. adb install -r dist\NativeSettings-3.2.apk
      3. 补授权限 WRITE_SECURE_SETTINGS
      4. 打开 Wireless ADB 页、点「Enable Wireless ADB」，从 logcat 抓 NsxWifiAdb 全过程
      5. 在 PC 侧探测监听端口 + adb connect 实测
      6. 截图存到 ..\..\verify\
#>
[CmdletBinding()]
param(
    [string]$Serial = "de56882",
    [string]$Ip = "192.168.0.134",
    [string]$Apk = "",
    [int]$LogWaitSec = 40
)

$ErrorActionPreference = "Stop"
$Proj = Split-Path -Parent $PSScriptRoot
$Root = Split-Path -Parent $Proj
$Adb = Join-Path $Root ".toolchain\platform-tools\adb.exe"
if (-not (Test-Path $Adb)) { throw "找不到 adb：$Adb" }
if (-not $Apk) {
    $Apk = (Get-ChildItem (Join-Path $Proj "dist") -Filter "NativeSettings-*.apk" |
        Sort-Object LastWriteTime | Select-Object -Last 1).FullName
}
$VerifyDir = Join-Path $Root "verify"
New-Item -ItemType Directory -Force -Path $VerifyDir | Out-Null

function Try-Adb([string[]]$Args) {
    try { & $Adb @Args 2>&1 } catch { "" }
}

# ---------- 1. 找设备 ----------
$dev = ""
if ((Try-Adb @("-s", $Serial, "get-state")) -match "device") {
    $dev = $Serial
} else {
    foreach ($p in 5555, 6776) {
        & $Adb connect ("{0}:{1}" -f $Ip, $p) | Out-Null
        Start-Sleep -Milliseconds 800
        if ((Try-Adb @("-s", ("{0}:{1}" -f $Ip, $p), "get-state")) -match "device") {
            $dev = "{0}:{1}" -f $Ip, $p
            break
        }
    }
}
if (-not $dev) { throw "没有可用设备：先让手表恢复 USB 调试（应用里的 Restore USB debugging），或确认无线 ADB 已开启。" }
Write-Host "device  : $dev"
Write-Host "apk     : $Apk"

function D([string[]]$Args) { & $Adb -s $dev @Args }

# ---------- 2. 安装 ----------
Write-Host "`n[1/5] install"
D @("install", "-r", $Apk)

# ---------- 3. 权限 ----------
Write-Host "[2/5] grant WRITE_SECURE_SETTINGS"
D @("shell", "pm", "grant", "com.watch.nativesettings", "android.permission.WRITE_SECURE_SETTINGS")
D @("shell", "dumpsys", "package", "com.watch.nativesettings") |
    Select-String "WRITE_SECURE_SETTINGS" | ForEach-Object { $_.Line.Trim() }

# ---------- 4. 驱动应用按钮 ----------
Write-Host "[3/5] open Wireless ADB page + tap Enable"
D @("shell", "logcat", "-c")
D @("shell", "am", "start", "-n", "com.watch.nativesettings/.WifiAdbActivity")
Start-Sleep -Seconds 2
D @("exec-out", "screencap", "-p") | Out-File -Encoding Default (Join-Path $VerifyDir "wifiadb_before.png")

$ui = (D @("shell", "uiautomator", "dump", "/sdcard/wa.xml")) -join "`n"
$xml = (D @("shell", "cat", "/sdcard/wa.xml")) -join "`n"
$btn = $null
foreach ($m in [regex]::Matches($xml, 'resource-id="com\.watch\.nativesettings:id/btn_wifiadb_enable"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')) {
    $x = [int](($m.Groups[1].Value -as [int]) ); $y = [int]$m.Groups[2].Value
    $x2 = [int]$m.Groups[3].Value; $y2 = [int]$m.Groups[4].Value
    $btn = @([int](($x + $x2) / 2), [int](($y + $y2) / 2))
}
if (-not $btn) { Write-Host "!! 未找到按钮坐标，改用固定坐标 (200,150)"; $btn = @(200, 150) }
Write-Host ("tap @ {0},{1}" -f $btn[0], $btn[1])
D @("shell", "input", "tap", $btn[0], $btn[1])

Write-Host "[4/5] collect logcat (NsxWifiAdb) for $LogWaitSec s"
$deadline = (Get-Date).AddSeconds($LogWaitSec)
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds 5
    $line = (D @("shell", "logcat", "-d", "-s", "NsxWifiAdb")) -join "`n"
    if ($line -match "listening on|no TCP listener|all attempts done") { break }
}
(D @("shell", "logcat", "-d", "-s", "NsxWifiAdb")) | Tee-Object -FilePath (Join-Path $VerifyDir "wifiadb_log.txt")
D @("exec-out", "screencap", "-p") | Out-File -Encoding Default (Join-Path $VerifyDir "wifiadb_after.png")

# ---------- 5. PC 侧实测 ----------
Write-Host "[5/5] PC side probe"
foreach ($p in 5555, 6776) {
    $ok = Test-NetConnection -ComputerName $Ip -Port $p -InformationLevel Quiet -WarningAction SilentlyContinue
    Write-Host ("  {0}:{1} -> {2}" -f $Ip, $p, $ok)
    if ($ok) {
        & $Adb connect ("{0}:{1}" -f $Ip, $p)
        & $Adb -s ("{0}:{1}" -f $Ip, $p) shell "getprop service.adb.tcp.port"
    }
}
Write-Host "`n结果见 $VerifyDir\wifiadb_log.txt / wifiadb_after.png"
