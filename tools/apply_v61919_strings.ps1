$ErrorActionPreference = "Stop"
$zh = "C:\Users\Windows 10\Documents\OS\NativeSettingsOpener\src\main\res\values-zh\strings.xml"

$t = [System.IO.File]::ReadAllText($zh, [System.Text.Encoding]::UTF8)
$anchor1 = '<string name="changelog_text" formatted="false">'
$entry = 'v6.19.19 修左滑「运行输出」页被顶栏压住：悬浮顶栏改版后，同一活动的第二个页面（左滑输出页）不再单独插标题栏，但它也没得到「按顶栏高度留白」的待遇 —— 第一张卡片（比如「暂无输出 / 操作一次就会留下记录」）有一半藏在顶栏底下。现在第二个页面同样按悬浮顶栏的真实高度设置顶部留白；自动亮度 / 无线ADB / 蓝牙名称 / 充电动画 四个带输出页的板块一并修好。\n'
if ($t.Contains($anchor1 + 'v6.19.19')) {
    Write-Output "changelog already patched"
} else {
    $t = $t.Replace($anchor1, $anchor1 + $entry)
    [System.IO.File]::WriteAllText($zh, $t, (New-Object System.Text.UTF8Encoding($false)))
    Write-Output "changelog patched"
}
