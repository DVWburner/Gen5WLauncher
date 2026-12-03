#Requires -Version 5.1
Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$DiagRoot = $PSScriptRoot
$RepoRoot = Split-Path -Parent $DiagRoot
$WorkspaceParent = Split-Path -Parent $RepoRoot
$SiblingThemerTools = Join-Path $WorkspaceParent "Gen5WThemer\.build-tools"

function Resolve-ExistingPath([string[]]$Candidates, [string]$Label) {
    foreach ($c in $Candidates) {
        if ($c -and (Test-Path $c)) { return (Resolve-Path $c).Path }
    }
    throw "Could not locate $Label."
}

function Write-Utf8Lf([string]$Path, [string]$Content) {
    $parent = Split-Path -Parent $Path
    if ($parent -and !(Test-Path $parent)) { New-Item -ItemType Directory -Force -Path $parent | Out-Null }
    $normalized = $Content -replace "`r`n", "`n" -replace "`r", "`n"
    [System.IO.File]::WriteAllText($Path, $normalized, (New-Object System.Text.UTF8Encoding($false)))
}

function Assert-KitKatShellCompatible([string]$Sp) {
    $forbiddenCmds = @(
        "awk", "sed", "head", "tail", "tr", "cut", "sort", "uniq", "wc", "find", "xargs",
        "md5sum", "sha1sum", "sha256sum", "killall", "pkill", "stat", "dirname", "basename",
        "seq", "expr", "tee", "busybox"
    )
    $bytes = [System.IO.File]::ReadAllBytes($Sp)
    if ($bytes -contains 13) { throw "CRLF (0x0D) byte found in shell script: $Sp" }
    $raw = [System.Text.Encoding]::UTF8.GetString($bytes)
    $lines = $raw -split "`n"
    if ($lines.Count -eq 0 -or $lines[0] -ne "#!/system/bin/sh") {
        throw "Shell script must start with '#!/system/bin/sh': $Sp"
    }
    for ($i = 0; $i -lt $lines.Count; $i++) {
        $line = $lines[$i]
        if ($line -match '^\s*#') { continue }
        $code = $line -replace '(?<!["''$])\s#.*$', ''
        foreach ($cmd in $forbiddenCmds) {
            $escaped = [regex]::Escape($cmd)
            if ($code -match "(?:^|[|;&\s(])$escaped(?:\s|`$|[|;&)])") {
                throw "Forbidden external command '$cmd' (missing on Gen5W KitKat) in ${Sp}:$($i+1): $line"
            }
        }
    }
}

$JdkBin = Resolve-ExistingPath @(
    $(if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin" } else { $null }),
    (Join-Path $RepoRoot ".build-tools\jdk\jdk-11.0.21+9\bin"),
    (Join-Path $SiblingThemerTools "jdk\jdk-11.0.21+9\bin")
) "JDK bin"

$Javac = Join-Path $JdkBin "javac.exe"
$Jar = Join-Path $JdkBin "jar.exe"
$Java = Join-Path $JdkBin "java.exe"

$AndroidJar = Resolve-ExistingPath @(
    $(if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME "platforms\android-28\android.jar" } else { $null }),
    (Join-Path $RepoRoot ".build-tools\android-sdk\platforms\android-28\android.jar"),
    (Join-Path $SiblingThemerTools "android-sdk\platforms\android-28\android.jar")
) "android.jar"

$Bt = Resolve-ExistingPath @(
    $(if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME "build-tools\28.0.3" } else { $null }),
    (Join-Path $RepoRoot ".build-tools\android-sdk\build-tools\28.0.3"),
    (Join-Path $SiblingThemerTools "android-sdk\build-tools\28.0.3")
) "build-tools 28.0.3"
$D8Jar = Join-Path $Bt "lib\d8.jar"

$WorkDir = Join-Path $RepoRoot "build\sensor-diag"
$ClassesDir = Join-Path $WorkDir "classes"
$StageDir = Join-Path $WorkDir "stage"
if (Test-Path $WorkDir) { Remove-Item -Recurse -Force $WorkDir }
New-Item -ItemType Directory -Force -Path $ClassesDir, $StageDir | Out-Null

$SrcFile = Join-Path $DiagRoot "java\com\gen5w\diag\SensorDiag.java"
& $Javac --release 8 -encoding UTF-8 -Xlint:-options -nowarn -cp $AndroidJar -d $ClassesDir $SrcFile
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

$InputJar = Join-Path $WorkDir "sensor-diag-jvm.jar"
& $Jar cf $InputJar -C $ClassesDir .
if ($LASTEXITCODE -ne 0) { throw "jar failed" }

$OutDexJar = Join-Path $StageDir "sensor-diag.jar"
& $Java -Xmx512M -jar $D8Jar --release --min-api 19 --lib $AndroidJar --output $OutDexJar $InputJar
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Utf8Lf (Join-Path $StageDir "NEMESIS.data") ([System.IO.File]::ReadAllText((Join-Path $DiagRoot "NEMESIS.data"), [System.Text.Encoding]::UTF8))
Write-Utf8Lf (Join-Path $StageDir "NEMESIS.sh") ([System.IO.File]::ReadAllText((Join-Path $DiagRoot "NEMESIS.sh"), [System.Text.Encoding]::UTF8))
Write-Utf8Lf (Join-Path $StageDir "README.txt") ([System.IO.File]::ReadAllText((Join-Path $DiagRoot "README.txt"), [System.Text.Encoding]::UTF8))

Assert-KitKatShellCompatible (Join-Path $StageDir "NEMESIS.sh")

# Verify classes.dex exists inside sensor-diag.jar
$dexZip = [System.IO.Compression.ZipFile]::OpenRead($OutDexJar)
try {
    if ($null -eq $dexZip.GetEntry("classes.dex")) {
        throw "classes.dex missing inside sensor-diag.jar"
    }
} finally {
    $dexZip.Dispose()
}

$DistDir = Join-Path $RepoRoot "dist"
New-Item -ItemType Directory -Force -Path $DistDir | Out-Null
$OutZip = Join-Path $DistDir "Gen5W-Sensor-Diagnostic-USB.zip"
if (Test-Path $OutZip) { Remove-Item -Force $OutZip }

$stageFull = (Resolve-Path $StageDir).Path.TrimEnd('\', '/')
$fs = [System.IO.File]::Open($OutZip, [System.IO.FileMode]::Create)
$zip = New-Object System.IO.Compression.ZipArchive($fs, [System.IO.Compression.ZipArchiveMode]::Create)
try {
    $files = Get-ChildItem -Path $stageFull -Recurse -File | Sort-Object FullName
    foreach ($f in $files) {
        $rel = $f.FullName.Substring($stageFull.Length + 1).Replace('\', '/')
        $entry = $zip.CreateEntry($rel, [System.IO.Compression.CompressionLevel]::Optimal)
        if ($rel.EndsWith(".sh")) {
            $entry.ExternalAttributes = (0x81ED -shl 16)
        } else {
            $entry.ExternalAttributes = (0x81A4 -shl 16)
        }
        $es = $entry.Open()
        $is = [System.IO.File]::OpenRead($f.FullName)
        try { $is.CopyTo($es) } finally { $is.Dispose(); $es.Dispose() }
    }
} finally {
    $zip.Dispose()
    $fs.Dispose()
}

Write-Output "OK  Built $OutZip ($((Get-Item $OutZip).Length) bytes)"
