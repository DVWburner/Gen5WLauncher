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

function Resolve-ModernD8Jar([string[]]$BuildToolsRoots) {
    $candidates = @()
    foreach ($root in $BuildToolsRoots) {
        if (-not $root -or -not (Test-Path $root)) { continue }
        foreach ($dir in (Get-ChildItem -Path $root -Directory -ErrorAction SilentlyContinue)) {
            if ($dir.Name -match '^(\d+)\.(\d+)\.(\d+)$') {
                $ver = [version]$dir.Name
                # build-tools 28.0.3 ships D8 v1.0.35 which has an upstream FileWriter.writeSignature bug
                # (hashes dex[32 : len-52] via `endOfFile - 84` instead of `endOfFile - 32`).
                # Require build-tools >= 29.0.0 for D8.
                if ($ver.Major -ge 29) {
                    $d8 = Join-Path $dir.FullName "lib\d8.jar"
                    if (Test-Path $d8) {
                        $candidates += [pscustomobject]@{
                            Version = $ver
                            Name    = $dir.Name
                            JarPath = (Resolve-Path $d8).Path
                        }
                    }
                }
            }
        }
    }
    if ($candidates.Count -eq 0) { return $null }
    return ($candidates | Sort-Object Version -Descending | Select-Object -First 1)
}

function Assert-ValidDex035Jar([string]$JarPath) {
    if (-not ([System.Management.Automation.PSTypeName]'Gen5WDexAdler32').Type) {
        Add-Type -TypeDefinition @"
public static class Gen5WDexAdler32 {
    public static uint Compute(byte[] data, int offset, int length) {
        const uint MOD_ADLER = 65521;
        uint a = 1;
        uint b = 0;
        int end = offset + length;
        for (int i = offset; i < end; i++) {
            a = (a + data[i]) % MOD_ADLER;
            b = (b + a) % MOD_ADLER;
        }
        return (b << 16) | a;
    }
}
"@
    }

    $dexBytes = $null
    $dexZip = [System.IO.Compression.ZipFile]::OpenRead($JarPath)
    try {
        if ($dexZip.Entries.Count -ne 1 -or $dexZip.Entries[0].FullName -ne "classes.dex") {
            $names = ($dexZip.Entries | ForEach-Object { $_.FullName }) -join ", "
            throw "ice-probe.jar must contain only 'classes.dex'; found: $names"
        }
        $es = $dexZip.Entries[0].Open()
        $ms = New-Object System.IO.MemoryStream
        try {
            $es.CopyTo($ms)
            $dexBytes = $ms.ToArray()
        } finally {
            $ms.Dispose()
            $es.Dispose()
        }
    } finally {
        $dexZip.Dispose()
    }

    if ($dexBytes.Length -lt 112) {
        throw "DEX header truncated ($($dexBytes.Length) bytes)"
    }
    $expectedMagic = [byte[]](0x64, 0x65, 0x78, 0x0A, 0x30, 0x33, 0x35, 0x00)
    for ($i = 0; $i -lt 8; $i++) {
        if ($dexBytes[$i] -ne $expectedMagic[$i]) {
            throw "DEX magic is not 'dex\n035\0'"
        }
    }

    $storedAdler = [System.BitConverter]::ToUInt32($dexBytes, 8)
    $calcAdler = [Gen5WDexAdler32]::Compute($dexBytes, 12, $dexBytes.Length - 12)
    if ($storedAdler -ne $calcAdler) {
        throw ("DEX Adler-32 mismatch: stored=0x{0:x8} computed=0x{1:x8}" -f $storedAdler, $calcAdler)
    }

    $declaredSize = [System.BitConverter]::ToUInt32($dexBytes, 32)
    $headerSize = [System.BitConverter]::ToUInt32($dexBytes, 36)
    $endianTag = [System.BitConverter]::ToUInt32($dexBytes, 40)
    if ($declaredSize -ne [uint32]$dexBytes.Length) {
        throw "DEX declared file_size ($declaredSize) != actual length ($($dexBytes.Length))"
    }
    if ($headerSize -ne 112) {
        throw "DEX header_size ($headerSize) != 112"
    }
    if ($endianTag -ne [uint32]0x12345678) {
        throw ("DEX endian_tag (0x{0:x8}) != 0x12345678" -f $endianTag)
    }

    $sha1 = [System.Security.Cryptography.SHA1]::Create()
    try {
        $calcShaBytes = $sha1.ComputeHash($dexBytes, 32, $dexBytes.Length - 32)
    } finally {
        $sha1.Dispose()
    }
    $storedShaHex = ([System.BitConverter]::ToString($dexBytes, 12, 20) -replace '-', '').ToLowerInvariant()
    $calcShaHex = ([System.BitConverter]::ToString($calcShaBytes) -replace '-', '').ToLowerInvariant()
    if ($storedShaHex -ne $calcShaHex) {
        throw "DEX header SHA-1 mismatch: stored=$storedShaHex computed=$calcShaHex"
    }

    Write-Output ("DEX OK: dex\n035\0 size=$($dexBytes.Length) adler32=0x{0:x8} sha1=$calcShaHex" -f $calcAdler)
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
    (Join-Path $SiblingThemerTools "android-sdk\platforms\android-28\android.jar"),
    $(if ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA "Android\Sdk\platforms\android-28\android.jar" } else { $null })
) "android.jar"

$BuildToolsRoots = @(
    $(if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME "build-tools" } else { $null }),
    (Join-Path $RepoRoot ".build-tools\android-sdk\build-tools"),
    (Join-Path $SiblingThemerTools "android-sdk\build-tools"),
    $(if ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA "Android\Sdk\build-tools" } else { $null })
)
$ModernD8 = Resolve-ModernD8Jar $BuildToolsRoots
$DxJar = $null
if ($null -eq $ModernD8) {
    $Bt28 = Resolve-ExistingPath @(
        $(if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME "build-tools\28.0.3" } else { $null }),
        (Join-Path $RepoRoot ".build-tools\android-sdk\build-tools\28.0.3"),
        (Join-Path $SiblingThemerTools "android-sdk\build-tools\28.0.3")
    ) "build-tools >= 29 (d8.jar) or 28.0.3 (dx.jar)"
    $DxJar = Join-Path $Bt28 "lib\dx.jar"
    if (-not (Test-Path $DxJar)) { throw "Could not locate dx.jar in $Bt28" }
}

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
if ($null -ne $ModernD8) {
    Write-Output "Dexing with D8 from build-tools $($ModernD8.Name) ($($ModernD8.JarPath))"
    & $Java -Xmx512M -cp $ModernD8.JarPath com.android.tools.r8.D8 --release --min-api 19 --lib $AndroidJar --output $OutDexJar $InputJar
    if ($LASTEXITCODE -ne 0) { throw "d8 failed with exit code $LASTEXITCODE" }
} else {
    Write-Output "Dexing with DX fallback from build-tools 28.0.3 ($DxJar; skipping buggy D8 v1.0.35)"
    $RawDex = Join-Path $WorkDir "classes.dex"
    & $Java -Xmx512M -jar $DxJar --dex --min-sdk-version=19 "--output=$RawDex" $InputJar
    if ($LASTEXITCODE -ne 0) { throw "dx failed with exit code $LASTEXITCODE" }
    $jfs = [System.IO.File]::Open($OutDexJar, [System.IO.FileMode]::Create)
    $jzip = New-Object System.IO.Compression.ZipArchive($jfs, [System.IO.Compression.ZipArchiveMode]::Create)
    try {
        $je = $jzip.CreateEntry("classes.dex", [System.IO.Compression.CompressionLevel]::Optimal)
        $je.ExternalAttributes = (0x81A4 -shl 16)
        $jes = $je.Open()
        $jis = [System.IO.File]::OpenRead($RawDex)
        try { $jis.CopyTo($jes) } finally { $jis.Dispose(); $jes.Dispose() }
    } finally {
        $jzip.Dispose()
        $jfs.Dispose()
    }
}

Write-Utf8Lf (Join-Path $StageDir "NEMESIS.data") ([System.IO.File]::ReadAllText($NemesisDataSrc, [System.Text.Encoding]::UTF8))
Write-Utf8Lf (Join-Path $StageDir "NEMESIS.sh") ([System.IO.File]::ReadAllText($NemesisShSrc, [System.Text.Encoding]::UTF8))
Write-Utf8Lf (Join-Path $StageDir "README.txt") ([System.IO.File]::ReadAllText($ReadmeSrc, [System.Text.Encoding]::UTF8))

Assert-NoCrBytes (Join-Path $StageDir "NEMESIS.data")
Assert-NoCrBytes (Join-Path $StageDir "README.txt")
Assert-KitKatShellCompatible (Join-Path $StageDir "NEMESIS.sh")

# Verify classes.dex exists as the sole member of ice-probe.jar and passes all DEX 035 header checks
Assert-ValidDex035Jar $OutDexJar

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
        if ($e.FullName -eq "NEMESIS.data" -or $e.FullName -eq "NEMESIS.sh" -or $e.FullName -eq "README.txt") {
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
