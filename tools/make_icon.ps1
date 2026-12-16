param(
    [string]$IcoPath = "$PSScriptRoot\..\src\main\resources\akkord.ico",
    [string]$PngPath = "$PSScriptRoot\..\src\main\resources\akkord-icon.png"
)

Add-Type -AssemblyName System.Drawing

function New-RoundedPath {
    param([float]$X, [float]$Y, [float]$W, [float]$H, [float]$R)
    $path = New-Object System.Drawing.Drawing2D.GraphicsPath
    $d = $R * 2
    $path.AddArc($X, $Y, $d, $d, 180, 90)
    $path.AddArc($X + $W - $d, $Y, $d, $d, 270, 90)
    $path.AddArc($X + $W - $d, $Y + $H - $d, $d, $d, 0, 90)
    $path.AddArc($X, $Y + $H - $d, $d, $d, 90, 90)
    $path.CloseFigure()
    return $path
}

function New-AkkordIconBitmap {
    param([int]$Size)
    $bmp = New-Object System.Drawing.Bitmap($Size, $Size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $g.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
    $g.Clear([System.Drawing.Color]::Transparent)
    $scale = $Size / 256.0
    $g.ScaleTransform($scale, $scale)

    $shape = New-RoundedPath 8 8 240 240 58
    $darkBrush = New-Object System.Drawing.Drawing2D.LinearGradientBrush(
        (New-Object System.Drawing.RectangleF(8, 8, 240, 240)),
        [System.Drawing.Color]::FromArgb(255, 28, 37, 57),
        [System.Drawing.Color]::FromArgb(255, 9, 13, 21),
        58.0
    )
    $g.FillPath($darkBrush, $shape)

    $edgeBrush = New-Object System.Drawing.Drawing2D.LinearGradientBrush(
        (New-Object System.Drawing.RectangleF(8, 8, 240, 240)),
        [System.Drawing.Color]::FromArgb(235, 169, 155, 214),
        [System.Drawing.Color]::FromArgb(235, 134, 179, 163),
        58.0
    )
    $edgePen = New-Object System.Drawing.Pen($edgeBrush, 5.0)
    $edgePen.LineJoin = [System.Drawing.Drawing2D.LineJoin]::Round
    $g.DrawPath($edgePen, $shape)

    $letter = New-Object System.Drawing.Drawing2D.GraphicsPath
    $letter.FillMode = [System.Drawing.Drawing2D.FillMode]::Alternate
    $outer = [System.Drawing.PointF[]]@(
        (New-Object System.Drawing.PointF(128, 40)),
        (New-Object System.Drawing.PointF(216, 212)),
        (New-Object System.Drawing.PointF(174, 212)),
        (New-Object System.Drawing.PointF(159, 178)),
        (New-Object System.Drawing.PointF(97, 178)),
        (New-Object System.Drawing.PointF(82, 212)),
        (New-Object System.Drawing.PointF(40, 212))
    )
    $hole = [System.Drawing.PointF[]]@(
        (New-Object System.Drawing.PointF(128, 92)),
        (New-Object System.Drawing.PointF(109, 142)),
        (New-Object System.Drawing.PointF(147, 142))
    )
    $letter.AddPolygon($outer)
    $letter.AddPolygon($hole)

    $letterBrush = New-Object System.Drawing.Drawing2D.LinearGradientBrush(
        (New-Object System.Drawing.RectangleF(40, 40, 176, 172)),
        [System.Drawing.Color]::FromArgb(255, 184, 168, 228),
        [System.Drawing.Color]::FromArgb(255, 134, 185, 168),
        55.0
    )
    $g.FillPath($letterBrush, $letter)

    $letterBrush.Dispose()
    $letter.Dispose()
    $edgePen.Dispose()
    $edgeBrush.Dispose()
    $darkBrush.Dispose()
    $shape.Dispose()
    $g.Dispose()
    return $bmp
}

$sizes = @(16, 20, 24, 32, 40, 48, 64, 128, 256)
$frames = New-Object System.Collections.Generic.List[byte[]]
foreach ($size in $sizes) {
    $bitmap = New-AkkordIconBitmap $size
    $stream = New-Object System.IO.MemoryStream
    $bitmap.Save($stream, [System.Drawing.Imaging.ImageFormat]::Png)
    $frames.Add($stream.ToArray())
    $bitmap.Dispose()
    $stream.Dispose()
}

$ico = New-Object System.IO.MemoryStream
$writer = New-Object System.IO.BinaryWriter($ico)
$writer.Write([uint16]0)
$writer.Write([uint16]1)
$writer.Write([uint16]$sizes.Count)
$offset = 6 + 16 * $sizes.Count
for ($i = 0; $i -lt $sizes.Count; $i++) {
    $size = $sizes[$i]
    $writtenSize = if ($size -ge 256) { 0 } else { $size }
    $writer.Write([byte]$writtenSize)
    $writer.Write([byte]$writtenSize)
    $writer.Write([byte]0)
    $writer.Write([byte]0)
    $writer.Write([uint16]1)
    $writer.Write([uint16]32)
    $writer.Write([uint32]$frames[$i].Length)
    $writer.Write([uint32]$offset)
    $offset += $frames[$i].Length
}
foreach ($frame in $frames) {
    $writer.Write($frame)
}
$writer.Flush()

$icoDir = Split-Path -Parent $IcoPath
$pngDir = Split-Path -Parent $PngPath
New-Item -ItemType Directory -Force -Path $icoDir, $pngDir | Out-Null
[System.IO.File]::WriteAllBytes($IcoPath, $ico.ToArray())

$large = New-AkkordIconBitmap 256
$large.Save($PngPath, [System.Drawing.Imaging.ImageFormat]::Png)
$large.Dispose()

$writer.Dispose()
$ico.Dispose()
Write-Output "ICO: $IcoPath ($((Get-Item $IcoPath).Length) bytes)"
Write-Output "PNG: $PngPath ($((Get-Item $PngPath).Length) bytes)"
