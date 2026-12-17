# 生成 ic_launcher.png（各密度）与预览图。仅需 Windows 自带 .NET。
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.Drawing

$root = Split-Path $PSScriptRoot -Parent
$resRoot = Join-Path $root "src\main\res"
$targets = @(
    @{ Dir = "mipmap-mdpi";    Size = 48  },
    @{ Dir = "mipmap-hdpi";    Size = 72  },
    @{ Dir = "mipmap-xhdpi";   Size = 96  },
    @{ Dir = "mipmap-xxhdpi";  Size = 144 },
    @{ Dir = "mipmap-xxxhdpi"; Size = 192 }
)

function Draw-GearIcon {
    param([int]$S, [string]$OutFile)

    $bmp = New-Object System.Drawing.Bitmap($S, $S)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.Clear([System.Drawing.Color]::Transparent)

    $bgColor = [System.Drawing.Color]::FromArgb(255, 22, 26, 34)
    $fgColor = [System.Drawing.Color]::FromArgb(255, 238, 243, 250)
    $bgBrush = New-Object System.Drawing.SolidBrush($bgColor)
    $fgBrush = New-Object System.Drawing.SolidBrush($fgColor)

    # 圆角方形底
    $r = [float]($S * 0.23)
    $d = [float]($r * 2)
    $f = [float]$S
    $gp = New-Object System.Drawing.Drawing2D.GraphicsPath
    $gp.AddArc(0, 0, $d, $d, 180, 90)
    $gp.AddArc($f - $d, 0, $d, $d, 270, 90)
    $gp.AddArc($f - $d, $f - $d, $d, $d, 0, 90)
    $gp.AddArc(0, $f - $d, $d, $d, 90, 90)
    $gp.CloseFigure()
    $g.FillPath($bgBrush, $gp)

    # 齿轮：8 个齿 + 圆环 + 中心孔
    $cx = [float]($S / 2)
    $cy = [float]($S / 2)
    $outer = [float]($S * 0.30)
    $inner = [float]($S * 0.205)
    $toothW = [float]($S * 0.115)
    for ($i = 0; $i -lt 8; $i++) {
        $state = $g.Save()
        $g.TranslateTransform($cx, $cy)
        $g.RotateTransform([float]($i * 45))
        $g.FillRectangle($fgBrush, [float](-$toothW / 2), [float](-$outer), $toothW, [float]($outer - $inner + $S * 0.012))
        $g.Restore($state)
    }
    $g.FillEllipse($fgBrush, [float]($cx - $inner), [float]($cy - $inner), [float]($inner * 2), [float]($inner * 2))
    $hole = [float]($S * 0.13)
    $g.FillEllipse($bgBrush, [float]($cx - $hole), [float]($cy - $hole), [float]($hole * 2), [float]($hole * 2))

    $dir = Split-Path $OutFile -Parent
    if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
    $bmp.Save($OutFile, [System.Drawing.Imaging.ImageFormat]::Png)
    $g.Dispose()
    $bmp.Dispose()
}

foreach ($t in $targets) {
    $dir = Join-Path $resRoot $t.Dir
    Draw-GearIcon -S $t.Size -OutFile (Join-Path $dir "ic_launcher.png")
    Write-Host ("{0} -> {1}px" -f $t.Dir, $t.Size)
}

# 预览图（放大版，方便查看）
$preview = Join-Path $PSScriptRoot "ic_launcher_preview.png"
Draw-GearIcon -S 512 -OutFile $preview
Write-Host "预览: $preview"
