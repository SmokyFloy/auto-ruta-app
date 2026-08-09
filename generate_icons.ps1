Add-Type -AssemblyName System.Drawing

$srcPath = "C:\Users\jonat\Downloads\ChatGPT Image 6 ago 2026, 02_47_36 a.m.png"
if (-not (Test-Path $srcPath)) {
    Write-Host "Source image not found"
    exit 1
}

$srcImg = [System.Drawing.Image]::FromFile($srcPath)

$densities = @(
    @{ Name = "mdpi"; Size = 48 },
    @{ Name = "hdpi"; Size = 72 },
    @{ Name = "xhdpi"; Size = 96 },
    @{ Name = "xxhdpi"; Size = 144 },
    @{ Name = "xxxhdpi"; Size = 192 }
)

$basePath = "C:\Users\jonat\AndroidStudioProjects\auto-ruta-app\app\src\main\res"

foreach ($density in $densities) {
    $size = $density.Size
    $dirName = "mipmap-$($density.Name)"
    $dirPath = Join-Path -Path $basePath -ChildPath $dirName
    if (-not (Test-Path $dirPath)) {
        New-Item -ItemType Directory -Force -Path $dirPath | Out-Null
    }
    
    # Square icon
    $bmp = New-Object System.Drawing.Bitmap($size, $size)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.DrawImage($srcImg, 0, 0, $size, $size)
    $g.Dispose()
    
    $outPath = Join-Path -Path $dirPath -ChildPath "ic_launcher.png"
    $bmp.Save($outPath, [System.Drawing.Imaging.ImageFormat]::Png)
    
    # Round icon
    $bmpRound = New-Object System.Drawing.Bitmap($size, $size)
    $gRound = [System.Drawing.Graphics]::FromImage($bmpRound)
    $gRound.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    
    $path = New-Object System.Drawing.Drawing2D.GraphicsPath
    $path.AddEllipse(0, 0, $size, $size)
    $gRound.SetClip($path)
    $gRound.DrawImage($srcImg, 0, 0, $size, $size)
    $gRound.Dispose()
    
    $outPathRound = Join-Path -Path $dirPath -ChildPath "ic_launcher_round.png"
    $bmpRound.Save($outPathRound, [System.Drawing.Imaging.ImageFormat]::Png)
    
    $bmp.Dispose()
    $bmpRound.Dispose()
}

$srcImg.Dispose()
Write-Host "Icons generated successfully"
