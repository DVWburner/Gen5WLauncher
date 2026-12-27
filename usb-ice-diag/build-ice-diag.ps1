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

function Assert-NoCrBytes([string]$FilePath) {
    $bytes = [System.IO.File]::ReadAllBytes($FilePath)
    if ($bytes -contains 13) { throw "CRLF (0x0D) byte found in $FilePath" }
}

function Assert-KitKatShellCompatible([string]$Sp) {
    $forbiddenCmds = @(
        "awk", "sed", "head", "tail", "tr", "cut", "sort", "uniq", "wc", "find", "xargs",
        "md5sum", "sha1sum", "sha256sum", "killall", "pkill", "stat", "dirname", "basename",
        "seq", "expr", "tee", "busybox", "timeout"
    )
    Assert-NoCrBytes $Sp
    $raw = [System.IO.File]::ReadAllText($Sp, [System.Text.Encoding]::UTF8)
    $lines = $raw -split "`n"
    if ($lines.Count -eq 0 -or $lines[0] -ne "#!/system/bin/sh") {
        throw "Shell script must start with '#!/system/bin/sh': $Sp"
    }
    for ($i = 0; $i -lt $lines.Count; $i++) {
        $line = $lines[$i]
        if ($line -match '^\s*#') { continue }
        $code = $line -replace '(?<!["''$])\s#.*$', ''
        if ($code -match '\[\[' -or $code -match '\]\]') {
            throw "Bashism '[['/']]' found in ${Sp}:$($i+1): $line"
        }
        if ($code -match '(?:^|[;\s])local\s+') {
            throw "Avoid 'local' in KitKat mksh script in ${Sp}:$($i+1): $line"
        }
        foreach ($cmd in $forbiddenCmds) {
            $escaped = [regex]::Escape($cmd)
            if ($code -match "(?:^|[|;&\s(])$escaped(?:\s|`$|[|;&)])") {
                throw "Forbidden external command '$cmd' (missing on Gen5W KitKat) in ${Sp}:$($i+1): $line"
            }
        }
    }
}

function Assert-NoHmgApiRefs([string[]]$Paths) {
    foreach ($p in $Paths) {
        $text = [System.IO.File]::ReadAllText($p, [System.Text.Encoding]::UTF8)
        if ($text -match 'hmgapi\.(client|engine)') {
            throw "Forbidden hmgapi.(client|engine) reference found in $p"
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

$SrcFile = Join-Path $DiagRoot "java\com\gen5w\diag\IceProbeMain.java"
$NemesisDataSrc = Join-Path $DiagRoot "NEMESIS.data"
$NemesisShSrc = Join-Path $DiagRoot "NEMESIS.sh"
$ReadmeSrc = Join-Path $DiagRoot "README.txt"

Assert-NoHmgApiRefs @($SrcFile, $NemesisDataSrc, $NemesisShSrc, $ReadmeSrc)

$WorkDir = Join-Path $RepoRoot "build\ice-diag"
$ClassesDir = Join-Path $WorkDir "classes"
$StageDir = Join-Path $WorkDir "stage"
if (Test-Path $WorkDir) { Remove-Item -Recurse -Force $WorkDir }
New-Item -ItemType Directory -Force -Path $ClassesDir, $StageDir | Out-Null

& $Javac --release 8 -encoding UTF-8 -Xlint:-options -nowarn -cp $AndroidJar -d $ClassesDir $SrcFile
if ($LASTEXITCODE -ne 0) { throw "javac failed with exit code $LASTEXITCODE" }

# Run host JVM self-test on the compiled classes before packaging
& $Java -cp "$ClassesDir;$AndroidJar" com.gen5w.diag.IceProbeMain --selftest
if ($LASTEXITCODE -ne 0) { throw "IceProbeMain --selftest failed with exit code $LASTEXITCODE" }

$InputJar = Join-Path $WorkDir "ice-probe-jvm.jar"
& $Jar cf $InputJar -C $ClassesDir .
if ($LASTEXITCODE -ne 0) { throw "jar failed with exit code $LASTEXITCODE" }

$OutDexJar = Join-Path $StageDir "ice-probe.jar"
& $Java -Xmx512M -jar $D8Jar --release --min-api 19 --lib $AndroidJar --output $OutDexJar $InputJar
if ($LASTEXITCODE -ne 0) { throw "d8 failed with exit code $LASTEXITCODE" }

Write-Utf8Lf (Join-Path $StageDir "NEMESIS.data") ([System.IO.File]::ReadAllText($NemesisDataSrc, [System.Text.Encoding]::UTF8))
Write-Utf8Lf (Join-Path $StageDir "NEMESIS.sh") ([System.IO.File]::ReadAllText($NemesisShSrc, [System.Text.Encoding]::UTF8))
Write-Utf8Lf (Join-Path $StageDir "README.txt") ([System.IO.File]::ReadAllText($ReadmeSrc, [System.Text.Encoding]::UTF8))

Assert-NoCrBytes (Join-Path $StageDir "NEMESIS.data")
Assert-KitKatShellCompatible (Join-Path $StageDir "NEMESIS.sh")

# Verify classes.dex exists inside ice-probe.jar
$dexZip = [System.IO.Compression.ZipFile]::OpenRead($OutDexJar)
try {
    if ($null -eq $dexZip.GetEntry("classes.dex")) {
        throw "classes.dex missing inside ice-probe.jar"
    }
} finally {
    $dexZip.Dispose()
}

$DistDir = Join-Path $RepoRoot "dist"
New-Item -ItemType Directory -Force -Path $DistDir | Out-Null
$OutZip = Join-Path $DistDir "Gen5W-ICE-Engine-Diagnostic-USB.zip"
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

# Verify ZIP structure (forward slashes, expected entries, 0 CR bytes in NEMESIS.data and NEMESIS.sh)
$verifyZip = [System.IO.Compression.ZipFile]::OpenRead($OutZip)
try {
    $entryNames = @()
    foreach ($e in $verifyZip.Entries) {
        if ($e.FullName.Contains('\')) { throw "Backslash found in ZIP entry: $($e.FullName)" }
        $entryNames += $e.FullName
        if ($e.FullName -eq "NEMESIS.data" -or $e.FullName -eq "NEMESIS.sh") {
            $s = $e.Open()
            $ms = New-Object System.IO.MemoryStream
            try {
                $s.CopyTo($ms)
                $b = $ms.ToArray()
                if ($b -contains 13) { throw "CR byte (0x0D) found in ZIP entry $($e.FullName)" }
            } finally {
                $ms.Dispose()
                $s.Dispose()
            }
        }
    }
    Write-Output ("ZIP entries: " + ($entryNames -join ", "))
} finally {
    $verifyZip.Dispose()
}

Write-Output "OK  Built $OutZip ($((Get-Item $OutZip).Length) bytes)"
