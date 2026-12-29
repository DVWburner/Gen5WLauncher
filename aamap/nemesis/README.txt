@NAME@ v@VERSION@ - Optional NEMESIS 1.3 LivePatch Companion Add-on
Package ID: @PACKAGE_ID@

Requirements:
- Gen5W Theme Launcher (`gen5w.launcher`) installed
- NEMESIS 1.18+ with LivePatch (version=1.3 fingerprint packs)
  (Older NEMESIS 1.15-1.17.x will cleanly refuse this optional add-on while
  leaving `gen5w.launcher` and the car's OEM Live Map 100% functional.)

Install on head unit:
1. Extract this ZIP directly onto the root of a FAT32/exFAT USB drive
   (so NEMESIS.data and packages/@PACKAGE_ID@.zip sit at the USB root).
2. Insert the USB drive into the head unit and confirm the NEMESIS install prompt.
3. Configure toggles anytime in NEMESIS Manager -> Packages -> @NAME@ -> Settings:
   - Android Auto Home Map (`aamap_enabled`, default on)
   - High-Definition Map 1280x720 (`aamap_hd`, default on with 800x480 fallback)
   - Map Color Mode, Turn Card Layout, Auto-Start, and Auto-Refit

Coexistence & Safety:
- Uses NEMESIS LivePatch `engine=dex` (`porter`) with a zero-OEM-code
  fingerprint pack (`version=1.3`).
- Chains cleanly alongside non-overlapping HKMC_GPM mods such as
  `projection.carplay-aa`, `enhanced.projection`, and `projection.ev-routing`.
- If another mod patches the exact same HKMC_GPM method, LivePatch detects the
  conflict and aborts safely without modifying HKMC_GPM.odex or existing mods.
- Includes a 3-short-session circuit breaker: if Android Auto drops 3 times in
  a row before lasting 30 seconds, the second display disables itself until the
  next car restart so regular Android Auto keeps working normally.
