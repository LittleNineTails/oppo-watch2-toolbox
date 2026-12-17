<#
    adb-file.ps1 — 走「App 自带无线通道」传文件 / 装包（不需要数据线）

    前置：手表 App → 无线ADB → 点一下「无线通道（App 服务端）」
          （它会显示：adb connect 192.168.0.134:5555）

    用法：
      powershell -File adb-file.ps1 push    <本地文件>        [手表路径]
      powershell -File adb-file.ps1 pull    <手表路径> <本地文件>
      powershell -File adb-file.ps1 ls      [目录]
      powershell -File adb-file.ps1 install <手表上的APK路径>

    手表路径里 /app 等于应用自己的可写目录
    （/sdcard/Android/data/com.watch.nativesettings/files）
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][ValidateSet("push", "pull", "ls", "install", "logcat", "shell")][string]$Action,
    [string]$Path1,
    [string]$Path2,
    [string]$Serial = "192.168.0.134:5555"
)
$ErrorActionPreference = "Stop"
$Proj = Split-Path -Parent $PSScriptRoot
$Root = Split-Path -Parent $Proj
$Adb = Join-Path $Root ".toolchain\platform-tools\adb.exe"
if (-not (Test-Path $Adb)) { throw "找不到 adb：$Adb" }

function Sh([string]$cmd) { & $Adb -s $Serial shell $cmd 2>&1 }

switch ($Action) {
    "push" {
        if (-not $Path1) { throw "缺少本地文件路径" }
        $local = (Resolve-Path -LiteralPath $Path1).Path
        if (-not $Path2) { $Path2 = "/app/" + (Split-Path -Leaf $local) }
        $bytes = [IO.File]::ReadAllBytes($local)
        $size = $bytes.Length
        Write-Host ("推送 {0}（{1} 字节）→ {2}" -f $local, $size, $Path2)
        # base64 分片（每片 2499 字节原文 = 3332 个 base64 字符），完全走命令参数，不依赖 stdin
        $chunk = 2499
        $off = 0
        $t0 = Get-Date
        while ($off -lt $size) {
            $n = [Math]::Min($chunk, $size - $off)
            $b64 = [Convert]::ToBase64String($bytes, $off, $n)
            $r = Sh "miniadb-put $Path2 $off $b64"
            if (-not ($r -match "OK")) { throw ("分片写入失败（偏移 $off）：" + ($r -join " ")) }
            $off += $n
            if (($off % (2499 * 20)) -eq 0 -or $off -ge $size) {
                Write-Host ("  已写入 {0}/{1} 字节" -f $off, $size)
            }
        }
        Write-Host ("完成，用时 {0:N1} 秒" -f ((Get-Date) - $t0).TotalSeconds)
    }
    "pull" {
        if (-not $Path1 -or -not $Path2) { throw "用法：pull <手表路径> <本地文件>" }
        Write-Host ("拉取 {0} → {1}" -f $Path1, $Path2)
        $lines = & $Adb -s $Serial shell "miniadb-pull $Path1" 2>&1
        $size = 0
        $b64 = ""
        foreach ($l in $lines) {
            $s = ($l -replace "`r", "").Trim()
            if ($s -like "SIZE *") { $size = [int]($s.Substring(5)) ; continue }
            if ($s -eq "END") { break }
            if ($s -like "FAIL:*") { throw $s }
            if ($s.Length -gt 0) { $b64 += $s }
        }
        if ($b64.Length -eq 0) { throw "没有收到数据（手表上是否点了「无线通道」？）" }
        [IO.File]::WriteAllBytes($Path2, [Convert]::FromBase64String($b64))
        Write-Host ("完成：{0}（{1} 字节）" -f $Path2, (Get-Item -LiteralPath $Path2).Length)
    }
    "ls" {
        $p = if ($Path1) { $Path1 } else { "/app" }
        Sh "miniadb-ls $p"
    }
    "install" {
        if (-not $Path1) { throw "用法：install <手表上的APK路径>" }
        Write-Host "让手表打开安装界面…"
        Sh "miniadb-install $Path1"
    }
    "logcat" {
        $n = if ($Path1) { $Path1 } else { "200" }
        Sh "miniadb-logcat $n"
    }
    "shell" {
        if (-not $Path1) { throw "用法：shell <命令>" }
        Sh $Path1
    }
}
