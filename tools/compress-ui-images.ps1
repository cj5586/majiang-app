Add-Type -AssemblyName System.Drawing

# 把 assets/images/ui 下的背景图统一压成 JPG：最大宽 1600，质量 86
$dir = Join-Path $PSScriptRoot '..\android\app\src\main\assets\images\ui'
$dir = (Resolve-Path $dir).Path

$jpegCodec = [System.Drawing.Imaging.ImageCodecInfo]::GetImageEncoders() |
    Where-Object { $_.MimeType -eq 'image/jpeg' }
$encParams = New-Object System.Drawing.Imaging.EncoderParameters 1
$encParams.Param[0] = New-Object System.Drawing.Imaging.EncoderParameter(
    [System.Drawing.Imaging.Encoder]::Quality, [long]86)

foreach ($f in Get-ChildItem (Join-Path $dir '*.png')) {
    $src = [System.Drawing.Image]::FromFile($f.FullName)
    $maxW = 1600
    $scale = [Math]::Min(1.0, $maxW / $src.Width)
    $w = [int][Math]::Round($src.Width * $scale)
    $h = [int][Math]::Round($src.Height * $scale)
    $bmp = New-Object System.Drawing.Bitmap($w, $h)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
    $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $g.DrawImage($src, 0, 0, $w, $h)
    $g.Dispose()
    $src.Dispose()

    $out = Join-Path $dir ([IO.Path]::GetFileNameWithoutExtension($f.Name) + '.jpg')
    $bmp.Save($out, $jpegCodec, $encParams)
    $bmp.Dispose()
    "$($f.Name) -> $([IO.Path]::GetFileName($out)) ${w}x${h} $([Math]::Round((Get-Item $out).Length / 1KB)) KB"
}
