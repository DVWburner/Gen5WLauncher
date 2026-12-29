Gen5W Android Auto Home Map (`gen5w.aamap`)
===========================================

Optional, clash-safe NEMESIS `version=1.3` LivePatch companion add-on for
Gen5W Theme Launcher (`gen5w.launcher`).

Overview
--------
- `gen5w.launcher` stays `version=1.1` with zero system patches so it installs
  cleanly on ALL NEMESIS versions (1.15, 1.16.x, 1.17+, 1.18+). The car's OEM
  navigation map works out of the box in `live_map` cards without this add-on.
- `gen5w.aamap` is an OPTIONAL `version=1.3` NEMESIS LivePatch fingerprint-pack
  add-on (requires NEMESIS 1.18+ with LivePatch `version=1.3` support; older
  NEMESIS versions cleanly refuse installing this optional add-on while
  `gen5w.launcher` continues to work untouched).
- When installed alongside `gen5w.launcher`, `gen5w.aamap` announces a second
  (cluster) Android Auto display inside `HKMC_GPM` (`com.google.android.projection.sink`)
  and streams the phone's navigation map directly into `live_map` cards on the
  home screen via the `gen5w.aamap` Binder service (restricted to UID of
  `com.gen5w.launcher`).

Zero-OEM-Code Clean-Room Design
-------------------------------
- This repository contains ONLY clean-room Apache-2.0 source code:
  - `java/com/google/android/projection/protocol/HomeMap.java`
  - `native/hook.c` and `native/rewrite.h`
  - `stubs/` (empty compile-only interface signatures)
  - `nemesis/` (`NEMESIS.data.in`, KitKat `mksh` lifecycle scripts)
  - `tools/AamapPackDriver.java` (driver for upstream `xwtk/hmg_nemesis` `porter`)
- No OEM binaries, APKs, ODEXes, or proprietary code are committed to git.
- At build time, `scripts/build-aamap.ps1` uses upstream `xwtk/hmg_nemesis`
  `porter` (`Fp.convert` / `version=1.3` fingerprint pack format) against a
  local firmware dump to emit `fp/HKMC_GPM.zip` (structural hashes only, zero
  OEM method bodies), `fp/HKMC_GPM.ids`, `delta/HKMC_GPM.delta` (only our 3
  hook calls + `HomeMap` classes), and `ref/HKMC_GPM.res`.

Clash Failsafe & Coexistence with Other HKMC_GPM Mods
-----------------------------------------------------
1. **Install-Time Chaining & Conflict Safety (`engine=dex` / `porter`):**
   - `gen5w.aamap` declares `[patch.1]` on `/system/app/HKMC_GPM.odex` using
     `engine=dex` (NEMESIS LivePatch `porter`).
   - NEMESIS LivePatch automatically chains multiple mods patching different
     methods of `HKMC_GPM.odex` — `gen5w.aamap` coexists cleanly with
     `projection.carplay-aa`, `enhanced.projection`, and `projection.ev-routing`.
   - `scripts/preinstall.sh` scans `/data/nemesis/apps/*/NEMESIS.data` and logs
     any other installed mods targeting `HKMC_GPM` for visibility without
     blocking compatible chained mods.
   - `gen5w.aamap` touches ONLY 3 methods of `HKMC_GPM`:
     * `GalReceiver.start()` -> `HomeMap.start(this, mNativeGalReceiver)`
     * `GalReceiver.doStop(boolean)` -> `HomeMap.stop()`
     * `SensorSource.reportNightModeData(boolean)` -> `HomeMap.night(value)`
   - If another installed mod patches the EXACT same method body, NEMESIS
     LivePatch's `porter` detects the conflict during staging and cleanly
     aborts installing `gen5w.aamap` WITHOUT corrupting `HKMC_GPM.odex` or any
     existing mod. `gen5w.launcher` and the car's OEM Live Map remain 100% intact.

2. **Runtime Safety & Self-Disabling Failsafes:**
   - **Dual `libaamap.so` lookup:** `HomeMap` checks
     `/data/nemesis/apps/gen5w.aamap/files/libaamap.so` first, then falls back
     to `/data/data/com.gen5w.launcher/files/libaamap.so` and
     `/data/nemesis/apps/gen5w.launcher/files/libaamap.so`. If missing or
     `UnsatisfiedLinkError`, it disables cleanly without crashing `HKMC_GPM`.
   - **Bounded vtable verification (`hook.c`):** Before calling `mprotect`,
     `libaamap.so` verifies `_ZTV24ServiceDiscoveryResponse` exact function
     pointer equality for `ByteSize()` and `SerializeWithCachedSizesToArray()`
     (checking expected slots 11 & 13 first, then scanning bounded slots 2..18
     stopping at the first NULL terminator). If symbols or slots do not match
     unambiguously, it aborts BEFORE `mprotect` — never patching unknown memory.
   - **3-short-session circuit breaker:** If Android Auto disconnects 3 times
     in a row before lasting 30 seconds (`sys.gen5w.aamap.short >= 3`),
     `HomeMap` automatically disables the second display until the next car
     reboot so normal full-screen Android Auto is never disrupted.
   - **Cross-firmware reflection guard:** `HomeMap` wraps optional obfuscated
     `mUtils.cB()` reflection checks so `NoSuchMethodException` on other
     firmwares returns `false` cleanly instead of aborting wireless refit.
   - **Dual settings lookup:** Reads NEMESIS Manager UI settings from
     `/data/nemesis/settings/gen5w.aamap` first, with fallback to
     `/data/nemesis/settings/gen5w.launcher` (supporting both `aamap_enabled`/`aamap_hd`
     and legacy `aamap`/`aasharp` keys).

Building
--------
Run from repository root in Windows PowerShell 5.1:

    powershell -ExecutionPolicy Bypass -File scripts\build-aamap.ps1

Optional environment variables / parameters:
- `$env:ANDROID_NDK_HOME` (or `-NdkPath`): Android NDK LLVM toolchain path
- `$env:GEN5W_OEM_DUMP` (or `-OemDumpDir`): local firmware dump folder
  containing `oem_apps/HKMC_GPM.odex`, `oem_apps/HKMC_GPM.apk`, and `framework/`
- `$env:NEMESIS_REPO` (or `-NemesisRepo`): local clone of `xwtk/hmg_nemesis`
  (automatically cloned to `.build-tools/aamap-porter/hmg_nemesis` if omitted)
