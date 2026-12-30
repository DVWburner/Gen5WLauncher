#Requires -Version 5.1
param(
    [string]$NdkPath = "",
    [string]$OemDumpDir = "",
    [string]$NemesisRepo = "",
    [switch]$SkipLivePatch
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
Add-Type -AssemblyName System.Drawing

$Root = Split-Path -Parent $PSScriptRoot
$Version = "0.6.9"
$ArtifactPrefix = "gen5w-launcher"
$NemesisPkgId = "gen5w.launcher"
if ($Version -notmatch '^\d+(\.\d+)+$') {
    throw "NEMESIS package-version must be pure dotted numeric (e.g. 0.6.5), got '$Version'"
}
# 4-part dotted version (e.g. 0.6.5.2) is a NEMESIS-compatible test/hotfix build (does not require Studio version bump)
$IsPrereleaseTestBuild = (($Version -split '\.').Count -gt 3)

# Cross-check version consistency across AndroidManifest.xml, HomeSwitcher.java (and Studio for release builds)
$ManifestRaw = [System.IO.File]::ReadAllText((Join-Path $Root "app\AndroidManifest.xml"), [System.Text.Encoding]::UTF8)
if ($ManifestRaw -notmatch 'android:versionName="([^"]+)"' -or $Matches[1] -ne $Version) {
    throw "Version mismatch: app/AndroidManifest.xml versionName != '$Version'"
}
if ($ManifestRaw -notmatch 'android:versionCode="(\d+)"') {
    throw "Missing android:versionCode in app/AndroidManifest.xml"
}
$ManifestVersionCode = [int]$Matches[1]
$HomeSwitcherRaw = [System.IO.File]::ReadAllText((Join-Path $Root "svc\java\com\gen5w\launcher\svc\HomeSwitcher.java"), [System.Text.Encoding]::UTF8)
if ($HomeSwitcherRaw -notmatch 'EXPECTED_APP_VERSION_CODE\s*=\s*(\d+)\s*;' -or ([int]$Matches[1]) -ne $ManifestVersionCode) {
    throw "VersionCode mismatch: HomeSwitcher.EXPECTED_APP_VERSION_CODE != AndroidManifest.xml versionCode ($ManifestVersionCode)"
}

if (-not $IsPrereleaseTestBuild) {
    $CsprojRaw = [System.IO.File]::ReadAllText((Join-Path $Root "studio\Gen5WStudio\Gen5WStudio.csproj"), [System.Text.Encoding]::UTF8)
    if ($CsprojRaw -notmatch '<Version>([^<]+)</Version>' -or $Matches[1].Trim() -ne $Version) {
        throw "Version mismatch: studio/Gen5WStudio/Gen5WStudio.csproj <Version> != '$Version'"
    }
    $MacCsprojRaw = [System.IO.File]::ReadAllText((Join-Path $Root "studio\Gen5WStudio.Mac\Gen5WStudio.Mac.csproj"), [System.Text.Encoding]::UTF8)
    if ($MacCsprojRaw -notmatch '<Version>([^<]+)</Version>' -or $Matches[1].Trim() -ne $Version) {
        throw "Version mismatch: studio/Gen5WStudio.Mac/Gen5WStudio.Mac.csproj <Version> != '$Version'"
    }
    $PresetCatRaw = [System.IO.File]::ReadAllText((Join-Path $Root "studio\Gen5WStudio\Services\PresetCatalog.cs"), [System.Text.Encoding]::UTF8)
    if ($PresetCatRaw -notmatch 'StudioVersion\s*=\s*"([^"]+)"' -or $Matches[1] -ne $Version) {
        throw "Version mismatch: studio/Gen5WStudio/Services/PresetCatalog.cs StudioVersion != '$Version'"
    }
}

# Enforce zero compile-time or runtime HMG-API dependency across all Java sources
$BadHmgRefs = Get-ChildItem -Path @(
    (Join-Path $Root "app\java"),
    (Join-Path $Root "svc\java"),
    (Join-Path $Root "shared\java"),
    (Join-Path $Root "stubs"),
    (Join-Path $Root "aamap\java"),
    (Join-Path $Root "tests"),
    (Join-Path $Root "simulation")
) -Recurse -Filter "*.java" | Select-String -Pattern '\bhmgapi\.(client|engine)\b'
if ($BadHmgRefs) {
    $badList = ($BadHmgRefs | ForEach-Object { "$($_.Path):$($_.LineNumber): $($_.Line.Trim())" }) -join "`n  "
    throw "Forbidden HMG-API reference(s) found in Java sources:`n  $badList"
}

function Resolve-ExistingPath([string[]]$Candidates, [string]$Label, [switch]$Optional) {
    foreach ($c in $Candidates) {
        if ($c -and (Test-Path $c)) {
            return (Resolve-Path $c).Path
        }
    }
    if ($Optional) { return $null }
    throw "Could not locate $Label. Checked:`n  - $($Candidates -join "`n  - ")"
}

function Resolve-NdkLlvmPrebuilt([string]$Override) {
    $candidates = @()
    foreach ($raw in @($Override, $env:ANDROID_NDK_HOME, $env:ANDROID_NDK_ROOT, "F:\Antigravity Projects\PSP Recomp\.toolchain\android\ndk")) {
        if (-not $raw) { continue }
        $candidates += (Join-Path $raw "toolchains\llvm\prebuilt\windows-x86_64")
        $candidates += $raw
    }
    if ($env:LOCALAPPDATA) {
        $sdkNdkRoot = Join-Path $env:LOCALAPPDATA "Android\Sdk\ndk"
        if (Test-Path $sdkNdkRoot) {
            foreach ($d in (Get-ChildItem $sdkNdkRoot -Directory | Sort-Object Name -Descending)) {
                $candidates += (Join-Path $d.FullName "toolchains\llvm\prebuilt\windows-x86_64")
            }
        }
    }
    foreach ($c in $candidates) {
        if ($c -and (Test-Path (Join-Path $c "bin\clang.exe")) -and (Test-Path (Join-Path $c "bin\llvm-readelf.exe"))) {
            return (Resolve-Path $c).Path
        }
    }
    throw "Could not locate Android NDK LLVM windows-x86_64 toolchain. Set ANDROID_NDK_HOME, pass -NdkPath, or pass -SkipLivePatch."
}

$WorkspaceParent = Split-Path -Parent $Root
$MainRepoTools = "F:\Antigravity Projects\Gen5WLauncher\.build-tools"
$SiblingThemerTools = Join-Path $WorkspaceParent "Gen5WThemer\.build-tools"
$MainThemerTools = "F:\Antigravity Projects\Gen5WThemer\.build-tools"

$JdkBin = Resolve-ExistingPath @(
    $(if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin" } else { $null }),
    (Join-Path $Root ".build-tools\jdk\jdk-11.0.21+9\bin"),
    (Join-Path $MainRepoTools "jdk\jdk-11.0.21+9\bin"),
    (Join-Path $SiblingThemerTools "jdk\jdk-11.0.21+9\bin"),
    (Join-Path $MainThemerTools "jdk\jdk-11.0.21+9\bin")
) "JDK bin directory"

$Jar = Join-Path $JdkBin "jar.exe"
$Javac = Join-Path $JdkBin "javac.exe"
$Java = Join-Path $JdkBin "java.exe"
$Keytool = Join-Path $JdkBin "keytool.exe"

$AndroidJar = Resolve-ExistingPath @(
    $(if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME "platforms\android-28\android.jar" } else { $null }),
    (Join-Path $Root ".build-tools\android-sdk\platforms\android-28\android.jar"),
    (Join-Path $MainRepoTools "android-sdk\platforms\android-28\android.jar"),
    (Join-Path $SiblingThemerTools "android-sdk\platforms\android-28\android.jar"),
    (Join-Path $MainThemerTools "android-sdk\platforms\android-28\android.jar"),
    $(if ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA "Android\Sdk\platforms\android-28\android.jar" } else { $null })
) "android-28 android.jar"

$Bt = Resolve-ExistingPath @(
    $(if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME "build-tools\28.0.3" } else { $null }),
    (Join-Path $Root ".build-tools\android-sdk\build-tools\28.0.3"),
    (Join-Path $MainRepoTools "android-sdk\build-tools\28.0.3"),
    (Join-Path $SiblingThemerTools "android-sdk\build-tools\28.0.3"),
    (Join-Path $MainThemerTools "android-sdk\build-tools\28.0.3")
) "Android build-tools 28.0.3"

function Resolve-ModernD8Jar([string[]]$BuildToolsRoots) {
    $candidates = @()
    foreach ($btRoot in $BuildToolsRoots) {
        if (-not $btRoot -or -not (Test-Path $btRoot)) { continue }
        foreach ($dir in (Get-ChildItem -Path $btRoot -Directory -ErrorAction SilentlyContinue)) {
            if ($dir.Name -match '^(\d+)\.(\d+)\.(\d+)$') {
                $ver = [version]$dir.Name
                # Skip build-tools 28.0.3 D8 v1.0.35 (upstream DEX header SHA-1 bug: hashes endOfFile - 84)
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

$ModernD8 = Resolve-ModernD8Jar @(
    $(if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME "build-tools" } else { $null }),
    (Join-Path $Root ".build-tools\android-sdk\build-tools"),
    (Join-Path $MainRepoTools "android-sdk\build-tools"),
    (Join-Path $SiblingThemerTools "android-sdk\build-tools"),
    (Join-Path $MainThemerTools "android-sdk\build-tools"),
    $(if ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA "Android\Sdk\build-tools" } else { $null })
)
$DxJar = Join-Path $Bt "lib\dx.jar"

$Aapt = Join-Path $Bt "aapt.exe"
$ZipAlign = Join-Path $Bt "zipalign.exe"
$ApkSignerJar = Join-Path $Bt "lib\apksigner.jar"

$FrameworkRes = Resolve-ExistingPath @(
    $env:GEN5W_FRAMEWORK_RES,
    (Join-Path $Root "oem\framework-res.apk"),
    "F:\Antigravity Projects\Gen5WLauncher\oem\framework-res.apk",
    (Join-Path $WorkspaceParent "Gen5WThemer\oem-dump\Gen5W_Theme_Dump\04_apks\framework\framework-res.apk"),
    "F:\Antigravity Projects\Gen5WThemer\oem-dump\Gen5W_Theme_Dump\04_apks\framework\framework-res.apk"
) "stock Gen5W framework-res.apk (provides android:disableSS)"

$BuildDir = Join-Path $Root "build"
$DistDir = Join-Path $Root "dist"
$KeysDir = Join-Path $Root "keys"

if (Test-Path $BuildDir) { Remove-Item -Recurse -Force $BuildDir }
New-Item -ItemType Directory -Force -Path $BuildDir, $DistDir, $KeysDir | Out-Null

# Keep dist/ clean: remove older launcher archives and any legacy split gen5w-aamap archives
Get-ChildItem $DistDir -Filter "$ArtifactPrefix-*.zip" -ErrorAction SilentlyContinue | Remove-Item -Force
Get-ChildItem $DistDir -Filter "gen5w-aamap-*.zip" -ErrorAction SilentlyContinue | Remove-Item -Force

function Invoke-DexKitKat([string]$InputJar, [string]$OutputTarget, [string]$StepName, [string[]]$ExtraLibs = @()) {
    if ($null -ne $ModernD8) {
        Write-Host "[$StepName] (D8 build-tools $($ModernD8.Name))" -ForegroundColor Cyan
        $d8Args = @("-Xmx1024M", "-cp", $ModernD8.JarPath, "com.android.tools.r8.D8", "--release", "--min-api", "19", "--lib", $AndroidJar)
        foreach ($el in $ExtraLibs) { $d8Args += @("--lib", $el) }
        $d8Args += @("--output", $OutputTarget, $InputJar)
        & $Java @d8Args
        if ($LASTEXITCODE -ne 0) { throw "$StepName failed with exit code $LASTEXITCODE" }
    } else {
        Write-Host "[$StepName] (DX fallback 28.0.3; skipping buggy D8 v1.0.35)" -ForegroundColor Cyan
        $rawDex = if ($OutputTarget.EndsWith(".jar")) { Join-Path $BuildDir "dx-tmp.dex" } else { Join-Path $OutputTarget "classes.dex" }
        & $Java -Xmx1024M -jar $DxJar --dex --min-sdk-version=19 "--output=$rawDex" $InputJar
        if ($LASTEXITCODE -ne 0) { throw "$StepName failed with exit code $LASTEXITCODE" }
        if ($OutputTarget.EndsWith(".jar")) {
            $jfs = [System.IO.File]::Open($OutputTarget, [System.IO.FileMode]::Create)
            $jzip = New-Object System.IO.Compression.ZipArchive($jfs, [System.IO.Compression.ZipArchiveMode]::Create)
            try {
                $je = $jzip.CreateEntry("classes.dex", [System.IO.Compression.CompressionLevel]::Optimal)
                $jes = $je.Open()
                $jis = [System.IO.File]::OpenRead($rawDex)
                try { $jis.CopyTo($jes) } finally { $jis.Dispose(); $jes.Dispose() }
            } finally {
                $jzip.Dispose()
                $jfs.Dispose()
            }
        }
    }
}

function Assert-ValidDex035Bytes([byte[]]$DexBytes, [string]$Label) {
    if (-not ([System.Management.Automation.PSTypeName]'Gen5WBuildDexAdler32').Type) {
        Add-Type -TypeDefinition @"
public static class Gen5WBuildDexAdler32 {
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
    if ($DexBytes.Length -lt 112) { throw "$Label DEX header truncated" }
    $expectedMagic = [byte[]](0x64, 0x65, 0x78, 0x0A, 0x30, 0x33, 0x35, 0x00)
    for ($i = 0; $i -lt 8; $i++) {
        if ($DexBytes[$i] -ne $expectedMagic[$i]) { throw "$Label DEX magic is not dex\n035\0" }
    }
    $storedAdler = [System.BitConverter]::ToUInt32($DexBytes, 8)
    $calcAdler = [Gen5WBuildDexAdler32]::Compute($DexBytes, 12, $DexBytes.Length - 12)
    if ($storedAdler -ne $calcAdler) {
        throw ("$Label DEX Adler-32 mismatch: stored=0x{0:x8} computed=0x{1:x8}" -f $storedAdler, $calcAdler)
    }
    $declaredSize = [System.BitConverter]::ToUInt32($DexBytes, 32)
    $headerSize = [System.BitConverter]::ToUInt32($DexBytes, 36)
    $endianTag = [System.BitConverter]::ToUInt32($DexBytes, 40)
    if ($declaredSize -ne [uint32]$DexBytes.Length) { throw "$Label DEX file_size mismatch" }
    if ($headerSize -ne 112) { throw "$Label DEX header_size != 112" }
    if ($endianTag -ne [uint32]0x12345678) { throw "$Label DEX endian_tag != 0x12345678" }
    $sha1 = [System.Security.Cryptography.SHA1]::Create()
    try {
        $calcShaBytes = $sha1.ComputeHash($DexBytes, 32, $DexBytes.Length - 32)
    } finally {
        $sha1.Dispose()
    }
    $storedShaHex = ([System.BitConverter]::ToString($DexBytes, 12, 20) -replace '-', '').ToLowerInvariant()
    $calcShaHex = ([System.BitConverter]::ToString($calcShaBytes) -replace '-', '').ToLowerInvariant()
    if ($storedShaHex -ne $calcShaHex) {
        throw "$Label DEX SHA-1 mismatch: stored=$storedShaHex computed=$calcShaHex"
    }
    Write-Host ("ok  $Label DEX035 verified: size=$($DexBytes.Length) adler32=0x{0:x8} sha1=$calcShaHex" -f $calcAdler)
}

function Assert-ValidDex035InArchive([string]$ArchivePath, [string]$Label) {
    $dexBytes = $null
    $za = [System.IO.Compression.ZipFile]::OpenRead($ArchivePath)
    try {
        $entry = $za.GetEntry("classes.dex")
        if ($null -eq $entry) { throw "$Label missing classes.dex" }
        $es = $entry.Open()
        $ms = New-Object System.IO.MemoryStream
        try {
            $es.CopyTo($ms)
            $dexBytes = $ms.ToArray()
        } finally {
            $ms.Dispose()
            $es.Dispose()
        }
    } finally {
        $za.Dispose()
    }
    Assert-ValidDex035Bytes $dexBytes $Label
}

function Assert-NoClassDefsInDexArchive([string]$ArchivePath, [string]$ForbiddenPrefix, [string]$Label) {
    $dexBytes = $null
    $za = [System.IO.Compression.ZipFile]::OpenRead($ArchivePath)
    try {
        $entry = $za.GetEntry("classes.dex")
        if ($null -eq $entry) { throw "$Label missing classes.dex" }
        $es = $entry.Open()
        $ms = New-Object System.IO.MemoryStream
        try {
            $es.CopyTo($ms)
            $dexBytes = $ms.ToArray()
        } finally {
            $ms.Dispose()
            $es.Dispose()
        }
    } finally {
        $za.Dispose()
    }
    $stringIdsOff = [System.BitConverter]::ToInt32($dexBytes, 60)
    $typeIdsOff = [System.BitConverter]::ToInt32($dexBytes, 68)
    $classDefsSize = [System.BitConverter]::ToInt32($dexBytes, 96)
    $classDefsOff = [System.BitConverter]::ToInt32($dexBytes, 100)
    if ($classDefsSize -le 0) { throw "$Label classes.dex has 0 class_defs" }
    $leaked = @()
    for ($i = 0; $i -lt $classDefsSize; $i++) {
        $classIdx = [System.BitConverter]::ToInt32($dexBytes, $classDefsOff + ($i * 32))
        $descIdx = [System.BitConverter]::ToInt32($dexBytes, $typeIdsOff + ($classIdx * 4))
        $strDataOff = [System.BitConverter]::ToInt32($dexBytes, $stringIdsOff + ($descIdx * 4))
        $p = $strDataOff
        while (($dexBytes[$p] -band 0x80) -ne 0) { $p++ }
        $p++
        $start = $p
        while ($p -lt $dexBytes.Length -and $dexBytes[$p] -ne 0) { $p++ }
        $desc = [System.Text.Encoding]::UTF8.GetString($dexBytes, $start, $p - $start)
        if ($desc.StartsWith($ForbiddenPrefix)) {
            $leaked += $desc
        }
    }
    if ($leaked.Count -gt 0) {
        throw "Forbidden compile-only stub class(es) leaked into $Label classes.dex: $($leaked -join ', ')"
    }
    Write-Host "ok  $Label classes.dex verified: 0 '$ForbiddenPrefix' class_defs ($classDefsSize total classes)"
}

function Assert-ValidNemesisStoreIcon([string]$IconPath) {
    if (!(Test-Path $IconPath)) { throw "NEMESIS Store icon missing: $IconPath" }
    $bytes = [System.IO.File]::ReadAllBytes($IconPath)
    if ($bytes.Length -lt 32 -or $bytes.Length -gt 262144) {
        throw "NEMESIS Store icon invalid size: $($bytes.Length) bytes (must be 32..262144)"
    }
    $pngSig = [byte[]](0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    for ($i = 0; $i -lt 8; $i++) {
        if ($bytes[$i] -ne $pngSig[$i]) { throw "NEMESIS Store icon is not a valid PNG: $IconPath" }
    }
    $bmp = [System.Drawing.Bitmap]::FromFile($IconPath)
    try {
        $w = $bmp.Width
        $h = $bmp.Height
        if ($w -ne $h -or $w -lt 162) {
            throw "NEMESIS Store icon must be square >= 162x162px (got ${w}x${h})"
        }
        # Match NEMESIS Manager Icons.fills() probe so icon renders cleanly without double-plating
        $x6 = [int][Math]::Floor($w * 6 / 100)
        $y6 = [int][Math]::Floor($h * 6 / 100)
        $probes = @(
            $bmp.GetPixel($x6, [int]($h / 2)).A,
            $bmp.GetPixel($w - 1 - $x6, [int]($h / 2)).A,
            $bmp.GetPixel([int]($w / 2), $y6).A,
            $bmp.GetPixel([int]($w / 2), $h - 1 - $y6).A
        )
        foreach ($a in $probes) {
            if ($a -le 200) {
                throw "NEMESIS Store icon failed Icons.fills() opacity check (alpha=$a <= 200)"
            }
        }
        Write-Host "ok  NEMESIS Store icon verified: $(Split-Path -Leaf $IconPath) (${w}x${h} PNG, $($bytes.Length) bytes <= 256 KiB, Icons.fills() opaque)"
    } finally {
        $bmp.Dispose()
    }
}

function Invoke-Checked([string]$Exe, [string[]]$ArgList, [string]$StepName) {
    Write-Host "[$StepName]" -ForegroundColor Cyan
    & $Exe @ArgList
    if ($LASTEXITCODE -ne 0) {
        throw "$StepName failed with exit code $LASTEXITCODE"
    }
}

function Write-Utf8Lf([string]$Path, [string]$Content) {
    $parent = Split-Path -Parent $Path
    if ($parent -and !(Test-Path $parent)) { New-Item -ItemType Directory -Force -Path $parent | Out-Null }
    $normalized = $Content -replace "`r`n", "`n" -replace "`r", "`n"
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($Path, $normalized, $utf8NoBom)
}

function Copy-FileNormalizedLf([string]$Src, [string]$Dst) {
    $text = [System.IO.File]::ReadAllText($Src, [System.Text.Encoding]::UTF8)
    Write-Utf8Lf $Dst $text
}

function Create-ForwardSlashZip([string]$SourceDir, [string]$OutZip) {
    if (Test-Path $OutZip) { Remove-Item -Force $OutZip }
    $srcFull = (Resolve-Path $SourceDir).Path.TrimEnd('\', '/')
    $fs = [System.IO.File]::Open($OutZip, [System.IO.FileMode]::Create)
    $zip = New-Object System.IO.Compression.ZipArchive($fs, [System.IO.Compression.ZipArchiveMode]::Create)
    try {
        $files = Get-ChildItem -Path $srcFull -Recurse -File | Sort-Object FullName
        foreach ($f in $files) {
            $rel = $f.FullName.Substring($srcFull.Length + 1).Replace('\', '/')
            $entry = $zip.CreateEntry($rel, [System.IO.Compression.CompressionLevel]::Optimal)
            $entryStream = $entry.Open()
            $inStream = [System.IO.File]::OpenRead($f.FullName)
            try {
                $inStream.CopyTo($entryStream)
            } finally {
                $inStream.Dispose()
                $entryStream.Dispose()
            }
        }
    } finally {
        $zip.Dispose()
        $fs.Dispose()
    }
}

function Assert-KitKatShellCompatible([string[]]$ScriptPaths) {
    Write-Host "[Check shell scripts for KitKat mksh/toolbox & LivePatch compatibility]" -ForegroundColor Cyan
    $forbiddenCmds = @(
        "printf", "awk", "sed", "head", "tail", "tr", "cut", "sort", "uniq", "wc", "od",
        "find", "xargs", "md5sum", "sha1sum", "sha256sum", "killall", "pkill", "stat",
        "dirname", "basename", "seq", "expr", "tee", "busybox", "toybox"
    )
    foreach ($sp in $ScriptPaths) {
        $bytes = [System.IO.File]::ReadAllBytes($sp)
        if ($bytes -contains 13) {
            throw "CRLF (0x0D) byte found in shell script: $sp"
        }
        $raw = [System.Text.Encoding]::UTF8.GetString($bytes)
        $lines = $raw -split "`n"
        if ($lines.Count -eq 0 -or $lines[0] -ne "#!/system/bin/sh") {
            throw "Shell script must start with '#!/system/bin/sh': $sp"
        }
        for ($i = 0; $i -lt $lines.Count; $i++) {
            $line = $lines[$i]
            if ($line -match '^\s*#') { continue }
            $code = $line -replace '(?<!["''$])\s#.*$', ''
            if ($code -match '\bumount\s+-l\b') {
                throw "Forbidden 'umount -l' (not supported on Gen5W toolbox) in ${sp}:$($i+1)"
            }
            if ($code -match '(?:^|[;&|(])\s*mv\s+-[a-z]') {
                throw "Forbidden 'mv' with option (KitKat toolbox mv takes none) in ${sp}:$($i+1)"
            }
            if ($code -match 'remount\s+rw|(?:cp|mv|rm|dd)\b[^\n]*\s/system/') {
                throw "LivePatch package script must not write /system or remount rw in ${sp}:$($i+1)"
            }
            foreach ($cmd in $forbiddenCmds) {
                $escaped = [regex]::Escape($cmd)
                if ($code -match "(?:^|[|;&\s(])$escaped(?:\s|`$|[|;&)])") {
                    throw "Forbidden external command '$cmd' (missing on Gen5W KitKat) in ${sp}:$($i+1): $line"
                }
            }
        }
    }
    Write-Host "ok  Validated $($ScriptPaths.Count) KitKat mksh/toolbox shell script(s)"
}

# 1. Compile shared IPC/telemetry utilities against android.jar
$SharedClasses = Join-Path $BuildDir "shared-classes"
New-Item -ItemType Directory -Force -Path $SharedClasses | Out-Null
$SharedSrc = Get-ChildItem (Join-Path $Root "shared\java") -Recurse -Filter "*.java" |
    Select-Object -ExpandProperty FullName
Invoke-Checked $Javac (@(
    "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
    "-cp", $AndroidJar,
    "-d", $SharedClasses
) + $SharedSrc) "Compile shared IPC & normalization utilities"

# 2. Ensure dedicated APK signing keystore exists (prefer main repo release keystore for seamless upgrade)
$AppKeystore = Join-Path $KeysDir "gen5w-launcher-app.p12"
$MainRepoKeystore = "F:\Antigravity Projects\Gen5WLauncher\keys\gen5w-launcher-app.p12"
if (!(Test-Path $AppKeystore) -and (Test-Path $MainRepoKeystore)) {
    Copy-Item $MainRepoKeystore $AppKeystore -Force
}
if (!(Test-Path $AppKeystore)) {
    Invoke-Checked $Keytool @(
        "-genkeypair",
        "-keystore", $AppKeystore,
        "-storetype", "PKCS12",
        "-storepass", "gen5wlauncher",
        "-keypass", "gen5wlauncher",
        "-alias", "gen5wlauncher",
        "-keyalg", "RSA",
        "-keysize", "2048",
        "-validity", "10000",
        "-dname", "CN=Gen5W Launcher"
    ) "Generate dedicated APK keystore"
}

# 3. Prepare unified NEMESIS 1.3 stage folder
$NemesisStage = Join-Path $BuildDir "nemesis-stage"
$NemesisAppDir = Join-Path $NemesisStage "app"
$NemesisSvcDir = Join-Path $NemesisStage "svc"
$NemesisScriptsDir = Join-Path $NemesisStage "scripts"
$NemesisFilesDir = Join-Path $NemesisStage "files"
New-Item -ItemType Directory -Force -Path $NemesisAppDir, $NemesisSvcDir, $NemesisScriptsDir | Out-Null

# 4. Build HomeSwitcher root service JAR (svc/home-switcher.jar)
$SvcClasses = Join-Path $BuildDir "svc-classes"
New-Item -ItemType Directory -Force -Path $SvcClasses | Out-Null
$SvcSrcFiles = Get-ChildItem (Join-Path $Root "svc\java") -Recurse -Filter "*.java" |
    Select-Object -ExpandProperty FullName
Invoke-Checked $Javac (@(
    "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
    "-cp", "$AndroidJar;$SharedClasses",
    "-d", $SvcClasses
) + $SvcSrcFiles) "Compile HomeSwitcher standalone service"

$SvcInputJar = Join-Path $BuildDir "svc-input.jar"
Invoke-Checked $Jar @("cf", $SvcInputJar, "-C", $SvcClasses, ".", "-C", $SharedClasses, ".") "Bundle HomeSwitcher classes into jar"
$OutSvcJar = Join-Path $NemesisSvcDir "home-switcher.jar"
Invoke-DexKitKat $SvcInputJar $OutSvcJar "Dex HomeSwitcher -> svc/home-switcher.jar"

# 5. Build Gen5WLauncher APK (app/Gen5WLauncher.apk)
$AppWork = Join-Path $BuildDir "app"
$AppGen = Join-Path $AppWork "gen"
$AppClasses = Join-Path $AppWork "classes"
$AppDex = Join-Path $AppWork "dex"
New-Item -ItemType Directory -Force -Path $AppGen, $AppClasses, $AppDex | Out-Null

$BaseApk = Join-Path $AppWork "base.apk"
Invoke-Checked $Aapt @(
    "package", "-f", "-m",
    "-J", $AppGen,
    "-S", (Join-Path $Root "app\res"),
    "-A", (Join-Path $Root "app\assets"),
    "-M", (Join-Path $Root "app\AndroidManifest.xml"),
    "-I", $FrameworkRes,
    "-F", $BaseApk
) "Package resources & manifest with aapt"

# Resolve OEM radio APIs at compile time only. The head unit supplies these classes.
$RadioApi = Join-Path $AppWork "radio-api"
New-Item -ItemType Directory -Force -Path $RadioApi | Out-Null
$RadioApiFiles = @(Get-ChildItem (Join-Path $Root "stubs") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName)
Invoke-Checked $Javac (@(
    "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
    "-cp", $AndroidJar, "-d", $RadioApi
) + $RadioApiFiles) "Compile HKMC radio compile-only stubs"
$RadioApiJar = Join-Path $AppWork "radio-api.jar"
Invoke-Checked $Jar @("cf", $RadioApiJar, "-C", $RadioApi, ".") "Bundle HKMC radio compile-only stubs jar"

$AppJavaFiles = @(Get-ChildItem (Join-Path $Root "app\java") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName) +
                @(Get-ChildItem $AppGen -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName)
Invoke-Checked $Javac (@(
    "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
    "-cp", "$AndroidJar;$SharedClasses;$RadioApiJar",
    "-d", $AppClasses
) + $AppJavaFiles) "Compile Gen5WLauncher APK Java"

$AppInputJar = Join-Path $AppWork "app-input.jar"
Invoke-Checked $Jar @("cf", $AppInputJar, "-C", $AppClasses, ".", "-C", $SharedClasses, ".") "Bundle Gen5WLauncher classes into jar"
Invoke-DexKitKat $AppInputJar $AppDex "Dex Gen5WLauncher APK -> classes.dex" @($RadioApiJar)

$UnsignedApk = Join-Path $AppWork "unsigned.apk"
$AlignedApk = Join-Path $AppWork "aligned.apk"
Copy-Item $BaseApk $UnsignedApk -Force
$apkZip = [System.IO.Compression.ZipFile]::Open($UnsignedApk, [System.IO.Compression.ZipArchiveMode]::Update)
try {
    $dexFile = Join-Path $AppDex "classes.dex"
    $dexEntry = $apkZip.CreateEntry("classes.dex", [System.IO.Compression.CompressionLevel]::Optimal)
    $dstStream = $dexEntry.Open()
    $srcStream = [System.IO.File]::OpenRead($dexFile)
    try { $srcStream.CopyTo($dstStream) } finally { $srcStream.Dispose(); $dstStream.Dispose() }
} finally {
    $apkZip.Dispose()
}

Invoke-Checked $ZipAlign @("-f", "4", $UnsignedApk, $AlignedApk) "Zipalign APK"

$OutApk = Join-Path $NemesisAppDir "Gen5WLauncher.apk"
Invoke-Checked $Java @(
    "-Xmx1024M", "-jar", $ApkSignerJar,
    "sign",
    "--ks", $AppKeystore,
    "--ks-pass", "pass:gen5wlauncher",
    "--min-sdk-version", "19",
    "--v1-signing-enabled", "true",
    "--v2-signing-enabled", "false",
    "--out", $OutApk,
    $AlignedApk
) "Sign APK (v1 JAR scheme for KitKat)"

# 5b. Build unified Android Auto LivePatch (files/libaamap.so + files/porter/ zero-OEM fingerprint pack)
$LivePatchBuilt = $false
$HmgNemesisDir = $null
$PorterCacheRoot = Join-Path $Root ".build-tools\aamap-porter"

if (-not $SkipLivePatch) {
    $AamapWork = Join-Path $BuildDir "aamap"
    $NativeStubDir = Join-Path $AamapWork "native-stub"
    $StubsClasses = Join-Path $AamapWork "stubs-classes"
    $HomeMapClasses = Join-Path $AamapWork "homemap-classes"
    $HomeMapDexDir = Join-Path $AamapWork "dex"
    New-Item -ItemType Directory -Force -Path $NemesisFilesDir, $NativeStubDir, $StubsClasses, $HomeMapClasses, $HomeMapDexDir | Out-Null

    $NdkLlvm = Resolve-NdkLlvmPrebuilt $NdkPath
    $Clang = Join-Path $NdkLlvm "bin\clang.exe"
    $ReadElf = Join-Path $NdkLlvm "bin\llvm-readelf.exe"
    $NdkSysInc = Join-Path $NdkLlvm "sysroot\usr\include"
    $NdkArchInc = Join-Path $NdkSysInc "arm-linux-androideabi"
    if (!(Test-Path (Join-Path $NdkSysInc "jni.h"))) {
        throw "NDK sysroot missing jni.h at $NdkSysInc"
    }

    # Build KitKat minimal link stubs & libaamap.so (ELF32 ARMv7 Thumb, SysV DT_HASH, -z norelro)
    Write-Utf8Lf (Join-Path $NativeStubDir "c.c") "void malloc(void){} void free(void){} void memcpy(void){} void mprotect(void){}`n"
    Write-Utf8Lf (Join-Path $NativeStubDir "dl.c") "void dlopen(void){} void dlsym(void){}`n"
    $TargetFlags = @("--target=armv7a-linux-androideabi19", "-mthumb", "-fuse-ld=lld", "-nostdlib", "-shared")
    foreach ($libName in @("c", "dl")) {
        Invoke-Checked $Clang ($TargetFlags + @(
            "-fno-builtin", "-w",
            "-Wl,-soname,lib$libName.so",
            (Join-Path $NativeStubDir "$libName.c"),
            "-o", (Join-Path $NativeStubDir "lib$libName.so")
        )) "Build KitKat link stub lib$libName.so"
    }

    $OutSo = Join-Path $NemesisFilesDir "libaamap.so"
    Invoke-Checked $Clang ($TargetFlags + @(
        "-Os", "-Wall", "-Wextra", "-Werror",
        "-fPIC", "-fvisibility=hidden", "-fno-builtin", "-fno-stack-protector",
        "-fno-unwind-tables", "-fno-asynchronous-unwind-tables",
        "-U_FORTIFY_SOURCE", "-D_FORTIFY_SOURCE=0",
        "-Wl,--hash-style=sysv,-z,norelro,-z,max-page-size=4096,--no-undefined,-soname,libaamap.so,--strip-all",
        "-isystem", $NdkSysInc,
        "-isystem", $NdkArchInc,
        (Join-Path $Root "aamap\native\hook.c"),
        "-L$NativeStubDir", "-ldl", "-lc",
        "-o", $OutSo
    )) "Compile files/libaamap.so (ARMv7 Thumb KitKat)"

    Write-Host "[Verify files/libaamap.so ELF32 ARM KitKat ABI]" -ForegroundColor Cyan
    $ElfHdr = (& $ReadElf -h $OutSo) -join "`n"
    if ($LASTEXITCODE -ne 0) { throw "llvm-readelf -h failed" }
    if ($ElfHdr -notmatch 'Class:\s+ELF32') { throw "libaamap.so is not ELF32" }
    if ($ElfHdr -notmatch 'Machine:\s+ARM') { throw "libaamap.so is not ARM" }
    if ($ElfHdr -notmatch 'Type:\s+DYN') { throw "libaamap.so is not DYN shared object" }

    $ElfDyn = (& $ReadElf -d $OutSo) -join "`n"
    if ($LASTEXITCODE -ne 0) { throw "llvm-readelf -d failed" }
    if ($ElfDyn -notmatch '\(HASH\)') { throw "libaamap.so missing SysV DT_HASH" }
    if ($ElfDyn -match '\(GNU_HASH\)') { throw "libaamap.so contains forbidden GNU_HASH (breaks KitKat linker)" }
    if ($ElfDyn -notmatch 'Library soname:\s+\[libaamap\.so\]') { throw "libaamap.so missing SONAME libaamap.so" }
    $NeededLibs = @([regex]::Matches($ElfDyn, 'Shared library:\s+\[([^\]]+)\]') | ForEach-Object { $_.Groups[1].Value } | Sort-Object)
    if (($NeededLibs -join ",") -ne "libc.so,libdl.so") {
        throw "libaamap.so unexpected DT_NEEDED: [$($NeededLibs -join ', ')] (expected only libc.so, libdl.so)"
    }

    $ElfPhdr = (& $ReadElf -l $OutSo) -join "`n"
    if ($LASTEXITCODE -ne 0) { throw "llvm-readelf -l failed" }
    if ($ElfPhdr -match 'GNU_RELRO') { throw "libaamap.so contains forbidden GNU_RELRO (-z norelro required)" }

    $ElfSyms = & $ReadElf --dyn-syms $OutSo
    if ($LASTEXITCODE -ne 0) { throw "llvm-readelf --dyn-syms failed" }
    $Exported = @()
    $Imported = @()
    $AllowedImports = @("malloc", "free", "memcpy", "mprotect", "dlopen", "dlsym")
    foreach ($line in $ElfSyms) {
        if ($line -match '^\s*\d+:\s+[0-9a-fA-F]+\s+\d+\s+(\S+)\s+(\S+)\s+(\S+)\s+(\S+)\s+(\S+)$') {
            $bind = $Matches[2]
            $vis = $Matches[3]
            $ndx = $Matches[4]
            $sym = $Matches[5]
            if ($ndx -eq "UND") {
                if ($sym -match '@') { throw "libaamap.so has versioned import '$sym' (unsafe on KitKat)" }
                $Imported += $sym
            } elseif ($bind -eq "GLOBAL" -and $vis -eq "DEFAULT") {
                $Exported += $sym
            }
        }
    }
    $ExpectedExports = @(
        "Java_com_google_android_projection_protocol_HomeMap_announce",
        "Java_com_google_android_projection_protocol_HomeMap_look"
    )
    if ((($Exported | Sort-Object) -join ",") -ne ($ExpectedExports -join ",")) {
        throw "libaamap.so unexpected exports: [$($Exported -join ', ')]"
    }
    foreach ($imp in $Imported) {
        if ($AllowedImports -notcontains $imp) {
            throw "libaamap.so unexpected undefined symbol import: '$imp'"
        }
    }
    Write-Host "ok  files/libaamap.so verified ($((Get-Item $OutSo).Length) bytes): ELF32 ARM, SysV DT_HASH, no GNU_RELRO, DT_NEEDED=[$($NeededLibs -join ', ')], exports=[$($Exported -join ', ')]"

    # Compile HomeMap.java against stubs/ & dex to HomeMap.dex (DEX035)
    $StubSrcs = Get-ChildItem (Join-Path $Root "aamap\stubs") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName
    Invoke-Checked $Javac (@(
        "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
        "-cp", $AndroidJar,
        "-d", $StubsClasses
    ) + $StubSrcs) "Compile AA LivePatch stubs"
    $StubsJar = Join-Path $AamapWork "stubs.jar"
    Invoke-Checked $Jar @("cf", $StubsJar, "-C", $StubsClasses, ".") "Bundle AA LivePatch stubs jar"

    $HomeMapSrcs = Get-ChildItem (Join-Path $Root "aamap\java") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName
    Invoke-Checked $Javac (@(
        "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
        "-cp", "$AndroidJar;$StubsClasses",
        "-d", $HomeMapClasses
    ) + $HomeMapSrcs) "Compile HomeMap.java"

    foreach ($cc in (Get-ChildItem $HomeMapClasses -Recurse -Filter "*.class")) {
        if ($cc.Name -notlike "HomeMap*.class") {
            throw "Unexpected non-HomeMap class compiled: $($cc.FullName)"
        }
    }
    $HomeMapInputJar = Join-Path $AamapWork "homemap-input.jar"
    Invoke-Checked $Jar @("cf", $HomeMapInputJar, "-C", $HomeMapClasses, ".") "Bundle HomeMap classes into jar"
    Invoke-DexKitKat $HomeMapInputJar $HomeMapDexDir "Dex HomeMap -> HomeMap.dex" @($StubsJar)
    $HomeMapDex = Join-Path $AamapWork "HomeMap.dex"
    Copy-Item (Join-Path $HomeMapDexDir "classes.dex") $HomeMapDex -Force
    Assert-ValidDex035Bytes ([System.IO.File]::ReadAllBytes($HomeMapDex)) "HomeMap.dex"

    # Build NEMESIS version=1.3 zero-OEM-code fingerprint pack via upstream xwtk/hmg_nemesis porter
    $ResolvedDump = Resolve-ExistingPath @(
        $OemDumpDir,
        $env:GEN5W_OEM_DUMP,
        "F:\Antigravity Projects\Gen5WCAN\Gen5W-Dump-20261113-140325"
    ) "local Gen5W OEM firmware dump (pass -OemDumpDir, set GEN5W_OEM_DUMP, or pass -SkipLivePatch)"

    $GpmOdex = Resolve-ExistingPath @(
        (Join-Path $ResolvedDump "oem_apps\HKMC_GPM.odex"),
        (Join-Path $ResolvedDump "system\app\HKMC_GPM.odex")
    ) "HKMC_GPM.odex inside OEM dump"
    $GpmApk = Resolve-ExistingPath @(
        (Join-Path $ResolvedDump "oem_apps\HKMC_GPM.apk"),
        (Join-Path $ResolvedDump "system\app\HKMC_GPM.apk")
    ) "HKMC_GPM.apk inside OEM dump"
    $FwDir = Resolve-ExistingPath @(
        (Join-Path $ResolvedDump "framework"),
        (Join-Path $ResolvedDump "system\framework")
    ) "OEM framework directory inside OEM dump"

    $PorterJarsDir = Join-Path $PorterCacheRoot "jars"
    New-Item -ItemType Directory -Force -Path $PorterJarsDir | Out-Null

    $HmgNemesisDir = Resolve-ExistingPath @(
        $NemesisRepo,
        $env:NEMESIS_REPO,
        (Join-Path $PorterCacheRoot "hmg_nemesis"),
        (Join-Path $MainRepoTools "aamap-porter\hmg_nemesis")
    ) "xwtk/hmg_nemesis repo" -Optional
    if (-not $HmgNemesisDir) {
        $HmgNemesisDir = Join-Path $PorterCacheRoot "hmg_nemesis"
        $gitCmd = Get-Command git -ErrorAction SilentlyContinue
        if (-not $gitCmd) {
            throw "git not found; pass -NemesisRepo pointing to a clone of xwtk/hmg_nemesis"
        }
        Invoke-Checked $gitCmd.Source @("clone", "--depth", "1", "https://github.com/xwtk/hmg_nemesis.git", $HmgNemesisDir) "Clone xwtk/hmg_nemesis (to .build-tools)"
    }
    $NemesisSrcDir = Join-Path $HmgNemesisDir "NEMESIS Source"
    $PorterSrcDir = Join-Path $NemesisSrcDir "porter\src\porter"
    $PorterLibDir = Join-Path $NemesisSrcDir "porter\lib"
    if (!(Test-Path $PorterSrcDir)) {
        throw "Invalid NEMESIS repo (missing porter/src/porter): $HmgNemesisDir"
    }

    $MavenDeps = [ordered]@{
        "smali.jar"          = "https://repo1.maven.org/maven2/org/smali/smali/2.5.2/smali-2.5.2.jar"
        "baksmali.jar"       = "https://repo1.maven.org/maven2/org/smali/baksmali/2.5.2/baksmali-2.5.2.jar"
        "dexlib2.jar"        = "https://repo1.maven.org/maven2/org/smali/dexlib2/2.5.2/dexlib2-2.5.2.jar"
        "smali-util.jar"     = "https://repo1.maven.org/maven2/org/smali/util/2.5.2/util-2.5.2.jar"
        "antlr3-runtime.jar" = "https://repo1.maven.org/maven2/org/antlr/antlr-runtime/3.5.2/antlr-runtime-3.5.2.jar"
        "stringtemplate.jar" = "https://repo1.maven.org/maven2/org/antlr/stringtemplate/3.2.1/stringtemplate-3.2.1.jar"
    }
    foreach ($jarName in $MavenDeps.Keys) {
        $dstJar = Join-Path $PorterJarsDir $jarName
        if (!(Test-Path $dstJar)) {
            $mainCached = Join-Path $MainRepoTools "aamap-porter\jars\$jarName"
            if (Test-Path $mainCached) {
                Copy-Item $mainCached $dstJar -Force
            } else {
                Write-Host "[Download $jarName -> .build-tools/aamap-porter/jars]" -ForegroundColor Cyan
                Invoke-WebRequest -UseBasicParsing -Uri $MavenDeps[$jarName] -OutFile $dstJar
            }
        }
    }

    $PorterCp = @(
        (Join-Path $PorterJarsDir "smali.jar"),
        (Join-Path $PorterJarsDir "baksmali.jar"),
        (Join-Path $PorterJarsDir "dexlib2.jar"),
        (Join-Path $PorterJarsDir "smali-util.jar"),
        (Join-Path $PorterLibDir "guava-27.1-android.jar"),
        (Join-Path $PorterLibDir "failureaccess-1.0.1.jar"),
        (Join-Path $PorterJarsDir "antlr3-runtime.jar"),
        (Join-Path $PorterJarsDir "stringtemplate.jar")
    ) -join ";"

    $PorterClsDir = Join-Path $AamapWork "porter-cls"
    New-Item -ItemType Directory -Force -Path $PorterClsDir | Out-Null
    $PorterSources = @(Get-ChildItem $PorterSrcDir -Filter "*.java" | Select-Object -ExpandProperty FullName) +
                     @((Join-Path $Root "aamap\tools\AamapPackDriver.java"))
    Invoke-Checked $Javac (@(
        "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
        "-cp", $PorterCp,
        "-d", $PorterClsDir
    ) + $PorterSources) "Compile upstream NEMESIS porter + AamapPackDriver"

    Invoke-Checked $Java @("-cp", "$PorterClsDir;$PorterCp", "porter.Main", "selftest") "Run upstream porter selftest"

    $SmaliPackDir = Join-Path $AamapWork "smali-pack"
    $FpOutDir = Join-Path $NemesisFilesDir "porter"
    $VerifyDir = Join-Path $AamapWork "porter-verify"
    Invoke-Checked $Java @(
        "-Xmx1536M", "-cp", "$PorterClsDir;$PorterCp",
        "porter.AamapPackDriver",
        $GpmOdex, $GpmApk, $FwDir, $HomeMapDex, $SmaliPackDir, $FpOutDir, $VerifyDir
    ) "Build & verify NEMESIS 1.3 fingerprint pack (zero-OEM-code audit + device/serve round-trip)"

    $LivePatchBuilt = $true
} else {
    Write-Host "[LivePatch skipped via -SkipLivePatch; stripping [patch.1] from staged NEMESIS.data]" -ForegroundColor Yellow
    $HmgNemesisDir = Resolve-ExistingPath @(
        $NemesisRepo,
        $env:NEMESIS_REPO,
        (Join-Path $PorterCacheRoot "hmg_nemesis"),
        (Join-Path $MainRepoTools "aamap-porter\hmg_nemesis")
    ) "xwtk/hmg_nemesis repo" -Optional
}

# 6. Populate unified NEMESIS 1.3 package descriptor, Store icon & lifecycle scripts
$StoreIconSrc = Join-Path $Root "nemesis\icon.png"
$StoreIconStaged = Join-Path $NemesisStage "icon.png"
Copy-Item $StoreIconSrc $StoreIconStaged -Force
Assert-ValidNemesisStoreIcon $StoreIconStaged

$NemesisTemplateIn = [System.IO.File]::ReadAllText((Join-Path $Root "nemesis\NEMESIS.data.in"), [System.Text.Encoding]::UTF8)
$Descriptor = $NemesisTemplateIn.Replace("@PACKAGE_VERSION@", $Version)
if (-not $LivePatchBuilt) {
    $Descriptor = $Descriptor -replace '(?m)^type=application,service,patch\r?$', 'type=application,service'
    $Descriptor = $Descriptor -replace '(?ms)\r?\n\[patch\.1\].*?(?=\r?\n\[|\z)', ''
}
Write-Utf8Lf (Join-Path $NemesisStage "NEMESIS.data") $Descriptor

Copy-FileNormalizedLf (Join-Path $Root "nemesis\svc\home-switcher.sh") (Join-Path $NemesisSvcDir "home-switcher.sh")
foreach ($s in @("preinstall.sh", "postinstall.sh", "preuninstall.sh", "postuninstall.sh")) {
    Copy-FileNormalizedLf (Join-Path $Root "nemesis\scripts\$s") (Join-Path $NemesisScriptsDir $s)
}

$AllScripts = Get-ChildItem $NemesisStage -Recurse -Filter "*.sh" | Select-Object -ExpandProperty FullName
Assert-KitKatShellCompatible $AllScripts

# Run upstream xwtk/hmg_nemesis make_nemesis_package.py validator when Python & repo are available
$pyCmd = Get-Command python -ErrorAction SilentlyContinue
if ($pyCmd -and $HmgNemesisDir) {
    $NemesisValidator = Join-Path $HmgNemesisDir "NEMESIS Source\tools\make_nemesis_package.py"
    if (Test-Path $NemesisValidator) {
        Write-Host "[Validate staged package with upstream hmg_nemesis make_nemesis_package.py]" -ForegroundColor Cyan
        $pyCheck = @"
import importlib.util, sys
from pathlib import Path
spec = importlib.util.spec_from_file_location("mnp", sys.argv[1])
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)
warns = m.validate(Path(sys.argv[2]))
for w in warns:
    print("WARNING:", w)
if warns:
    sys.exit(2)
print("ok  upstream NEMESIS 1.3 descriptor, icon & settings validation passed (0 errors, 0 warnings)")
"@
        $pyScriptPath = Join-Path $BuildDir "validate_nemesis.py"
        Write-Utf8Lf $pyScriptPath $pyCheck
        & $pyCmd.Source $pyScriptPath $NemesisValidator (Join-Path $NemesisStage "NEMESIS.data")
        if ($LASTEXITCODE -ne 0) {
            throw "Upstream NEMESIS descriptor validator failed with exit code $LASTEXITCODE"
        }
    }
}

$NemesisPkgZip = Join-Path $DistDir "$ArtifactPrefix-$Version-nemesis-package.zip"
Create-ForwardSlashZip $NemesisStage $NemesisPkgZip

# 7. Build NEMESIS USB installer wrapper ZIP + copy into Gen5W Studio embedded Assets
$NemesisStickStage = Join-Path $BuildDir "nemesis-stick"
$NemesisStickPkgs = Join-Path $NemesisStickStage "packages"
New-Item -ItemType Directory -Force -Path $NemesisStickPkgs | Out-Null
Copy-Item $NemesisPkgZip (Join-Path $NemesisStickPkgs "$NemesisPkgId.zip") -Force
Write-Utf8Lf (Join-Path $NemesisStickStage "NEMESIS.data") "[nemesis]`nversion=1.0`ntype=install`npath=packages/$NemesisPkgId.zip`n"

$ReadmeIn = [System.IO.File]::ReadAllText((Join-Path $Root "nemesis\README.txt"), [System.Text.Encoding]::UTF8)
$ReadmeOut = $ReadmeIn.
    Replace("@NAME@", "Gen5W Theme Launcher").
    Replace("@VERSION@", $Version).
    Replace("@PACKAGE_ID@", $NemesisPkgId)
Write-Utf8Lf (Join-Path $NemesisStickStage "README.txt") $ReadmeOut

$NemesisZip = Join-Path $DistDir "$ArtifactPrefix-$Version-nemesis.zip"
Create-ForwardSlashZip $NemesisStickStage $NemesisZip

$DistApk = Join-Path $DistDir "Gen5WLauncher-$Version.apk"
Copy-Item $OutApk $DistApk -Force

if (-not $IsPrereleaseTestBuild) {
    $StudioInstallerAsset = Join-Path $Root "studio\Gen5WStudio\Assets\gen5w-launcher-nemesis.zip"
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $StudioInstallerAsset) | Out-Null
    Copy-Item $NemesisZip $StudioInstallerAsset -Force
}

# 8. Local Verification Assertions
Write-Host "[Verify Artifacts]" -ForegroundColor Cyan

$XmlDump = & $Aapt dump xmltree $OutApk AndroidManifest.xml | Out-String
if ($LASTEXITCODE -ne 0) { throw "aapt dump xmltree failed" }
if ($XmlDump -notmatch "0x0101040f.*0xffffffff") {
    throw "Verification failed: android:disableSS(0x0101040f)=true missing from compiled AndroidManifest.xml"
}
if ($XmlDump -notmatch "android\.intent\.category\.HOME") {
    throw "Verification failed: android.intent.category.HOME missing from AndroidManifest.xml"
}
if ($XmlDump -notmatch 'E:\s*activity\b[\s\S]*?android:name\(0x01010003\)="com\.android\.launcher3\.view\.Launcher"[\s\S]*?android\.intent\.category\.HOME') {
    throw "Verification failed: com.android.launcher3.view.Launcher must hold android.intent.category.HOME in compiled AndroidManifest.xml"
}
# Ensure the legacy .MainActivity activity-alias does NOT declare CATEGORY_HOME
[xml]$ManifestXml = $ManifestRaw
$nsMgr = New-Object System.Xml.XmlNamespaceManager($ManifestXml.NameTable)
$nsMgr.AddNamespace("android", "http://schemas.android.com/apk/res/android")
$launcherHomeNodes = $ManifestXml.SelectNodes("//activity[@android:name='com.android.launcher3.view.Launcher']/intent-filter/category[@android:name='android.intent.category.HOME']", $nsMgr)
if ($null -eq $launcherHomeNodes -or $launcherHomeNodes.Count -lt 1) {
    throw "Verification failed: app/AndroidManifest.xml must declare CATEGORY_HOME on com.android.launcher3.view.Launcher"
}
$aliasHomeNodes = $ManifestXml.SelectNodes("//activity-alias/intent-filter/category[@android:name='android.intent.category.HOME']", $nsMgr)
if ($null -ne $aliasHomeNodes -and $aliasHomeNodes.Count -gt 0) {
    throw "Verification failed: activity-alias must NOT declare CATEGORY_HOME"
}
if ($XmlDump -notmatch "ThemeManagerActivity") {
    throw "Verification failed: ThemeManagerActivity missing from AndroidManifest.xml"
}
if ($XmlDump -notmatch "android\.permission\.INTERNET") {
    throw "Verification failed: android.permission.INTERNET missing from AndroidManifest.xml"
}
if ($XmlDump -notmatch "android\.permission\.BLUETOOTH") {
    throw "Verification failed: android.permission.BLUETOOTH missing from AndroidManifest.xml"
}
if ($XmlDump -notmatch "com\.hkmc\.permission\.ACCESS_RADIO") {
    throw "Verification failed: com.hkmc.permission.ACCESS_RADIO missing from AndroidManifest.xml"
}
if ($XmlDump -notmatch "android\.intent\.category\.LAUNCHER") {
    throw "Verification failed: android.intent.category.LAUNCHER missing (required for NEMESIS launcher grid icon)"
}
Write-Host "ok  APK manifest: com.android.launcher3.view.Launcher holds CATEGORY_HOME, disableSS=true (0x0101040f), CATEGORY_LAUNCHER, INTERNET, BLUETOOTH, ACCESS_RADIO, and ThemeManagerActivity present"

Invoke-Checked $Java @("-Xmx512M", "-jar", $ApkSignerJar, "verify", "--verbose", "--min-sdk-version", "19", $OutApk) "Verify APK v1 signature"

Assert-ValidDex035InArchive $OutSvcJar "svc/home-switcher.jar"
Assert-ValidDex035InArchive $OutApk "app/Gen5WLauncher.apk"

# Verify compile-only HKMC radio stubs never leak into app-input.jar or classes.dex
$appInputZip = [System.IO.Compression.ZipFile]::OpenRead($AppInputJar)
try {
    $leakedJar = @($appInputZip.Entries | Where-Object { $_.FullName -like "com/hkmc/*" } | ForEach-Object { $_.FullName })
    if ($leakedJar.Count -gt 0) {
        throw "Forbidden com/hkmc/ class(es) leaked into app-input.jar: $($leakedJar -join ', ')"
    }
    Write-Host "ok  app-input.jar verified: 0 com/hkmc/ classes"
} finally {
    $appInputZip.Dispose()
}
Assert-NoClassDefsInDexArchive $OutApk "Lcom/hkmc/" "app/Gen5WLauncher.apk"

$InnerMeta = [System.IO.File]::ReadAllText((Join-Path $NemesisStage "NEMESIS.data"), [System.Text.Encoding]::UTF8)
$ReqMetaLines = @(
    'version=1.3',
    'id=gen5w.launcher',
    "package-version=$Version",
    'name=Gen5W Theme Launcher',
    'short-desc="Themed Homescreen Replacement"',
    'favicon=icon.png',
    'postuninstall=scripts/postuninstall.sh'
)
if ($LivePatchBuilt) {
    $ReqMetaLines += @(
        'type=application,service,patch',
        '[patch.1]',
        'target=/system/app/HKMC_GPM.odex',
        'engine=dex',
        'pack=files/porter',
        'app=HKMC_GPM',
        'stop=com.google.android.projection.sink',
        'optional=1'
    )
} else {
    $ReqMetaLines += 'type=application,service'
}
foreach ($reqLine in $ReqMetaLines) {
    if (-not $InnerMeta.Contains($reqLine)) {
        throw "Inner NEMESIS.data missing required line: $reqLine"
    }
}
if ($InnerMeta -match '(?m)^depends=' -or $InnerMeta -match 'hmgapi') {
    throw "Inner NEMESIS.data must NOT depend on or reference hmgapi"
}
Write-Host "ok  Inner NEMESIS.data unified v1.3 metadata verified (id=$NemesisPkgId, favicon=icon.png, livepatch=$LivePatchBuilt, no hmgapi)"

foreach ($lfFile in (@(Get-ChildItem $NemesisStage -Recurse -Include "*.sh","NEMESIS.data") + @(Get-ChildItem $NemesisStickStage -Recurse -Include "NEMESIS.data","README.txt"))) {
    $bytes = [System.IO.File]::ReadAllBytes($lfFile.FullName)
    if ($bytes -contains 13) { throw "CRLF found in $($lfFile.FullName)" }
}
Write-Host "ok  All scripts and descriptors strictly LF (0 CR bytes)"

$RequiredInner = @(
    "NEMESIS.data",
    "icon.png",
    "app/Gen5WLauncher.apk",
    "svc/home-switcher.jar",
    "svc/home-switcher.sh",
    "scripts/preinstall.sh",
    "scripts/postinstall.sh",
    "scripts/preuninstall.sh",
    "scripts/postuninstall.sh"
)
if ($LivePatchBuilt) {
    $RequiredInner += @(
        "files/libaamap.so",
        "files/porter/fp/HKMC_GPM.zip",
        "files/porter/fp/HKMC_GPM.ids",
        "files/porter/delta/HKMC_GPM.delta",
        "files/porter/ref/HKMC_GPM.res"
    )
}

$pkgZa = [System.IO.Compression.ZipFile]::OpenRead($NemesisPkgZip)
try {
    $entryNames = @($pkgZa.Entries | ForEach-Object { $_.FullName })
    foreach ($e in $entryNames) {
        if ($e.Contains('\')) { throw "Backslash ZIP entry '$e' in $NemesisPkgZip" }
        if ($e -like "files/porter/patched/*" -or $e -like "files/porter/ref/*.zip") {
            throw "Forbidden OEM smali file '$e' leaked into fingerprint package!"
        }
    }
    foreach ($req in $RequiredInner) {
        if ($entryNames -notcontains $req) { throw "Missing required entry '$req' in $NemesisPkgZip" }
    }
    Write-Host "ok  Inner package ZIP verified: $(Split-Path -Leaf $NemesisPkgZip) ($($entryNames.Count) entries, zero OEM smali)"
} finally {
    $pkgZa.Dispose()
}

$usbZa = [System.IO.Compression.ZipFile]::OpenRead($NemesisZip)
try {
    foreach ($e in $usbZa.Entries) {
        if ($e.FullName.Contains('\')) { throw "Backslash ZIP entry '$($e.FullName)' in $NemesisZip" }
    }
    $hasStickMeta = $null -ne $usbZa.GetEntry("NEMESIS.data")
    $hasInnerPkg = $null -ne $usbZa.GetEntry("packages/$NemesisPkgId.zip")
    if (-not ($hasStickMeta -and $hasInnerPkg)) { throw "NEMESIS USB stick ZIP missing type=install NEMESIS.data or packages/$NemesisPkgId.zip" }
    Write-Host "ok  NEMESIS USB stick ZIP verified: $(Split-Path -Leaf $NemesisZip) ($($usbZa.Entries.Count) entries -> packages/$NemesisPkgId.zip)"
} finally {
    $usbZa.Dispose()
}

# 9. Validate default ThemePack JSON & SVG icon assets
Get-Content (Join-Path $Root "app\assets\packs\default\layout.json") -Raw | ConvertFrom-Json | Out-Null
$SvgFiles = Get-ChildItem (Join-Path $Root "app\assets\packs\default\icons") -Filter "*.svg"
foreach ($s in $SvgFiles) {
    [xml]$doc = Get-Content $s.FullName -Raw
    if ($doc.DocumentElement.LocalName -ne "svg") { throw "Invalid SVG document element in $($s.Name)" }
}
Write-Host "ok  Validated default ThemePack layout.json and $($SvgFiles.Count) SVG icon assets"

# 10. Run host JVM unit test suite for Theme Store TLS, JSON parsing & ZIP security (zero external dependencies)
$HostTestDir = Join-Path $BuildDir "host-test-classes"
New-Item -ItemType Directory -Force -Path $HostTestDir | Out-Null
$HostTestSrcs = @(
    (Join-Path $Root "shared\java\com\gen5w\launcher\ipc\TemperatureNormalizer.java"),
    (Join-Path $Root "shared\java\com\gen5w\launcher\ipc\NowPlayingNormalizer.java"),
    (Join-Path $Root "shared\java\com\gen5w\launcher\ipc\AppSearchMatcher.java"),
    (Join-Path $Root "shared\java\com\gen5w\launcher\ipc\DriverProfileNormalizer.java"),
    (Join-Path $Root "shared\java\com\gen5w\launcher\ipc\HybridEconomy.java"),
    (Join-Path $Root "shared\java\com\gen5w\launcher\ipc\IceEngineNormalizer.java"),
    (Join-Path $Root "shared\java\com\gen5w\launcher\ipc\VisibilityRuleEvaluator.java"),
    (Join-Path $Root "shared\java\com\gen5w\launcher\ipc\CarLightDebouncer.java"),
    (Join-Path $Root "shared\java\com\gen5w\launcher\ipc\ClimateIntakeSpec.java"),
    (Join-Path $Root "shared\java\com\gen5w\launcher\ipc\UtilityModeSpec.java"),
    (Join-Path $Root "shared\java\com\gen5w\launcher\ipc\WindowCommandSpec.java"),
    (Join-Path $Root "app\java\com\gen5w\launcher\HomeRequests.java"),
    (Join-Path $Root "app\java\com\gen5w\launcher\store\StoreTlsHelper.java"),
    (Join-Path $Root "app\java\com\gen5w\launcher\store\StoreThemeListing.java"),
    (Join-Path $Root "app\java\com\gen5w\launcher\store\ThemeStoreClient.java"),
    (Join-Path $Root "app\java\com\gen5w\launcher\render\SafeThemeZipExtractor.java")
) + @(Get-ChildItem (Join-Path $Root "tests\host") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName) `
  + @(Get-ChildItem (Join-Path $Root "app\java\com\gen5w\launcher\model") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName)

Invoke-Checked $Javac (@(
    "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
    "-d", $HostTestDir
) + $HostTestSrcs) "Compile host unit test suites"

Invoke-Checked $Java @("-ea", "-cp", $HostTestDir, "com.gen5w.launcher.HomeRequestsTest") "Run HomeRequestsTest"
Invoke-Checked $Java @("-ea", "-cp", $HostTestDir, "ThemeStoreHostTest") "Run ThemeStoreHostTest"
Invoke-Checked $Java @("-ea", "-cp", $HostTestDir, "com.gen5w.launcher.ipc.HybridEconomyTest") "Run HybridEconomyTest"
Invoke-Checked $Java @("-ea", "-cp", $HostTestDir, "VisibilityRuleEvaluatorTest") "Run VisibilityRuleEvaluatorTest"
Invoke-Checked $Java @("-ea", "-cp", $HostTestDir, "com.gen5w.launcher.ipc.IceEngineNormalizerTest") "Run IceEngineNormalizerTest"
Invoke-Checked $Java @("-ea", "-cp", $HostTestDir, "ClockAndAnimSpeedTest") "Run ClockAndAnimSpeedTest"

# 10a. Run Quiet Mode & Phone Projection host unit test suites
$QuietTestDir = Join-Path $BuildDir "quiet-test-classes"
New-Item -ItemType Directory -Force -Path $QuietTestDir | Out-Null
Invoke-Checked $Javac @(
    "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
    "-d", $QuietTestDir,
    (Join-Path $Root "app\java\com\gen5w\launcher\ipc\QuietFader.java"),
    (Join-Path $Root "tests\quiet\QuietTest.java")
) "Compile Quiet Mode host test"
Invoke-Checked $Java @("-ea", "-cp", $QuietTestDir, "QuietTest") "Run QuietTest"

$ProjectionTestDir = Join-Path $BuildDir "projection-test-classes"
New-Item -ItemType Directory -Force -Path $ProjectionTestDir | Out-Null
$ProjectionTestSrcs = @(
    (Join-Path $Root "shared\java\com\gen5w\launcher\ipc\DriverProfileNormalizer.java"),
    (Join-Path $Root "shared\java\com\gen5w\launcher\ipc\ProjectionState.java"),
    (Join-Path $Root "app\java\com\gen5w\launcher\ProjectionSwitch.java"),
    (Join-Path $Root "svc\java\com\gen5w\launcher\svc\ProjectionWidth.java")
) + @(Get-ChildItem (Join-Path $Root "tests\projection") -Filter "*.java" | Select-Object -ExpandProperty FullName)
Invoke-Checked $Javac (@(
    "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
    "-d", $ProjectionTestDir
) + $ProjectionTestSrcs) "Compile Phone Projection host tests"
Invoke-Checked $Java @("-ea", "-cp", $ProjectionTestDir, "com.gen5w.launcher.svc.ProjectionWidthTest") "Run ProjectionWidthTest"
Invoke-Checked $Java @("-ea", "-cp", $ProjectionTestDir, "com.gen5w.launcher.ProjectionSwitchTest") "Run ProjectionSwitchTest"

# 10b. Run Radio, UserMute, RadioLevel & Bluetooth host simulation test suites
$MediaSimDir = Join-Path $BuildDir "media-sim-classes"
New-Item -ItemType Directory -Force -Path $MediaSimDir | Out-Null
$MediaSimSrcs = @(Get-ChildItem (Join-Path $Root "simulation") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName) +
                @(Get-ChildItem (Join-Path $Root "tests\bluetooth") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName)
Invoke-Checked $Javac (@(
    "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
    "-cp", "$AppClasses;$SharedClasses;$RadioApiJar;$AndroidJar",
    "-d", $MediaSimDir
) + $MediaSimSrcs) "Compile Radio & Bluetooth host simulation tests"

$MediaSimCp = "$MediaSimDir;$AppClasses;$SharedClasses;$RadioApiJar;$AndroidJar"
Invoke-Checked $Java @("-ea", "-cp", $MediaSimCp, "UserMuteTest") "Run UserMuteTest"
Invoke-Checked $Java @("-ea", "-cp", $MediaSimCp, "RadioLevelTest") "Run RadioLevelTest"
Invoke-Checked $Java @("-ea", "-cp", $MediaSimCp, "com.gen5w.launcher.media.RadioTestHost") "Run RadioTestHost"
Invoke-Checked $Java @("-ea", "-cp", $MediaSimCp, "com.gen5w.launcher.media.SourceSwitchTest") "Run SourceSwitchTest"
Invoke-Checked $Java @("-ea", "-cp", $MediaSimCp, "com.gen5w.launcher.media.MediaRemoteTest") "Run MediaRemoteTest"
Invoke-Checked $Java @("-ea", "-cp", $MediaSimCp, "com.gen5w.launcher.media.Gen5wBluetoothTest") "Run Gen5wBluetoothTest"
Invoke-Checked $Java @("-ea", "-cp", $MediaSimCp, "com.gen5w.launcher.media.BluetoothControlsTest") "Run BluetoothControlsTest"

Write-Host "`nBUILD SUCCEEDED" -ForegroundColor Green
Write-Host "  NEMESIS Package ZIP : $NemesisPkgZip ($((Get-Item $NemesisPkgZip).Length) bytes)"
Write-Host "  NEMESIS USB ZIP     : $NemesisZip ($((Get-Item $NemesisZip).Length) bytes)"
Write-Host "  Standalone APK      : $DistApk ($((Get-Item $DistApk).Length) bytes)"
Write-Host "  AA LivePatch        : $(if ($LivePatchBuilt) { 'BUILT (files/libaamap.so + files/porter/)' } else { 'SKIPPED (-SkipLivePatch)' })"
