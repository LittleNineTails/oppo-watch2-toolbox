$ErrorActionPreference = "Stop"
$zh = "C:\Users\Windows 10\Documents\OS\NativeSettingsOpener\src\main\res\values-zh\strings.xml"
$en = "C:\Users\Windows 10\Documents\OS\NativeSettingsOpener\src\main\res\values\strings.xml"

# ---------- 1) 新增 UI 文案（中英） ----------
$zhBlock = '<string name="ab_pre_snap_title">熄屏立即采样</string>' + "`n" +
    '    <string name="ab_pre_snap_info">熄屏的瞬间先立刻采一帧光（默认开）：熄屏几秒后再抬腕，亮屏第一帧用的就是「熄屏那一刻」的读数；关掉则等第一个采样间隔到点才采第一帧（省掉这一次采样）。只在「熄屏预调」开启时有效。</string>' + "`n" +
    '    <string name="sub_pre_snap_on">已开启 · 熄屏后立刻采一帧</string>' + "`n" + '    '
$enBlock = '<string name="ab_pre_snap_title">Sample right at screen-off</string>' + "`n" +
    '    <string name="ab_pre_snap_info">Take one light reading the moment the screen turns off (default on): raising your wrist seconds later uses the reading from the instant it went off. Turn it off to skip that immediate sample and wait for the first interval instead. Only active while "Pre-adjust while off" is on.</string>' + "`n" +
    '    <string name="sub_pre_snap_on">On · samples right at screen-off</string>' + "`n" + '    '

foreach ($pair in @(@($zh, $zhBlock), @($en, $enBlock))) {
    $p = $pair[0]; $block = $pair[1]
    $t = [System.IO.File]::ReadAllText($p, [System.Text.Encoding]::UTF8)
    if ($t.Contains('ab_pre_snap_title')) {
        Write-Output ("skip (already patched): " + $p)
    } else {
        $anchor = '<string name="ab_pre_sec_title">'
        if (-not $t.Contains($anchor)) { throw ("anchor missing: " + $p) }
        $t = $t.Replace($anchor, $block + $anchor)
        [System.IO.File]::WriteAllText($p, $t, (New-Object System.Text.UTF8Encoding($false)))
        Write-Output ("keys added: " + $p)
    }
}

function PatchBoth($zhOld, $zhNew, $enOld, $enNew, $tag) {
    foreach ($pair in @(@($zh, $zhOld, $zhNew, $tag + "-zh"), @($en, $enOld, $enNew, $tag + "-en"))) {
        $p = $pair[0]; $old = $pair[1]; $new = $pair[2]; $name = $pair[3]
        $t = [System.IO.File]::ReadAllText($p, [System.Text.Encoding]::UTF8)
        if ($t.Contains($new)) {
            Write-Output ("skip: " + $name)
        } elseif (-not $t.Contains($old)) {
            Write-Output ("ANCHOR MISSING: " + $name)
        } else {
            $t = $t.Replace($old, $new)
            [System.IO.File]::WriteAllText($p, $t, (New-Object System.Text.UTF8Encoding($false)))
            Write-Output ("patched: " + $name)
        }
    }
}

# ---------- 2) help_ab 的「省电」小条目同步新机制（中英） ----------
PatchBoth `
    '· 省电：亮屏时 1 秒采样一次；熄屏后默认完全停采样（打开「熄屏预调」会改成 15 秒慢速采光，抬手即到位）；变化小于量程 1% 不写。' `
    '· 省电：亮屏 200ms 采样；熄屏后默认完全停采样（打开「熄屏预调」后改成「按需采样」：默认熄屏瞬间先采一帧、之后按设定间隔再采，抬手即到位；「熄屏立即采样」可关掉那一帧）；变化小于量程 1% 不写。' `
    'Sampling only while the screen is on (200 ms), paused when off;' `
    'Sampling only while the screen is on (200 ms); when off it stops, unless "Pre-adjust while off" is on (then it samples on demand: one reading right at screen-off - toggled by "Sample right at screen-off" - plus one per chosen interval);' `
    "help_ab_power"

# ---------- 3) 中文：更新日志 + 实现原理 ----------
$t = [System.IO.File]::ReadAllText($zh, [System.Text.Encoding]::UTF8)

$anchor1 = '<string name="changelog_text" formatted="false">'
$entry = 'v6.19.16 熄屏预调新增「熄屏立即采样」开关（默认开，在熄屏预调卡片里）：开 = 熄屏的瞬间立刻采一帧光 —— 熄屏几秒后再抬腕，亮屏第一帧用的就是「熄屏那一刻」的读数，快速熄屏-亮屏也不会用到旧数据；关 = 等第一个采样间隔到点再采第一帧（省掉这一次采样和唤醒）。只在「熄屏预调」开启时有效。\n'
if ($t.Contains($anchor1 + 'v6.19.16')) {
    Write-Output "changelog already patched"
} else {
    $t = $t.Replace($anchor1, $anchor1 + $entry)
    Write-Output "changelog patched"
}

$a3 = '两个锚点均取自服务实时状态（confirmAnchor / holdAnchor），页面每 1.5 秒刷新。</string>'
$b3 = '两个锚点均取自服务实时状态（confirmAnchor / holdAnchor），页面每 1.5 秒刷新（v6.19.15 起提速到 400ms）。\n\n【熄屏立即采样（v6.19.16）】\n熄屏预调的子开关（nsx / autobright_pre_snap，默认开）：开 = 熄屏处理时立即启动一轮按需采样（handleScreenOff / 服务熄屏启动 / ACTION_REFRESH 三处路径统一按开关处理）；关 = 第一轮采样延迟一个间隔再启动。熄屏几秒内的「熄屏-亮屏」场景依赖这一帧保持读数新鲜。</string>'
if ($t.Contains('熄屏立即采样（v6.19.16）')) {
    Write-Output "principle already patched"
} else {
    if (-not $t.Contains($a3)) { throw "principle anchor not found" }
    $t = $t.Replace($a3, $b3)
    Write-Output "principle patched"
}
[System.IO.File]::WriteAllText($zh, $t, (New-Object System.Text.UTF8Encoding($false)))
Write-Output "saved"
