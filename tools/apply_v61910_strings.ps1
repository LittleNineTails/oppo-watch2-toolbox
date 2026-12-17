$ErrorActionPreference = "Stop"
$zh = "C:\Users\Windows 10\Documents\OS\NativeSettingsOpener\src\main\res\values-zh\strings.xml"
$en = "C:\Users\Windows 10\Documents\OS\NativeSettingsOpener\src\main\res\values\strings.xml"

# ---------- 1) 新增 UI 文案（中英） ----------
$zhBlock = '<string name="tune_med_title">尖峰忽略</string>' + "`n" +
    '    <string name="tune_med_sub">中值窗 —— 挡单帧 / 双帧毛刺（1 / 3 / 5 点）</string>' + "`n" +
    '    <string name="tune_med_off">关闭</string>' + "`n" +
    '    <string name="tune_med_3">3 点</string>' + "`n" +
    '    <string name="tune_med_5">5 点</string>' + "`n" + '    '
$enBlock = '<string name="tune_med_title">Spike filter</string>' + "`n" +
    '    <string name="tune_med_sub">Median window - rejects 1/2-frame glitches (1 / 3 / 5 points)</string>' + "`n" +
    '    <string name="tune_med_off">Off</string>' + "`n" +
    '    <string name="tune_med_3">3 pts</string>' + "`n" +
    '    <string name="tune_med_5">5 pts</string>' + "`n" + '    '

foreach ($pair in @(@($zh, $zhBlock), @($en, $enBlock))) {
    $p = $pair[0]; $block = $pair[1]
    $t = [System.IO.File]::ReadAllText($p, [System.Text.Encoding]::UTF8)
    if ($t.Contains('tune_med_title')) {
        Write-Output ("skip (already patched): " + $p)
    } else {
        $anchor = '<string name="tune_bright_title">'
        if (-not $t.Contains($anchor)) { throw ("anchor missing: " + $p) }
        $t = $t.Replace($anchor, $block + $anchor)
        [System.IO.File]::WriteAllText($p, $t, (New-Object System.Text.UTF8Encoding($false)))
        Write-Output ("keys added: " + $p)
    }
}

# ---------- 2) help_stable 追加说明（中英） ----------
$t = [System.IO.File]::ReadAllText($zh, [System.Text.Encoding]::UTF8)
$a = '· 默认：变亮 1.5 秒、变暗 2.2 秒。</string>'
$b = '· 默认：变亮 1.5 秒、变暗 2.2 秒。\n· 尖峰忽略（中值窗，1 / 3 / 5 点）：关闭 = 最快（正常变化不加延迟，但带内单帧毛刺会直达亮度）；3 点 = 默认（挡 1 帧毛刺，所有变化 +约 0.2 秒）；5 点 = 更强（挡 2 帧毛刺，+约 0.4 秒）。抗干扰开关关闭时该项不生效。</string>'
if ($t.Contains('尖峰忽略（中值窗')) {
    Write-Output "zh help_stable already patched"
} else {
    if (-not $t.Contains($a)) { throw "zh help_stable anchor not found" }
    $t = $t.Replace($a, $b)
    Write-Output "zh help_stable patched"
}

# ---------- 3) 中文：更新日志 + 实现原理 ----------
$anchor1 = '<string name="changelog_text" formatted="false">'
$entry = 'v6.19.10 「尖峰忽略」做成可调（抗干扰页面，1 / 3 / 5 点）：中值窗越大越能挡毛刺，代价是所有变化多加帧延迟 —— 关闭（1 点）= 最快、无额外延迟，但正常波动带内的单帧毛刺会直达亮度；3 点 = 默认（挡 1 帧毛刺，加约 0.2 秒）；5 点 = 加强（挡 2 帧毛刺，加约 0.4 秒）。对超出正常波动带的大跳变尖峰，确认时长本身就能挡；这一项主要保护带内毛刺。抗干扰开关关闭时该项不生效，改完立即生效。\n'
if ($t.Contains($anchor1 + 'v6.19.10')) {
    Write-Output "changelog already patched"
} else {
    $t = $t.Replace($anchor1, $anchor1 + $entry)
    Write-Output "changelog patched"
}

$a3 = '熄屏仍是按需采样，不增加待机耗电。</string>'
$b3 = '熄屏仍是按需采样，不增加待机耗电。\n\n【尖峰忽略可调（v6.19.10）】\n中值窗点数存于 nsx / autobright_median_n（1/3/5，默认 3）。N 点中值 = 取最近 N 帧的中间值：能抹掉最多 (N-1)/2 帧的毛刺，同时给所有变化加 (N-1)/2 帧延迟（200ms 采样下 3 点 ≈0.2 秒、5 点 ≈0.4 秒）。带外大跳变的尖峰由「确认时长」层单独兜住；这一项主要保护正常波动带内的毛刺，并让喂给状态机的值更干净。</string>'
if ($t.Contains('尖峰忽略可调（v6.19.10）')) {
    Write-Output "principle already patched"
} else {
    if (-not $t.Contains($a3)) { throw "principle anchor not found" }
    $t = $t.Replace($a3, $b3)
    Write-Output "principle patched"
}
[System.IO.File]::WriteAllText($zh, $t, (New-Object System.Text.UTF8Encoding($false)))

# ---------- 4) 英文 help_stable ----------
$t = [System.IO.File]::ReadAllText($en, [System.Text.Encoding]::UTF8)
$a = 'Defaults: brighten 1.5 s, darken 2.2 s.</string>'
$b = 'Defaults: brighten 1.5 s, darken 2.2 s. Spike filter (median window, 1/3/5 points): Off = fastest (no extra delay, but in-band single-frame glitches go straight through); 3 pts = default (rejects 1-frame glitches, +~0.2 s on every change); 5 pts = stronger (rejects 2-frame glitches, +~0.4 s). Inactive while the anti-interference switch is off.</string>'
if ($t.Contains('Spike filter (median window')) {
    Write-Output "en help_stable already patched"
} else {
    if (-not $t.Contains($a)) { throw "en help_stable anchor not found" }
    $t = $t.Replace($a, $b)
    [System.IO.File]::WriteAllText($en, $t, (New-Object System.Text.UTF8Encoding($false)))
    Write-Output "en help_stable patched"
}
Write-Output "saved"
