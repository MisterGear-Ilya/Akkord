param(
    [string]$Version = "6.8.0",
    [string]$UpgradeUuid = "8f7c4d2a-6f3e-4d80-9a25-3c7f1c8e5b41",
    [string]$WixVersion = "wix3112rtm"
)

$ErrorActionPreference = "Stop"
$root = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$build = Join-Path $root "build"
$appDir = Join-Path $build "compose\binaries\main\app\Akkord"
$jarDir = Join-Path $appDir "app"
$mainJar = Get-ChildItem $jarDir -Filter "akkord-*.jar" -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $mainJar) {
    throw "Application JAR not found in $jarDir. Run BUILD_WINDOWS_MSI.bat (it builds the portable app first)."
}

$runtimeDir = Join-Path $build "compose\tmp\main\runtime"
if (-not (Test-Path (Join-Path $runtimeDir "release"))) {
    $runtimeDir = Join-Path $appDir "runtime"
}
if (-not (Test-Path (Join-Path $runtimeDir "release"))) {
    throw "Bundled Java runtime not found. Run BUILD_WINDOWS_MSI.bat again."
}

$icon = Join-Path $root "src\main\resources\akkord.ico"
if (-not (Test-Path $icon)) {
    $icon = $null
}

$wixDir = Join-Path $build "wix311"
if (-not (Test-Path (Join-Path $wixDir "light.exe"))) {
    $installedCandle = Get-Command candle.exe -ErrorAction SilentlyContinue
    if ($installedCandle) {
        $wixDir = Split-Path -Parent $installedCandle.Source
    } else {
        Write-Host "Downloading WiX Toolset 3.11..."
        New-Item -ItemType Directory -Force -Path $wixDir | Out-Null
        $zip = Join-Path $env:TEMP "wix311-binaries.zip"
        Invoke-WebRequest -UseBasicParsing `
            -Uri "https://github.com/wixtoolset/wix3/releases/download/$WixVersion/wix311-binaries.zip" `
            -OutFile $zip
        Expand-Archive -Path $zip -DestinationPath $wixDir -Force
    }
}

$stage = Join-Path $build "compose\tmp\msi-input"
if (Test-Path $stage) { Remove-Item $stage -Recurse -Force }
New-Item -ItemType Directory -Force -Path $stage | Out-Null
Get-ChildItem $jarDir -File | Where-Object {
    $_.Name -notin @("Akkord.cfg", ".jpackage.xml") -and $_.Extension -ne ".sha256"
} | ForEach-Object {
    Copy-Item $_.FullName $stage
}
$appResources = Join-Path $jarDir "resources"
if (Test-Path $appResources) {
    Copy-Item $appResources (Join-Path $stage "resources") -Recurse -Force
}

$dest = Join-Path $root "dist"
New-Item -ItemType Directory -Force -Path $dest | Out-Null
$outFile = Join-Path $dest "Akkord-$Version.msi"
if (Test-Path $outFile) { Remove-Item $outFile -Force }

$jpackage = $null
if ($env:JAVA_HOME) {
    $jpackage = Join-Path $env:JAVA_HOME "bin\jpackage.exe"
}
if (-not $jpackage -or -not (Test-Path $jpackage)) {
    $java = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($java) {
        $jpackage = Join-Path (Split-Path -Parent $java.Source) "jpackage.exe"
    }
}
if (-not $jpackage -or -not (Test-Path $jpackage)) {
    $jpackage = "C:\Program Files\Java\jdk-17\bin\jpackage.exe"
}
if (-not (Test-Path $jpackage)) {
    throw "jpackage.exe not found. Install JDK 17."
}

$arguments = @(
    "--input", $stage,
    "--runtime-image", $runtimeDir,
    "--main-jar", $mainJar.Name,
    "--main-class", "dev.akkord.MainKt",
    "--java-options", "-Dcompose.application.resources.dir=`$APPDIR\resources",
    "--java-options", "-Dcompose.application.configure.swing.globals=true",
    "--java-options", "-Dskiko.library.path=`$APPDIR",
    "--type", "msi",
    "--dest", $dest,
    "--name", "Akkord",
    "--description", "Akkord - reader with music for every scene",
    "--app-version", $Version,
    "--vendor", "Akkord",
    "--win-dir-chooser",
    "--win-per-user-install",
    "--win-shortcut",
    "--win-menu",
    "--win-menu-group", "Akkord",
    "--win-upgrade-uuid", $UpgradeUuid
)
if ($icon) {
    $arguments += @("--icon", $icon)
}

$previousPath = $env:PATH
try {
    # jpackage on JDK 17 resolves light.exe through PATH. Always prefer the
    # known WiX directory instead of a globally installed or stale version.
    $env:PATH = "$wixDir;$previousPath"
    Write-Host "Building MSI with WiX at $wixDir..."
    & $jpackage @arguments
    if ($LASTEXITCODE -ne 0) {
        throw "jpackage failed with exit code $LASTEXITCODE"
    }
} finally {
    $env:PATH = $previousPath
}

$msi = Get-Item $outFile -ErrorAction SilentlyContinue
if (-not $msi) {
    throw "MSI was not created: $outFile"
}
Write-Host ""
Write-Host "Ready: $($msi.FullName) ($([Math]::Round($msi.Length / 1MB, 1)) MB)"
