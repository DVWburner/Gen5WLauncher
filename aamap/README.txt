Gen5W Android Auto Home Map (Built into `gen5w.launcher`)
=========================================================

Clash-safe NEMESIS `version=1.3` LivePatch module folded directly into the
single unified Gen5W Theme Launcher package (`gen5w.launcher`).

Overview
--------
- `gen5w.launcher` is a single unified NEMESIS `version=1.3` package
  (`type=application,service,patch`) with a NEMESIS Package Store icon
  (`favicon=icon.png`) and built-in NEMESIS Manager `[setting.N]` controls.
- `[patch.1]` targets `/system/app/HKMC_GPM.odex` with `engine=dex` and
  `optional=1`: head units with `HKMC_GPM.odex` automatically chain the
  Android Auto Home Map hook, while units without `HKMC_GPM.odex` skip
  the patch and install the launcher + OEM Car Navigation map cleanly.
- When Android Auto connects, `HomeMap` announces a second (cluster) display
  inside `HKMC_GPM` (`com.google.android.projection.sink`) and streams the
  phone's navigation map directly into `live_map` cards on the home screen
  via the `gen5w.aamap` Binder service (restricted to UID of `com.gen5w.launcher`).

Zero-OEM-Code Clean-Room Design
-------------------------------
- This repository contains ONLY clean-room Apache-2.0 source code:
  - `java/com/google/android/projection/protocol/HomeMap.java`
  - `native/hook.c` and `native/rewrite.h`
  - `stubs/` (empty compile-only interface signatures)
  - `tools/AamapPackDriver.java` (driver for upstream `xwtk/hmg_nemesis` `porter`)
- No OEM binaries, APKs, ODEXes, or proprietary code are committed to git.
- At build time, `scripts/build.ps1` compiles `libaamap.so` (ARMv7 Thumb
  KitKat ELF32, SysV `DT_HASH`, `-z norelro`) and `HomeMap.dex` (DEX035),
  and runs upstream `xwtk/hmg_nemesis` `porter` (`Fp.convert` / `version=1.3`
  fingerprint pack format) against a local firmware dump to emit:
  - `files/libaamap.so`
  - `files/porter/fp/HKMC_GPM.zip` (structural hashes only, zero OEM bodies)
  - `files/porter/fp/HKMC_GPM.ids`
  - `files/porter/delta/HKMC_GPM.delta` (only our 3 hook calls + `HomeMap` classes)
  - `files/porter/ref/HKMC_GPM.res`

Clash Failsafe & Coexistence with Other HKMC_GPM Mods
-----------------------------------------------------
1. **Install-Time Chaining & Conflict Safety (`engine=dex` / `porter`):**
   - `gen5w.launcher` declares `[patch.1]` on `/system/app/HKMC_GPM.odex` using
     `engine=dex` and `optional=1`.
   - NEMESIS LivePatch automatically chains multiple mods patching different
     methods of `HKMC_GPM.odex` — coexisting cleanly with
     `projection.carplay-aa`, `enhanced.projection`, and `projection.ev-routing`.
   - `gen5w.launcher` touches ONLY 3 methods of `HKMC_GPM`:
     * `GalReceiver.start()` -> `HomeMap.start(this, mNativeGalReceiver)`
     * `GalReceiver.doStop(boolean)` -> `HomeMap.stop()`
     * `SensorSource.reportNightModeData(boolean)` -> `HomeMap.night(value)`
   - If another installed mod patches the EXACT same method body, NEMESIS
     LivePatch's `porter` detects the conflict during staging and cleanly
     aborts without corrupting `HKMC_GPM.odex`.

2. **Runtime Safety & Self-Disabling Failsafes:**
   - **Library lookup:** `HomeMap` loads
     `/data/nemesis/apps/gen5w.launcher/files/libaamap.so` first, falling back
     to `/data/data/com.gen5w.launcher/files/libaamap.so`. If missing or
     `UnsatisfiedLinkError`, it disables cleanly without crashing `HKMC_GPM`.
   - **Bounded vtable verification (`hook.c`):** Verifies `_ZTV24ServiceDiscoveryResponse`
     exact function pointer equality for `ByteSize()` and
     `SerializeWithCachedSizesToArray()` (expected slots 11 & 13 first, then
     bounded scan 2..18 stopping at first NULL) before calling `mprotect`.
   - **3-short-session circuit breaker:** Disables the second display until
     reboot if Android Auto disconnects 3 times in a row before lasting 30s
     (`sys.gen5w.aamap.short >= 3`).
   - **Settings lookup:** Reads NEMESIS Manager settings directly from
     `/data/nemesis/settings/gen5w.launcher`.

Building
--------
Run from repository root in Windows PowerShell 5.1:

    powershell -ExecutionPolicy Bypass -File scripts\build.ps1

Optional parameters:
- `-NdkPath` (or `$env:ANDROID_NDK_HOME`): Android NDK LLVM toolchain path
- `-OemDumpDir` (or `$env:GEN5W_OEM_DUMP`): local firmware dump folder
  containing `oem_apps/HKMC_GPM.odex`, `oem_apps/HKMC_GPM.apk`, and `framework/`
- `-NemesisRepo` (or `$env:NEMESIS_REPO`): local clone of `xwtk/hmg_nemesis`
- `-SkipLivePatch`: skip NDK/porter build on hosts without NDK or firmware dump
