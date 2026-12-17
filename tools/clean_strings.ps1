$ErrorActionPreference = "Stop"
function Clean([string]$path, [string]$out) {
    $t = [System.IO.File]::ReadAllText($path)
    $re = [regex]'<string\s+name="([^"]+)"([^>]*?)>(.*?)</string>'
    $order = New-Object System.Collections.ArrayList
    $seen = @{}
    $val = @{}
    $att = @{}
    foreach ($m in $re.Matches($t)) {
        $n = $m.Groups[1].Value
        if (-not $seen.ContainsKey($n)) { $seen[$n] = $true; [void]$order.Add($n) }
        $val[$n] = $m.Groups[3].Value
        $att[$n] = $m.Groups[2].Value
    }
    # 其它标签检查
    $others = [regex]::Matches($t, '<(string-array|integer-array|array|item|color|dimen|bool|integer|plurals)\b')
    $oc = @{}
    foreach ($o in $others) { $k = $o.Groups[1].Value; if (-not $oc.ContainsKey($k)) { $oc[$k] = 0 }; $oc[$k] = $oc[$k] + 1 }
    $sb = New-Object System.Text.StringBuilder
    [void]$sb.Append("<?xml version=`"1.0`" encoding=`"utf-8`"?>`n<resources>`n")
    foreach ($n in $order) {
        $a = $att[$n]
        [void]$sb.Append("    <string name=`"$n`"$a>$($val[$n])</string>`n")
    }
    [void]$sb.Append("</resources>`n")
    [System.IO.File]::WriteAllText($out, $sb.ToString(), (New-Object System.Text.UTF8Encoding($false)))
    Write-Host ("cleaned -> $out  strings=" + $order.Count + "  others=" + (($oc.GetEnumerator() | ForEach-Object { "$($_.Key):$($_.Value)" }) -join ","))
}
Clean "C:\Users\Windows 10\Documents\OS\NativeSettingsOpener\src\main\res\values-zh\strings.xml" "C:\Users\Windows 10\Documents\OS\NativeSettingsOpener\src\main\res\values-zh\strings.clean.xml"
Clean "C:\Users\Windows 10\Documents\OS\NativeSettingsOpener\src\main\res\values\strings.xml" "C:\Users\Windows 10\Documents\OS\NativeSettingsOpener\src\main\res\values\strings.clean.xml"