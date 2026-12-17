$ErrorActionPreference = "Stop"
function Analyze([string]$path, [string]$tag) {
    $t = [System.IO.File]::ReadAllText($path)
    $re = [regex]'<string\s+name="([^"]+)"([^>]*?)>(.*?)</string>'
    $ms = $re.Matches($t)
    $order = New-Object System.Collections.ArrayList
    $first = @{}
    $last = @{}
    $cnt = @{}
    foreach ($m in $ms) {
        $n = $m.Groups[1].Value
        if (-not $cnt.ContainsKey($n)) { $cnt[$n] = 0; [void]$order.Add($n); $first[$n] = $m.Groups[3].Value }
        $cnt[$n] = $cnt[$n] + 1
        $last[$n] = $m.Groups[3].Value
    }
    $diff = @()
    foreach ($n in $order) { if ($first[$n] -ne $last[$n]) { $diff += $n } }
    Write-Host ("[$tag] entries=" + $ms.Count + " distinct=" + $order.Count + " differing=" + $diff.Count)
    $arrRe = [regex]'<string-array\s+name="([^"]+)"'
    Write-Host ("[$tag] string-array count=" + $arrRe.Matches($t).Count)
    if ($diff.Count -gt 0) {
        $out = @()
        foreach ($n in $diff) { $out += ("=== " + $n + "`nFIRST: " + $first[$n] + "`nLAST : " + $last[$n]) }
        $rp = "C:\Users\Windows 10\Documents\OS\NativeSettingsOpener\tools\diff_" + $tag + ".txt"
        [System.IO.File]::WriteAllText($rp, ($out -join "`n`n"), (New-Object System.Text.UTF8Encoding($false)))
        Write-Host ("[$tag] diff report -> " + $rp)
    }
}
Analyze "C:\Users\Windows 10\Documents\OS\NativeSettingsOpener\src\main\res\values-zh\strings.xml" "zh"
Analyze "C:\Users\Windows 10\Documents\OS\NativeSettingsOpener\src\main\res\values\strings.xml" "en"