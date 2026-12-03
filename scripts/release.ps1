#Requires -Version 5.1
<#
.SYNOPSIS
    Builds and packages all Gen5WLauncher + Gen5W Studio release artifacts into dist/.
    Automatically removes older version zips and temporary publish directories so dist/
    always contains only the current, up-to-date artifacts.
#>
param(
    [switch]$SkipAndroid,
    [switch]$SkipWindowsStudio,
    [switch]$SkipMacStudio
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

Add-Type -AssemblyName System.IO.Compression.FileSystem

$Root = Split-Path -Parent $PSScriptRoot
$DistDir = Join-Path $Root "dist"
$StageDir = Join-Path $Root "build\release-stage"

# Read authoritative version from scripts/build.ps1
$BuildPs1 = [System.IO.File]::ReadAllText((Join-Path $PSScriptRoot "build.ps1"), [System.Text.Encoding]::UTF8)
if ($BuildPs1 -notmatch '\$Version\s*=\s*"([^"]+)"') {
    throw "Could not determine `$Version from scripts/build.ps1"
}
$Version = $Matches[1]

# 1. Build Android APK + HomeSwitcher + NEMESIS zips (also syncs NEMESIS zip into Studio Assets)
if (-not $SkipAndroid) {
    Write-Host "`n=== [1/3] Building Android Launcher & NEMESIS Packages (v$Version) ===" -ForegroundColor Cyan
    & (Join-Path $PSScriptRoot "build.ps1")
    if ($LASTEXITCODE -ne 0) { throw "scripts/build.ps1 failed with exit code $LASTEXITCODE" }
}

New-Item -ItemType Directory -Force -Path $DistDir | Out-Null
if (Test-Path $StageDir) { Remove-Item -Recurse -Force $StageDir }
if (Test-Path (Join-Path $Root "studio\dist")) { Remove-Item -Recurse -Force (Join-Path $Root "studio\dist") }

# 2. Publish Windows Studio (win-x64 self-contained) -> dist/Gen5WStudio-v<version>-win-x64.zip
if (-not $SkipWindowsStudio) {
    Write-Host "`n=== [2/3] Publishing Gen5W Studio (Windows x64, v$Version) ===" -ForegroundColor Cyan
    $WinStage = Join-Path $StageDir "win-x64"
    New-Item -ItemType Directory -Force -Path $WinStage | Out-Null

    & dotnet publish (Join-Path $Root "studio\Gen5WStudio\Gen5WStudio.csproj") `
        -c Release -r win-x64 --self-contained true `
        -p:RestoreSources="https://api.nuget.org/v3/index.json" `
        -p:PublishSingleFile=false `
        -p:IncludeNativeLibrariesForSelfExtract=true `
        -o $WinStage
    if ($LASTEXITCODE -ne 0) { throw "Windows Studio publish failed" }

    # Verify self-test on published binary
    & (Join-Path $WinStage "Gen5WStudio.exe") --self-test
    if ($LASTEXITCODE -ne 0) { throw "Windows Studio --self-test failed" }

    Get-ChildItem $DistDir -Filter "Gen5WStudio-*-win-x64.zip" -ErrorAction SilentlyContinue | Remove-Item -Force
    $WinZip = Join-Path $DistDir "Gen5WStudio-v$Version-win-x64.zip"
    [System.IO.Compression.ZipFile]::CreateFromDirectory($WinStage, $WinZip, [System.IO.Compression.CompressionLevel]::Optimal, $false)
    Write-Host "ok  Packaged $WinZip"
}

# 3. Publish macOS Studio (osx-arm64 self-contained) -> dist/Gen5WStudio-v<version>-macos-arm64.zip
if (-not $SkipMacStudio) {
    Write-Host "`n=== [3/3] Publishing Gen5W Studio (macOS arm64, v$Version) ===" -ForegroundColor Cyan
    $MacStage = Join-Path $StageDir "macos-arm64"
    $AppBundle = Join-Path $MacStage "Gen5W Studio.app"
    $MacOsDir = Join-Path $AppBundle "Contents\MacOS"
    New-Item -ItemType Directory -Force -Path $MacOsDir | Out-Null

    & dotnet publish (Join-Path $Root "studio\Gen5WStudio.Mac\Gen5WStudio.Mac.csproj") `
        -c Release -r osx-arm64 --self-contained true `
        -p:RestoreSources="https://api.nuget.org/v3/index.json" `
        -o $MacOsDir
    if ($LASTEXITCODE -ne 0) { throw "macOS Studio publish failed" }

    $InfoPlist = @"
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleName</key><string>Gen5W Studio</string>
  <key>CFBundleDisplayName</key><string>Gen5W Studio</string>
  <key>CFBundleIdentifier</key><string>com.gen5w.studio</string>
  <key>CFBundleVersion</key><string>$Version</string>
  <key>CFBundleShortVersionString</key><string>$Version</string>
  <key>CFBundleExecutable</key><string>Gen5WStudio</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>LSMinimumSystemVersion</key><string>12.0</string>
  <key>NSHighResolutionCapable</key><true/>
</dict>
</plist>
"@
    [System.IO.File]::WriteAllText((Join-Path $AppBundle "Contents\Info.plist"), $InfoPlist.Replace("`r`n", "`n"), (New-Object System.Text.UTF8Encoding($false)))

    Get-ChildItem $DistDir -Filter "Gen5WStudio-*-macos-arm64.zip" -ErrorAction SilentlyContinue | Remove-Item -Force
    $MacZip = Join-Path $DistDir "Gen5WStudio-v$Version-macos-arm64.zip"
    [System.IO.Compression.ZipFile]::CreateFromDirectory($MacStage, $MacZip, [System.IO.Compression.CompressionLevel]::Optimal, $false)
    Write-Host "ok  Packaged $MacZip"
}

# Remove temporary staging so only dist/ holds release files
if (Test-Path $StageDir) { Remove-Item -Recurse -Force $StageDir }

Write-Host "`n=== RELEASE READY: dist/ ===" -ForegroundColor Green
Get-ChildItem $DistDir | Sort-Object Name | Format-Table Name, @{Label="SizeMB";Expression={[math]::Round($_.Length/1MB, 2)}}, LastWriteTime
