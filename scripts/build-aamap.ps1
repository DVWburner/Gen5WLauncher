#Requires -Version 5.1
param(
    [string]$NdkPath = "",
    [string]$OemDumpDir = "",
    [string]$NemesisRepo = "",
    [switch]$SkipPorter
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$Root = Split-Path -Parent $PSScriptRoot
$Version = "0.6.5"
$ArtifactPrefix = "gen5w-aamap"
$NemesisPkgId = "gen5w.aamap"

if ($Version -notmatch '^\d+(\.\d+)+$') {
    throw "NEMESIS package-version must be pure dotted numeric (e.g. 0.6.5), got '$Version'"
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

function Assert-ValidDex035Bytes([byte[]]$DexBytes, [string]$Label) {
    if (-not ([System.Management.Automation.PSTypeName]'Gen5WAamapDexAdler32').Type) {
        Add-Type -TypeDefinition @"
public static class Gen5WAamapDexAdler32 {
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
    $calcAdler = [Gen5WAamapDexAdler32]::Compute($DexBytes, 12, $DexBytes.Length - 12)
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
                throw "Forbidden 'umount -l' in ${sp}:$($i+1)"
            }
            if ($code -match '(?:^|[;&|(])\s*mv\s+-[a-z]') {
                throw "Forbidden 'mv' with option (KitKat toolbox mv takes none) in ${sp}:$($i+1)"
            }
            if ($code -match 'remount\s+rw|(?:cp|mv|rm|dd)\b[^\n]*\s/system/') {
                throw "LivePatch hook must not write /system or remount rw in ${sp}:$($i+1)"
            }
            foreach ($cmd in $forbiddenCmds) {
                $escaped = [regex]::Escape($cmd)
                if ($code -match "(?:^|[|;&\s(])$escaped(?:\s|`$|[|;&)])") {
                    throw "Forbidden external command '$cmd' (missing on Gen5W KitKat) in ${sp}:$($i+1): $line"
                }
            }
        }
    }
    Write-Host "ok  Validated $($ScriptPaths.Count) KitKat mksh/toolbox LivePatch script(s)"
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
    throw "Could not locate Android NDK LLVM windows-x86_64 toolchain. Set ANDROID_NDK_HOME or pass -NdkPath."
}

function Resolve-ModernD8Jar([string[]]$BuildToolsRoots) {
    $candidates = @()
    foreach ($btRoot in $BuildToolsRoots) {
        if (-not $btRoot -or -not (Test-Path $btRoot)) { continue }
        foreach ($dir in (Get-ChildItem -Path $btRoot -Directory -ErrorAction SilentlyContinue)) {
            if ($dir.Name -match '^(\d+)\.(\d+)\.(\d+)$') {
                $ver = [version]$dir.Name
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
    if ($candidates.Count -eq 0) {
        throw "Could not locate Android SDK build-tools (>= 29) lib/d8.jar"
    }
    return ($candidates | Sort-Object Version -Descending | Select-Object -First 1)
}

# --- 1. Resolve Toolchains ---
$WorkspaceParent = Split-Path -Parent $Root
$MainRepoTools = "F:\Antigravity Projects\Gen5WLauncher\.build-tools"
$SiblingThemerTools = Join-Path $WorkspaceParent "Gen5WThemer\.build-tools"
$MainThemerTools = "F:\Antigravity Projects\Gen5WThemer\.build-tools"

$JdkBin = $null
$javacCmd = Get-Command javac -ErrorAction SilentlyContinue
if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\javac.exe"))) {
    $JdkBin = (Resolve-Path (Join-Path $env:JAVA_HOME "bin")).Path
} elseif ($javacCmd) {
    $JdkBin = Split-Path -Parent $javacCmd.Source
} else {
    $JdkBin = Resolve-ExistingPath @(
        (Join-Path $Root ".build-tools\jdk\jdk-11.0.21+9\bin"),
        (Join-Path $MainRepoTools "jdk\jdk-11.0.21+9\bin"),
        (Join-Path $SiblingThemerTools "jdk\jdk-11.0.21+9\bin"),
        (Join-Path $MainThemerTools "jdk\jdk-11.0.21+9\bin")
    ) "JDK bin directory"
}

$Javac = Join-Path $JdkBin "javac.exe"
$Java = Join-Path $JdkBin "java.exe"
$Jar = Join-Path $JdkBin "jar.exe"

$AndroidJar = Resolve-ExistingPath @(
    $(if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME "platforms\android-28\android.jar" } else { $null }),
    (Join-Path $Root ".build-tools\android-sdk\platforms\android-28\android.jar"),
    (Join-Path $MainRepoTools "android-sdk\platforms\android-28\android.jar"),
    (Join-Path $SiblingThemerTools "android-sdk\platforms\android-28\android.jar"),
    (Join-Path $MainThemerTools "android-sdk\platforms\android-28\android.jar"),
    $(if ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA "Android\Sdk\platforms\android-28\android.jar" } else { $null }),
    $(if ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA "Android\Sdk\platforms\android-36\android.jar" } else { $null })
) "Android SDK android.jar"

$ModernD8 = Resolve-ModernD8Jar @(
    $(if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME "build-tools" } else { $null }),
    (Join-Path $Root ".build-tools\android-sdk\build-tools"),
    (Join-Path $MainRepoTools "android-sdk\build-tools"),
    (Join-Path $SiblingThemerTools "android-sdk\build-tools"),
    (Join-Path $MainThemerTools "android-sdk\build-tools"),
    $(if ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA "Android\Sdk\build-tools" } else { $null })
)

$NdkLlvm = Resolve-NdkLlvmPrebuilt $NdkPath
$Clang = Join-Path $NdkLlvm "bin\clang.exe"
$ReadElf = Join-Path $NdkLlvm "bin\llvm-readelf.exe"
$NdkSysInc = Join-Path $NdkLlvm "sysroot\usr\include"
$NdkArchInc = Join-Path $NdkSysInc "arm-linux-androideabi"
if (!(Test-Path (Join-Path $NdkSysInc "jni.h"))) {
    throw "NDK sysroot missing jni.h at $NdkSysInc"
}

Write-Host "Toolchain:" -ForegroundColor Green
Write-Host "  JDK       : $JdkBin"
Write-Host "  AndroidJar: $AndroidJar"
Write-Host "  D8        : $($ModernD8.Name) ($($ModernD8.JarPath))"
Write-Host "  NDK LLVM  : $NdkLlvm"

$BuildDir = Join-Path $Root "build\aamap"
$DistDir = Join-Path $Root "dist"
if (Test-Path $BuildDir) { Remove-Item -Recurse -Force $BuildDir }
New-Item -ItemType Directory -Force -Path $BuildDir, $DistDir | Out-Null

# --- 2. Compile & Verify libaamap.so (ELF32 ARM, SysV DT_HASH, -z norelro, KitKat API 19) ---
$NativeStubDir = Join-Path $BuildDir "native-stub"
New-Item -ItemType Directory -Force -Path $NativeStubDir | Out-Null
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

$OutSo = Join-Path $BuildDir "libaamap.so"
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
)) "Compile libaamap.so (ARMv7 Thumb KitKat)"

Write-Host "[Verify libaamap.so ELF32 ARM KitKat ABI]" -ForegroundColor Cyan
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
$SoLen = (Get-Item $OutSo).Length
Write-Host "ok  libaamap.so verified ($SoLen bytes): ELF32 ARM, SysV DT_HASH (no GNU_HASH), no GNU_RELRO, DT_NEEDED=[$($NeededLibs -join ', ')], exports=[$($Exported -join ', ')], imports=[$(($Imported | Sort-Object) -join ', ')]"

# --- 3. Compile HomeMap.java against stubs/ & Dex to HomeMap.dex (DEX035) ---
$StubsClasses = Join-Path $BuildDir "stubs-classes"
$HomeMapClasses = Join-Path $BuildDir "homemap-classes"
$DexOutDir = Join-Path $BuildDir "dex"
New-Item -ItemType Directory -Force -Path $StubsClasses, $HomeMapClasses, $DexOutDir | Out-Null

$StubSrcs = Get-ChildItem (Join-Path $Root "aamap\stubs") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName
Invoke-Checked $Javac (@(
    "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
    "-cp", $AndroidJar,
    "-d", $StubsClasses
) + $StubSrcs) "Compile compile-only stubs"

$StubsJar = Join-Path $BuildDir "stubs.jar"
Invoke-Checked $Jar @("cf", $StubsJar, "-C", $StubsClasses, ".") "Bundle compile-only stubs jar"

$HomeMapSrcs = Get-ChildItem (Join-Path $Root "aamap\java") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName
Invoke-Checked $Javac (@(
    "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
    "-cp", "$AndroidJar;$StubsClasses",
    "-d", $HomeMapClasses
) + $HomeMapSrcs) "Compile HomeMap.java"

$CompiledClasses = Get-ChildItem $HomeMapClasses -Recurse -Filter "*.class"
foreach ($cc in $CompiledClasses) {
    if ($cc.Name -notlike "HomeMap*.class") {
        throw "Unexpected non-HomeMap class compiled: $($cc.FullName)"
    }
}

$HomeMapInputJar = Join-Path $BuildDir "homemap-input.jar"
Invoke-Checked $Jar @("cf", $HomeMapInputJar, "-C", $HomeMapClasses, ".") "Bundle HomeMap classes into jar"

Invoke-Checked $Java @(
    "-Xmx1024M", "-cp", $ModernD8.JarPath,
    "com.android.tools.r8.D8",
    "--release", "--min-api", "19",
    "--lib", $AndroidJar,
    "--lib", $StubsJar,
    "--output", $DexOutDir,
    $HomeMapInputJar
) "Dex HomeMap -> HomeMap.dex (D8 $($ModernD8.Name), min-api 19)"

$HomeMapDex = Join-Path $BuildDir "HomeMap.dex"
Copy-Item (Join-Path $DexOutDir "classes.dex") $HomeMapDex -Force
Assert-ValidDex035Bytes ([System.IO.File]::ReadAllBytes($HomeMapDex)) "HomeMap.dex"

# --- 4. Stage NEMESIS version=1.3 Package Files & Validate Shell Scripts ---
$StageDir = Join-Path $BuildDir "nemesis-stage"
$StageFilesDir = Join-Path $StageDir "files"
$StageScriptsDir = Join-Path $StageDir "scripts"
New-Item -ItemType Directory -Force -Path $StageFilesDir, $StageScriptsDir | Out-Null

$MetaTemplate = [System.IO.File]::ReadAllText((Join-Path $Root "aamap\nemesis\NEMESIS.data.in"), [System.Text.Encoding]::UTF8)
Write-Utf8Lf (Join-Path $StageDir "NEMESIS.data") ($MetaTemplate.Replace("@PACKAGE_VERSION@", $Version))
Copy-FileNormalizedLf (Join-Path $Root "aamap\nemesis\scripts\preinstall.sh") (Join-Path $StageScriptsDir "preinstall.sh")
Copy-FileNormalizedLf (Join-Path $Root "aamap\nemesis\scripts\postuninstall.sh") (Join-Path $StageScriptsDir "postuninstall.sh")
Copy-Item $OutSo (Join-Path $StageFilesDir "libaamap.so") -Force

# Verify all staged scripts and descriptors have 0 CR bytes & KitKat mksh compatibility
foreach ($f in @(
    (Join-Path $StageDir "NEMESIS.data"),
    (Join-Path $StageScriptsDir "preinstall.sh"),
    (Join-Path $StageScriptsDir "postuninstall.sh")
)) {
    $b = [System.IO.File]::ReadAllBytes($f)
    if ($b -contains 13) { throw "CRLF (0x0D) byte found in staged file: $f" }
}
Assert-KitKatShellCompatible @(
    (Join-Path $StageScriptsDir "preinstall.sh"),
    (Join-Path $StageScriptsDir "postuninstall.sh")
)

# --- 5. Optional/Local NEMESIS 1.3 Fingerprint Pack Build via xwtk/hmg_nemesis porter ---
$ResolvedDump = Resolve-ExistingPath @(
    $OemDumpDir,
    $env:GEN5W_OEM_DUMP,
    "F:\Antigravity Projects\Gen5WCAN\Gen5W-Dump-20261113-140325"
) "local Gen5W OEM firmware dump" -Optional

$PorterBuilt = $false
$NemesisPkgZip = Join-Path $DistDir "$ArtifactPrefix-$Version-nemesis-package.zip"
$NemesisZip = Join-Path $DistDir "$ArtifactPrefix-$Version-nemesis.zip"

if (-not $SkipPorter -and $ResolvedDump) {
    $GpmOdex = Resolve-ExistingPath @(
        (Join-Path $ResolvedDump "oem_apps\HKMC_GPM.odex"),
        (Join-Path $ResolvedDump "system\app\HKMC_GPM.odex")
    ) "HKMC_GPM.odex" -Optional
    $GpmApk = Resolve-ExistingPath @(
        (Join-Path $ResolvedDump "oem_apps\HKMC_GPM.apk"),
        (Join-Path $ResolvedDump "system\app\HKMC_GPM.apk")
    ) "HKMC_GPM.apk" -Optional
    $FwDir = Resolve-ExistingPath @(
        (Join-Path $ResolvedDump "framework"),
        (Join-Path $ResolvedDump "system\framework")
    ) "OEM framework directory" -Optional

    if ($GpmOdex -and $GpmApk -and $FwDir) {
        $PorterCacheRoot = Join-Path $Root ".build-tools\aamap-porter"
        $PorterJarsDir = Join-Path $PorterCacheRoot "jars"
        New-Item -ItemType Directory -Force -Path $PorterJarsDir | Out-Null

        # Locate or shallow-clone xwtk/hmg_nemesis into .build-tools (gitignored, never committed)
        $HmgNemesisDir = Resolve-ExistingPath @(
            $NemesisRepo,
            $env:NEMESIS_REPO,
            (Join-Path $PorterCacheRoot "hmg_nemesis")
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

        # Ensure smali 2.5.2 / antlr3 Maven JARs are cached in .build-tools/aamap-porter/jars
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
                Write-Host "[Download $jarName -> .build-tools/aamap-porter/jars]" -ForegroundColor Cyan
                Invoke-WebRequest -UseBasicParsing -Uri $MavenDeps[$jarName] -OutFile $dstJar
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

        $PorterClsDir = Join-Path $BuildDir "porter-cls"
        New-Item -ItemType Directory -Force -Path $PorterClsDir | Out-Null
        $PorterSources = @(Get-ChildItem $PorterSrcDir -Filter "*.java" | Select-Object -ExpandProperty FullName) +
                         @((Join-Path $Root "aamap\tools\AamapPackDriver.java"))
        Invoke-Checked $Javac (@(
            "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
            "-cp", $PorterCp,
            "-d", $PorterClsDir
        ) + $PorterSources) "Compile upstream NEMESIS porter + AamapPackDriver"

        Invoke-Checked $Java @("-cp", "$PorterClsDir;$PorterCp", "porter.Main", "selftest") "Run upstream porter selftest"

        $SmaliPackDir = Join-Path $BuildDir "smali-pack"
        $FpOutDir = Join-Path $StageFilesDir "porter"
        $VerifyDir = Join-Path $BuildDir "porter-verify"
        Invoke-Checked $Java @(
            "-Xmx1536M", "-cp", "$PorterClsDir;$PorterCp",
            "porter.AamapPackDriver",
            $GpmOdex, $GpmApk, $FwDir, $HomeMapDex, $SmaliPackDir, $FpOutDir, $VerifyDir
        ) "Build & verify NEMESIS 1.3 fingerprint pack (zero-OEM-code audit + device/serve round-trip)"

        # Validate staged package with upstream NEMESIS validator if python is available
        $pyCmd = Get-Command python -ErrorAction SilentlyContinue
        $NemesisValidator = Join-Path $NemesisSrcDir "tools\make_nemesis_package.py"
        if ($pyCmd -and (Test-Path $NemesisValidator)) {
            Write-Host "[Validate NEMESIS.data with upstream hmg_nemesis make_nemesis_package.py]" -ForegroundColor Cyan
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
print("ok  upstream NEMESIS 1.3 descriptor & settings validation passed (0 errors, 0 warnings)")
"@
            $pyScriptPath = Join-Path $BuildDir "validate_nemesis.py"
            Write-Utf8Lf $pyScriptPath $pyCheck
            & $pyCmd.Source $pyScriptPath $NemesisValidator (Join-Path $StageDir "NEMESIS.data")
            if ($LASTEXITCODE -ne 0) {
                throw "Upstream NEMESIS descriptor validator failed with exit code $LASTEXITCODE"
            }
        }

        # Package inner NEMESIS package ZIP + outer USB installer ZIP
        Get-ChildItem $DistDir -Filter "$ArtifactPrefix-*.zip" -ErrorAction SilentlyContinue | Remove-Item -Force
        Create-ForwardSlashZip $StageDir $NemesisPkgZip

        $StickStage = Join-Path $BuildDir "nemesis-stick"
        $StickPkgs = Join-Path $StickStage "packages"
        New-Item -ItemType Directory -Force -Path $StickPkgs | Out-Null
        Copy-Item $NemesisPkgZip (Join-Path $StickPkgs "$NemesisPkgId.zip") -Force
        Write-Utf8Lf (Join-Path $StickStage "NEMESIS.data") "[nemesis]`nversion=1.0`ntype=install`npath=packages/$NemesisPkgId.zip`n"

        $ReadmeIn = [System.IO.File]::ReadAllText((Join-Path $Root "aamap\nemesis\README.txt"), [System.Text.Encoding]::UTF8)
        $ReadmeOut = $ReadmeIn.
            Replace("@NAME@", "Gen5W Android Auto Home Map").
            Replace("@VERSION@", $Version).
            Replace("@PACKAGE_ID@", $NemesisPkgId)
        Write-Utf8Lf (Join-Path $StickStage "README.txt") $ReadmeOut

        Create-ForwardSlashZip $StickStage $NemesisZip

        # Verify ZIP structure & forward-slash entries & 0 CR bytes
        Write-Host "[Verify Packaged NEMESIS 1.3 Archives]" -ForegroundColor Cyan
        foreach ($lfFile in (@(Get-ChildItem $StageDir -Recurse -Include "*.sh","NEMESIS.data") + @(Get-ChildItem $StickStage -Recurse -Include "NEMESIS.data","README.txt"))) {
            $bytes = [System.IO.File]::ReadAllBytes($lfFile.FullName)
            if ($bytes -contains 13) { throw "CRLF found in $($lfFile.FullName)" }
        }
        $RequiredInner = @(
            "NEMESIS.data",
            "scripts/preinstall.sh",
            "scripts/postuninstall.sh",
            "files/libaamap.so",
            "files/porter/fp/HKMC_GPM.zip",
            "files/porter/fp/HKMC_GPM.ids",
            "files/porter/delta/HKMC_GPM.delta",
            "files/porter/ref/HKMC_GPM.res"
        )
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
            $usbEntries = @($usbZa.Entries | ForEach-Object { $_.FullName })
            foreach ($e in $usbEntries) {
                if ($e.Contains('\')) { throw "Backslash ZIP entry '$e' in $NemesisZip" }
            }
            if (($usbEntries -notcontains "NEMESIS.data") -or ($usbEntries -notcontains "packages/$NemesisPkgId.zip")) {
                throw "USB installer ZIP missing NEMESIS.data or packages/$NemesisPkgId.zip"
            }
            Write-Host "ok  USB installer ZIP verified: $(Split-Path -Leaf $NemesisZip) ($($usbEntries.Count) entries)"
        } finally {
            $usbZa.Dispose()
        }
        $PorterBuilt = $true
    }
}

Write-Host "`nAAMAP BUILD SUCCEEDED" -ForegroundColor Green
Write-Host "  Native Hook Library : $OutSo ($SoLen bytes)"
Write-Host "  HomeMap DEX035      : $HomeMapDex ($((Get-Item $HomeMapDex).Length) bytes)"
if ($PorterBuilt) {
    Write-Host "  NEMESIS 1.3 Pkg ZIP : $NemesisPkgZip ($((Get-Item $NemesisPkgZip).Length) bytes)"
    Write-Host "  NEMESIS 1.3 USB ZIP : $NemesisZip ($((Get-Item $NemesisZip).Length) bytes)"
} else {
    Write-Host "  Fingerprint Pack    : skipped (pass -OemDumpDir or set GEN5W_OEM_DUMP to build version=1.3 porter pack)" -ForegroundColor Yellow
}
