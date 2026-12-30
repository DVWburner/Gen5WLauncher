# Changelog

## v0.6.9 — 2026-12-29

### Vehicle Controls Bug Fixes (Climate Air Intake & Individual Power Windows)
- **Climate Recirculate / Fresh Air Fix (`ClimateIntakeSpec`, `DirectCarServiceBridge`, `ThemeStoreHostTest`):**
  - Fixed `DATCFlag.INTAKE` (`11` / `0x0b`) Fresh Air / Recirculate OFF payload from invalid `2` (`BaseDisp.NO_USED`, ignored by the DATC ECU) to OEM-verified `0` (`INTAKE_REC_OFF`) with `set2 = -1` (`INVALID_VALUE`) and `setFrontClimateControl` fallback, matching `automotive.odex`, `DATCService`, `HKMC_EngineerMode`, and `HKMC_VoiceHandler`.
  - Reads live `getVRClimateStatus(11)` (`DATC_IntakeDisp`) before toggling so `climate_recirc_toggle` works reliably both `OFF -> ON` (`1`) and `ON -> OFF` (`0`), adds `climate_recirc_off` alias for `climate_fresh_air`, ignores `NO_USED(2)`/`INVALID(3)` sentinels when polling `climate.recirc`, and sets Fresh Air (`0`) during `climate_max_defrost`.
- **Individual Power Window Polarity Fix (`WindowCommandSpec`, `DirectCarServiceBridge`, `ThemeStoreHostTest`):**
  - Fixed inverted individual `C_*WindowCmdAVN` (`set_DrvWDW_Cmd_AVN`, `set_AstWDW_Cmd_AVN`, `set_RLWDW_Cmd_AVN`, `set_RRWDW_Cmd_AVN`) and BCM fallback codes to match OEM `BCMConstants$WindowCmdType`, `HKMC_EngineerMode` (`VRSunroof`), and `HKMC_VoiceHandler` (`FeatureVehicle`): `1 = MANUAL_DOWN`, `2 = MANUAL_UP`, `3 = OPEN_25P`, `4 = OPEN_50P`, `5 = AUTO_DOWN` (Full Down / Open), `6 = AUTO_UP` (Full Up / Close), keeping grouped `window_all_*` (`set_Window_ALL_UPDOWN` `4/1/0/2`, BCM `5/6/4/3`) unchanged and adding paired `window_left_*`/`window_right_*`/`window_front_*`/`window_rear_*` and `_up`/`_down` aliases.

### Theme Store v1.4 Multi-Screenshot Gallery & KitKat-Safe Demo Video Preview (In-Car Launcher)
- **Store Media Models, TLS Video Downloader & LRU Disk Cache (`StoreThemeListing`, `ThemeStoreClient`, `StoreThumbnailLoader`):**
  - Updated Store browse queries with `?includeMedia=true`, safely parsing `screenshots[]` and `previewVideo` with HTTPS URL validation (stripping non-HTTPS/unsafe URLs).
  - Added `downloadPreviewVideoToFile()` streaming over KitKat-hardened TLS 1.2 (`StoreTlsHelper`) with strict `6 MB` per-video cap, atomic `.part` writes with guaranteed error/cancel cleanup, and a `15 MB` SHA-256 keyed LRU disk cache under `cacheDir/store_videos/`.
- **In-Car Browse Badges, Screenshot Carousel & Local `VideoView` Demo Playback (`ThemeManagerActivity`, `ThemeStoreHostTest`):**
  - Store grid cards keep lightweight cover-only downloads while displaying compact `VIDEO` and `+N PHOTO(S)` badge pills when extra media is available.
  - Upgraded the Store detail modal to a `[Cover]` + `[Photo 1..N]` + `[Demo Video]` gallery with `<` / `>` navigation, scrollable slide pills, and on-demand photo loading.
  - Plays demo videos strictly from the local cached `.mp4` via muted, looping `VideoView` (never passing remote HTTPS URLs to KitKat `MediaPlayer`), with `▶ Play Demo` / `■ Stop Demo` controls, strict teardown on slide switch/close/pause/destroy, and graceful `OnErrorListener` fallback, covered by offline & live checks in `ThemeStoreHostTest`.

### Gen5W Studio (Windows WPF & macOS Avalonia — `v0.6.9`) Store v1.4 Media Upload, Snapshot Tray & Preview
- **In-Editor Snapshot Button & Upload Snapshot Picker (`ThemeSnapshotTrayService`, `MainWindow`, `UploadThemeDialog`):**
  - Added a **`📷 Snap`** button (with live per-theme badge count) right on the preview toolbar across both Windows and macOS Studio to capture labeled `1280×480` PNG snapshots as creators toggle pages, Day/Night, charging, drive, and Live Map states — persisted outside theme workspaces under `LocalAppData/Gen5WStudio/Snapshots/<themeId>/` (capped at 24 per theme with missing-file self-healing so `.zip` audits are never polluted).
  - Added a visual **Saved Editor Snapshots** picker inside `UploadThemeDialog` with one-click **Select All (up to 5)**, per-card Include checkboxes, **Cover** promotion, tray deletion / **Clear Tray**, and `#1–#5` gallery reordering seamlessly combined with **Snap Current** and **Add Image File...** under the live 95 MB upload meter.
- **Multi-Screenshot (`0–5`) & Demo Video (`0–1`) Uploads with Pure-C# Guardrails (`StoreMediaHelper`, `StoreMediaHelper.Wpf`, `StoreMediaHelper.Mac`, `ThemeStoreClient`, `UploadThemeDialog`):**
  - Added **Store Gallery & Demo Video (Optional)** to Upload Theme on both Windows and macOS: attach up to **5 extra screenshots** via **Snap Current Canvas** (`1280×480` PNG) or image file picker with automatic pure-C# downscale/compression (`> 1920×1080` or `> 4 MB` auto-resized via WPF / SkiaSharp to `<= 1920×1080` JPEG), plus an optional **Demo Video** (`.mp4`/`.mov` H.264/HEVC or animated `.gif`, `0.5s–15.5s`, `<= 20 MB`, normalized server-side to silent KitKat Baseline H.264 MP4 with zero bundled `ffmpeg`).
  - Added pure-C# PNG/JPEG magic+dimension checks, ISO BMFF (`mp4`/`mov`) & GIF duration/codec inspection, a live **95 MB** Cloudflare combined upload guard, and a **`keepExistingMedia`** checkbox on revision updates (`Revision > 1`) injected only into multipart `metadata` without mutating `manifest.json` inside the theme `.zip`.
- **In-Studio Store Gallery & Demo Video Playback (`ThemeStoreWindow`, `ThemeDetailDialog`, `StoreMediaSelfTest`, `WhatsNewTracker`):**
  - Added `▶ Video` and `+N Photos` card badges, interactive Cover / `Shot 1..N` / Demo Video gallery switching, inline muted looping `MediaElement` video playback on Windows (with temp `.mp4` cleanup) and cached default-player demo playback on macOS, refreshed **What's New** highlights, and added shared `StoreMediaSelfTest` verification to both Windows and macOS `--self-test`.

---

## v0.6.8 — 2026-12-29

### Bluetooth Audio Controls Fix (PR #19 — thanks `@GornyAlex`)
- **Direct Gen5W Bluetooth AVRCP Transport (`Gen5wBluetooth`, `NowPlayingController`, `AndroidManifest.xml`):**
  - Routes `media_play_pause`, `media_next`, and `media_prev` directly through Broadcom AVRCP (`IBluetoothAvrcpController`) with OEM `ModeManager` fallback so Bluetooth audio play/pause and track skipping work reliably on Gen5W head units.
  - Added `android.permission.BLUETOOTH` permission, cached unavailable service fallbacks, and locked down behavior with `Gen5wBluetoothTest` and `BluetoothControlsTest`.

### FM/HD Radio & SiriusXM Logos, Preset Navigation & Radio Mute (PR #15 — thanks `@GornyAlex`)
- **Station Logos, HD/SXM Metadata & Preset Stepping (`RadioArtwork`, `HdFeed`, `SxmFeed`, `Station`, `SatellitePresets`, `NowPlayingController`, `AndroidManifest.xml`):**
  - Displays FM/HD Radio and SiriusXM station artwork (including USB/head-unit logo sources with canonical-path symlink checks and recycled-bitmap guards), adds `com.hkmc.permission.ACCESS_RADIO`, enables preset next/prev navigation on radio/SXM sources, and adds the `sxm_info` Radio/SiriusXM diagnostic dialog action.
  - Keeps OEM radio interfaces (`stubs/com/hkmc/media/*`) strictly compile-only so zero `com/hkmc/` classes ever ship in `Gen5WLauncher.apk`.
- **Radio Mute Toggle & Live Speaker/Mute Glyphs (`UserMute`, `RadioAudio`, `RadioLevel`, `DirectCarServiceBridge`, `TelemetryModel`, `LayoutEngine`):**
  - Turns media play/pause buttons into a live **Mute / Unmute** control with Day/Night-aware speaker glyphs on radio/SXM sources, backed by `radio_user_mute` (OEM user-mute service with lock-free `RadioLevel` volume-drop fallback) and `audio.muted` telemetry.

### Quiet Mode Per-Driver Fader Fallback (PR #21 — thanks `@GornyAlex`)
- **Car Controls & Preset Quiet Mode (`QuietFader`, `QuietModeController`, `CarControlOverlayDialog`, `MainActivity`):**
  - Preserves stock OEM Rear Care / Quiet Mode when present and falls back automatically to a per-driver fader-based Quiet Mode via `MicomAudioManager` (`setFadeBalance`) with verified 1-step polling, saved fader restore, and a dedicated Audio Quiet Mode toggle in the Car Controls overlay (`QuietTest`).

### Per-Driver Phone Projection Full-Screen Toggle (PR #20 — thanks `@GornyAlex`)
- **Android Auto / CarPlay Split-Screen Switch (`ProjectionState`, `ProjectionWidth`, `ProjectionSwitch`, `ProjectionWidthDialog`, `SwitcherOverlayDialog`, `DirectCarServiceBridge`, `HomeSwitcher`):**
  - Adds a per-driver Phone Projection full-screen / split-screen toggle inside the Home Switcher overlay for supported Gen5W split-screen units (`ro.device.splitscreen=left_right`).
  - Enforces a **fail-closed PARK + stationary safety guard** on `projection_width` writes (read-only status works anytime; toggling refuses with zero writes while unparked, moving, or gear unknown, preventing mid-drive `HKMC_DiPO` CarPlay teardown) with full rollback protection (`ProjectionWidthTest`, `ProjectionSwitchTest`).

### Custom Clock Format & Speed-Linked Animation Rate (Resolves Issue #16 — thanks `@jkolton`)
- **Custom `SimpleDateFormat` & Uppercase Clocks (`ClockFormatter`, `WidgetSpec`, `LayoutEngine`):**
  - Added `clockFormat` (with `format` alias) and `clockUppercase` (with `uppercase` alias) on `clock` widgets, supporting single-line custom date/time patterns with safe `h:mm a` fallback on invalid patterns and live seconds ticking (`ClockAndAnimSpeedTest`).
- **Telemetry Speed-Linked `bgAnimAsset` FPS (`AnimSpeedSpec`, `BackgroundSpec`, `WidgetStyle`, `LayoutNode`, `AnimatedMediaLayer`, `BackgroundHostView`, `InteractiveCardFrame`, `LayoutEngine`, `TelemetryModel`):**
  - Added `animSpeedKey`, `animMinFps`, `animMaxFps`, and `animSpeedRange` on theme backgrounds, cards/panels (including `"day"` overrides), and frame-sequence `animIcon` widgets, linearly scaling playback rate (`0..30` FPS, pausing cleanly on the current frame at `<= 0.05` FPS) with automatic `speed`/`car.speed`/`speed_mph`/`speed_kmh` unit handling.
- **Gen5W Studio (Windows & macOS — `v0.6.8`) & AI Theme Context Parity (`ClockFormatHelper`, `ThemePackModels`, `ThemePackageService`, `StudioCanvasControl`, `MainWindow`, `PresetCatalog`, `AiThemeContextBuilder`, `WhatsNewTracker`):**
  - Added matching Clock Format / Uppercase & Speed-Linked Animation FPS inspector controls and live canvas preview across both Windows (WPF) and macOS (Avalonia), added the `sxm_info` action preset, synced **AI Context** JSON examples, and refreshed **What's New** highlights.

---

## v0.6.7 — 2026-12-29

### Embedded Live Map Widget (`live_map`), Smooth Swiping & Upgrade Migration
- **Car OEM Navigation & Android Auto Live Maps (`LiveMapView`, `PhoneMap`, `MapMeter`, `LayoutEngine`):**
  - Added the `live_map` widget supporting `mapSource` (`"auto"` default → Phone AA → Car OEM Nav → Fallback, `"car"`, or `"phone"`), streaming the car's OEM Navigation map out of the box and Phone Android Auto navigation via the built-in optional LivePatch.
  - Enforces fixed-bounds fallback rendering (`bitmapAsset` / `icon` with `scaleType`: `"cover"` or `"fit"`) so neighboring tiles never shift or resize when maps connect or disconnect.
  - Added GPU hardware 4×5 `ColorMatrix` map tinting (`phoneColorMatrix`, `phoneDayColorMatrix`, `carColorMatrix`, `carDayColorMatrix` — zero per-frame CPU overhead) and soft-edge PNG alpha masks (`mapMask`, `mapMaskCar`), plus smart `preset: "map"` tap routing and local `map.active` / `map.source` sensors (`visibleWhen` support).
- **Smooth Page Swiping, Animation Cache Cap & Activity Migration (`SwipeHold`, `AnimatedMediaLayer`, `HorizontalPagerView`, `PreferredHomeHelper`, `AndroidManifest.xml`):**
  - Added `SwipeHold` to pause live map/card/background animations while swiping pages and capped `AnimatedMediaLayer` frame decoding caches at 4 MB for KitKat memory safety.
  - Renamed the Home activity to `com.android.launcher3.view.Launcher` with a `.MainActivity` alias and automatic `PreferredHomeHelper` upgrade migration so OEM Navigation binds seamlessly without breaking existing Default Home setups.

### In-Theme Day / Night Theming (Resolves Issue #8)
- **Hardened Display / Headlight Sensor & In-Place Swapping (`CarLight`, `CarLightDebouncer`, `BackgroundSpec`, `LayoutNode`, `WidgetStyle`, `LayoutEngine`):**
  - Monitors the car's OEM display mode (`IVideoSetupService`) off the UI thread with a **4-second tunnel/underpass debounce** on automatic flips (while boot reads, manual OEM Day/Night settings, and NEMESIS Manager `pagelook` overrides apply immediately).
  - Added `"day"` overrides on any panel or widget (`bitmapAsset`, `icon`, `style` colors, `bgBitmapAsset`, `bgAnimAsset`, `bgDimAlpha`, `mapMask`, `mapMaskCar`) and `background.day` overrides — all applied **in place** without rebuilding the layout hierarchy or disconnecting active `live_map` streams.
  - Added local `car.day_mode` (`DAY` / `NIGHT`) telemetry and `visibleWhen` state literals (`DAY`, `NIGHT`, `PHONE`, `CAR`, `NONE`).

### Gas / ICE & N-Series Performance Telemetry (Thanks to Brandon's US Elantra N Captures!)
- **18 Demand-Gated ICE & N-Series Sensors (`IceEngineNormalizer`, `DirectCarServiceBridge`, `HomeSwitcher`, `LayoutEngine`):**
  - Added `engine.rpm` (`b[1..2]` big-endian RPM), clean-room barometric boost (`engine.boost_psi` with optional `bar` / `kPa` unit overrides), `engine.power_hp`, `engine.torque_lbft`, `engine.g_long`, `engine.g_lat`, `engine.oil_temp` & `engine.coolant_temp` (auto °C / °F with quiet-gap hold), `engine.drive_mode` (`NORMAL`, `SPORT`, `ECO`, `CUSTOM 1`, `N`, `CUSTOM 2` — filtering transient OEM code `15`), `engine.running`, `engine.mil`, `engine.oil_status`, plus HSCAN `fuel.level`, `fuel.disp_level`, `fuel.range` (auto mi / km), `fuel.avg_economy`, `fuel.low_warn`, and `gear.position` (`P` / `R` / `N` / `D`).
  - Strictly demand-gated so pure EV themes pay zero CPU/IPC overhead.
  - Added a built-in **ICE Test** live diagnostic screen (`IceTestOverlayDialog` in `ThemeManagerActivity`) and `IceEngineNormalizerTest` host unit suite.

### Unified NEMESIS `version=1.3` Package & Store Icon
- **Single-Package Distribution (`nemesis/NEMESIS.data.in`, `nemesis/icon.png`, `scripts/build.ps1`):**
  - Consolidated into a unified `gen5w.launcher` NEMESIS `version=1.3` package featuring `favicon=icon.png` for the NEMESIS Store, an optional (`optional=1`) zero-OEM-code `porter` fingerprint LivePatch (`[patch.1]`) for Android Auto Home Map, and **9 NEMESIS Manager settings** (`pagelook`, `mapmeter`, `aamap_enabled`, `aamap_hd`, `aalook`, `aaplace`, `aarate`, `aaauto`, `aarefit`).
  - *Compatibility:* Requires **NEMESIS 1.17+** (and **NEMESIS 1.18+ LivePatch** for the optional Android Auto Home Map patch; OEM Car Navigation `live_map` works without LivePatch).

### Gen5W Studio (Windows & macOS — `v0.6.7`)
- **Full Live Map, Day/Night & ICE Parity (`PresetCatalog`, `ThemePackModels`, `ThemePackageService`, `StudioCanvasControl`, `MainWindow`, `AiThemeContextBuilder`, `WhatsNewTracker`):**
  - Expanded to **134 telemetry sensors**, added `+ Live Map` widget creation with **7 built-in GPU tint presets**, custom 20-float ColorMatrix & mask editors, live Day/Night & Live Map simulator controls, full `background.day` and node `"day"` override editors, referenced asset bundling/pruning for day & map assets, upgraded copy-paste **AI Context** specification, and refreshed **What's New** highlights across both Windows (WPF) and macOS (Avalonia).

---

## v0.6.5 — 2026-12-26

### EV Utility Mode Control & Live Status
- **Native EV Utility Mode Commands & Status (`UtilityModeSpec`, `DirectCarServiceBridge`, `TelemetryModel`, `LayoutEngine`, `MainActivity`, `AppLauncher`):**
  - Added `utility_mode_toggle`, `utility_mode_on`, and `utility_mode_off` car commands wired directly to OEM `IHEVService.setUtilModeSet(int)` (`2 = ON`, `1 = OFF`) with live `VCU_UTILMODUSMSTA` (`0x50`) polling, `VCU_UTILMODWRNMSGSTA` (`0x51`) refusal detection, and post-pulse VCU status feedback toasts.
  - Enforces fail-closed PARK (`gear.park == 1`) and EV READY (`VCU_RDY == 1`) safety preconditions before engaging Utility Mode.
  - Added the `hv.utility_mode` binary telemetry sensor (`ON` / `OFF`) with active-state widget highlighting and `visibleWhen` rule support, locked down with host unit tests in `ThemeStoreHostTest` and `VisibilityRuleEvaluatorTest`.
- **Gen5W Studio (Windows & macOS) Parity (`PresetCatalog`, `StudioCanvasControl`, `MainWindow`, `AiThemeContextBuilder`):**
  - Added **Utility Mode (Toggle)**, **Utility Mode ON**, and **Utility Mode OFF** presets under **LIVE CAR CONTROLS — EV & CHARGING**, the `hv.utility_mode` sensor (**113 sensors total**), the **Utility Mode Active** visibility quick preset, live Utility Mode simulation on both Windows and macOS Studio, and synced AI Theme Context documentation.

---

## v0.6.4 — 2026-12-26

### Hybrid (HEV / PHEV) Fuel Economy Sensors (PR #11 — thanks `@GornyAlex` & Issue #14)
- **Demand-Gated HEV Fuel Economy (`HybridEconomy`, `DirectCarServiceBridge`, `HomeSwitcher`, `TelemetryModel`, `LayoutEngine`):**
  - Added optional demand-gated `HEVManager$HEVFlag` polling (`hev.average`, `hev.secondary`, `hev.secondary_label`) with 3.5-second staleness expiry and zero overhead on pure EVs.
  - Supports all four HKMC native `AVG_FCU` unit codes (`0 = km/L`, `1 = L/100km`, `2 = US MPG`, `3 = UK MPG`) automatically, plus optional widget `unit` overrides (`km/L`, `L/100km`, or `MPG`) via `HybridEconomy.formatForUnit` / `parseNumeric`.

### Conditional Show/Hide Rules & Button-Only Pages (Issues #9 & #10)
- **Conditional Visibility Rules (`VisibilityRuleEvaluator`, `LayoutNode`, `LayoutEngine`):**
  - Added `visibleWhen` and `hideMode` (`"hidden"` → `INVISIBLE` default to prevent layout jitter while driving; `"collapse"` → `GONE`) to both widgets and panels.
  - Built a zero-reflection, KitKat-safe recursive-descent expression parser supporting `&&`/`AND`, `||`/`OR`, `!`/`NOT`, parentheses, comparisons (`==`, `!=`, `>=`, `<=`, `>`, `<`), raw/display matching, and bare truthy telemetry checks; malformed or empty rules fail safely to visible.
- **Button-Only / Non-Swipeable Pages (`PanelSpec`, `HorizontalPagerView`):**
  - Added `swipeEnabled` (default `true`) on pager pages. Setting `swipeEnabled: false` excludes sub-pages from touch swipe loops, `next`/`prev` page navigation, and page indicator dots/tabs while still allowing direct navigation via `goto_page` (and letting drivers swipe back cleanly without getting trapped).

### Automatic Car Distance & Speed Units (Issue #4 Follow-Up)
- **Vehicle-Controlled `mi` / `km` Display (`DirectCarServiceBridge`, `DistanceUnitNormalizer`, `LayoutEngine`):**
  - Reads the car's live distance/speed unit (`distance.unit`: `"mi"` or `"km"`) via OEM `IUSMService.getDistanceSpeedUnit()` with `IBCMService` / `ITM_HSCANService` fallbacks.
  - Displayed speed, odometer, EV range, `gear_speed`, and `ev_hero` odometer widgets (including suffixes, templates, and explicit gauge `minValue`/`maxValue` bounds) automatically follow the car's live `mi`/`km` setting while preserving explicit unit keys (`speed_mph`, `speed_kmh`, etc.) inside `visibleWhen` rule thresholds.

### Vehicle Control & CarPlay Media Fixes (Issues #12 & #13)
- **All-Windows Up/Down Polarity Fix (`DirectCarServiceBridge`, `WindowCommandSpec`):**
  - Fixed inverted `set_Window_ALL_UPDOWN` and BCM fallback codes so `window_all_open` sends `4` (BCM `5`, Full DOWN) and `window_all_close` sends `1` (BCM `6`, Full UP), matching hardware-verified `Gen5WDigitalControlApp` behavior and locked down with unit tests in `ThemeStoreHostTest`.
- **Climate Sync Control Fix (`DirectCarServiceBridge`, Issue #12):**
  - Fixed inverted MICOM `SyncSet` (flag `22`) write polarity (`2 = ON`, `1 = OFF`), queried live `callDatcStatus(22)` before toggling `climate_sync_toggle`, and preferred `setFrontClimateControl` with `setVRClimateStatus` fallback.
- **CarPlay Media Timer & Controls Fixes (`NowPlayingNormalizer`, `NowPlayingController`, Issue #13):**
  - Raised `interpolatedElapsedMs()` cap so CarPlay `media.elapsed` no longer freezes after 3.5 seconds between broadcasts, ignored `-1` sentinels so `media.duration` is not wiped blank, and reset stale `timeInvisible` flags on new tracks.
  - Hardened `RemoteMediaSlot` (`IRemoteCarPlayService`) with an explicit `com.daudio.app.dipo` package hint, off-UI-thread execution with bind timeout and fallback cooldown, raw `IBinder.transact` fallback, and removed blind optimistic pause flipping on CarPlay/track sources.

### Gen5W Studio (Windows & macOS) Upgrades (`v0.6.4`)
- **First-Run "What's New" Dialog (`WhatsNewTracker`, `WhatsNewDialog`):**
  - Added a version-tracked first-run What's New dialog on both Windows (WPF) and macOS (Avalonia) persisted once per version in `settings.json` (automatically suppressed during `--self-test`).
- **Full Schema & Live Preview Parity (`MainWindow`, `StudioCanvasControl`, `VisibilityRuleEvaluator`, `PresetCatalog`, `AiThemeContextBuilder`):**
  - Added `Swipeable` page toggle, `Show When` quick presets + custom rule editor + `?` help dialog + `Hide Mode` selector, live ghost/collapse canvas preview, `hev.*` fuel economy sensors, and synced AI Theme Context documentation.

---

## v0.6.3 — 2026-12-10

### Automatic Car °C / °F Temperature Unit Preference
- **Vehicle-Controlled Temperature Display (`LayoutEngine`, `TemperatureNormalizer`, `app/assets/packs/default/layout.json`):**
  - All temperature sensors (`outside_temp`, `outside_temp_f`, `outside_temp_c`, `hv.battery_temp_min`, `hv.battery_temp_min_c`, `hv.battery_temp_min_f`, `climate.driver_temp`, `climate.passenger_temp`, and `ev_hero`) now automatically follow the car's live °C / °F unit setting (`climate.temp_unit`), overriding hardcoded `_c`/`_f` sensor aliases or `"°C"`/`"°F"` widget unit strings while preserving degree-only (`"°"`) styling and 100% backwards compatibility with existing themes.
  - Temperature `progress_bar` and `soc_ring` widgets automatically scale authored °C / °F `minValue` / `maxValue` bounds to match the car's active unit so bars and gauges fill accurately on every vehicle.
- **Gen5W Studio (Windows & macOS) Parity (`PresetCatalog`, `StudioCanvasControl`, `AiThemeContextBuilder`):**
  - Updated Studio's temperature sensor labels and default units to clearly reflect automatic car °C / °F behavior (keeping all legacy sensor aliases selectable), aligned Windows & macOS canvas simulation previews to follow the Studio °C / °F toggle across all temperature widgets, and updated **AI Context** guidance.

### Safety & Layout Fixes (PR #6 & PR #7 — thanks `@ianpf`)
- **Fail-Closed PARK Safety Check for Trunk & Charge Door (`DirectCarServiceBridge`, PR #6):**
  - Refuses `trunk_*` and `charge_door_*` commands whenever `gear.park` cannot be confirmed as `"1"` (PARK), instead of allowing commands when the initial park reading is missing or null.
- **Clock `textAlign` Support (`LayoutEngine`, PR #7):**
  - Honors `style.textAlign` (`left`, `center`, `right`) on `clock` widget time and date labels inside stretched `flex_col` panels.

---

## v0.6.2 — 2026-12-10

### Per-Driver Profile Theme Switching
- **Built-in Car Profile Detection (`DirectCarServiceBridge`, `DriverProfileNormalizer`):**
  - Polls the OEM `com.hkmc.userprofile` (`IUserProfileService`) Binder service every 1.5s to detect **Driver 1**, **Driver 2**, and **Guest** (including custom driver names), safely ignoring transient boot / `isNoUserState` states and HKMC unknown sentinels.
  - Added `profile.name` and `profile.id` telemetry sensors to both the in-car launcher and Gen5W Studio (Windows & macOS) (**109 sensors total**).
- **Opt-In Per-Profile Themes (`ThemePackManager`, `MainActivity`, `ThemeManagerActivity`):**
  - Added a **`Per-Profile: OFF / ON (<Profile Name>)`** toggle in the **Gen5W Themes** toolbar (`OFF` by default so single-driver setups remain unchanged).
  - When enabled, applying a theme saves it to whichever driver profile is currently active; switching profiles at startup or mid-drive automatically hot-reloads that driver's assigned theme within ~1.5s (with graceful fallback to `bundled:default` if a previously assigned pack was uninstalled).

### Off-Screen Battery Preconditioning Keepalive & Grid OOM Hardening (PR #5 — thanks `@ianpf`)
- **Dedicated Conditioning Keepalive Thread (`HomeSwitcher`, `DirectCarServiceBridge`):**
  - Moved the 5-second battery preconditioning route keepalive, end-detection, and 2/5-minute activation timeout onto a dedicated `home-switcher-conditioning` background thread so preconditioning remains active when switching away from the launcher to CarPlay, Android Auto, or other apps.
- **Grid Track OOM Cap (`PanelSpec`):**
  - Capped grid `rows` and `columns` at `24` (`MAX_GRID_TRACKS`) to prevent UI-thread `OutOfMemoryError` crashes from malformed or oversized theme grid values.

---

## v0.6.1 — 2026-12-03

### Dynamic Shortcuts (`launch_search`) — Launch Unknown, NEMESIS & Future Apps
- **Smart / Fuzzy App Search (`AppSearchMatcher`, `AppLauncher`):**
  - Added the new `launch_search` tap action so theme creators can target NEMESIS apps, sideloaded APKs, or future apps that Studio has never seen before — using any human-friendly string in the **Cmd / App Search** field:
    - App display name: `Battery Watchdog`
    - Partial keyword: `precondition`
    - NEMESIS package ID: `plex.nemesis`
    - Android package name: `com.paytondev.precondition`
    - Comma-separated fallbacks: `Precondition, Battery Warmup, com.paytondev.precondition`
    - Driver-bindable custom slot: `slot:1` (or `slot:my_app`)
  - **Headunit Matching & Ranking Logic:** When tapped on the car, the launcher scans all installed NEMESIS packages (`/data/nemesis/apps`), HMG-API mods, Android launcher activities, and OEM shortcuts on that specific vehicle and ranks candidates in strict priority order:
    1. Exact Android package name, `package/class`, NEMESIS package ID, or stock ID
    2. Exact app display name (case-insensitive)
    3. Exact compact match (ignoring spaces, dashes, underscores, and dots — e.g. `batterywatchdog` matches `Battery Watchdog`)
    4. Starts-with match on app name, NEMESIS ID, or package
    5. Substring / contains match
- **On-Car App Picker, Custom Slots, Tile Text Customization & Long-Press Rebinding (`CustomAppBindings`, `AppDrawerOverlay`, `LayoutEngine`, `MainActivity`):**
  - **Custom Slots (`slot:1`, `slot:2`, etc.):** The first time a driver taps a slot button in the car, an on-car App Picker opens showing all installed NEMESIS, Android, and OEM apps and saves their selection locally on the headunit.
  - **Auto-Matching Tile Text & `Edit Tile Text`:** Picking an app automatically updates the tile's text to match the selected app, and an **Edit Tile Text** button at the top of the picker lets drivers enter custom text, match the app name, or keep the theme's default text.
  - **`Revert to Default` / `Clear Slot`:** A top-bar button in the picker restores both the theme's original default action and original tile text with one tap.
  - **Unmatched Fallback & Long-Press Anytime:** If a `launch_search` query doesn't match anything installed on the car, the headunit automatically offers the App Picker; holding down any `launch_search` button opens the picker anytime to rebind, rename, or revert.
- **Gen5W Studio (Windows & macOS) Presets, `?` Help Popup & `media.art` Inspector Fix:**
  - Added **Launch App (Search by Name / ID / Package)** and **Custom App Slot (Pick on Car)** action presets, synced **AI Context** docs, and added a **`?`** help button next to the **Cmd / App Search** field that opens an in-app guide explaining the matching logic and slot workflow.
  - Fixed the Studio Inspector hiding **Telemetry Sensor** on `image` and `icon` widgets so `media.art` and `media.playing` can be assigned directly, and relabeled the icon picker to **Fallback Icon / Picture (shown when no album art)** when `media.art` is selected.

---

## v0.6.0 — 2026-12-03

### Universal "Now Playing" Metadata, Live Album Art & Media Transport
- **Multi-Source OEM Media Broadcast Engine (`NowPlayingNormalizer`, `NowPlayingController`):**
  - Captures live track metadata, playback state, elapsed/total duration, and cover art across **Apple CarPlay**, **Android Auto**, **Bluetooth Audio**, **FM / AM / HD / DAB Radio**, **SiriusXM**, **USB / My Music / iPod / Disc**, **Sounds of Nature**, **Baidu CarLife**, regional OEM streaming sources, and standard Android/Spotify media broadcasts.
  - Honors OEM `Launcher_WP3` `update_key` bitmasks so partial `timeupdate` ticks never overwrite title, artist, play state, or album artwork, and smoothly interpolates `media.elapsed` / `media.progress` every second while playing.
  - Automatically requests fresh metadata (`com.hkmc.request.widgetupdate`) on launcher resume and decodes `artwork_raw_image` / `artwork_uri` off the UI thread (`<= 320x320` with byte-hash deduplication).
- **10 New Media Telemetry Sensors & 4 Media Transport Actions (`LayoutEngine`, `DirectCarServiceBridge`, `AppLauncher`):**
  - Sensors: `media.title`, `media.artist`, `media.album`, `media.source`, `media.state`, `media.playing`, `media.elapsed`, `media.duration`, `media.progress`, and `media.art` (total **107 sensors**).
  - Actions: `media_play_pause`, `media_next`, `media_prev`, and `media_open`, routed natively to the active OEM `IRemote*Service`, `BluetoothAvrcpController`, `AudioManager`, or `HomeSwitcher` root key injection fallback.
  - **KitKat-Safe Rounded Album Art & Dynamic Play/Pause Swapping:** `kind: "image"` bound to `media.art` renders rounded cover art with automatic fallback to `icon` (e.g., `icons/disc.svg`); `kind: "icon"` bound to `media.playing` (or `media_play_pause`) automatically swaps `play.svg` ↔ `pause.svg`.
  - Added 5 built-in vector SVG icons (`play.svg`, `pause.svg`, `skip_prev.svg`, `skip_next.svg`, `disc.svg` — **33 total**).

### Redesigned Stock Showcase Theme ("Obsidian Circuit EV")
- Replaced the built-in default `layout.json` with a full-bleed `1920x720` (`showSystemBar: false`, `animated_aurora`) showcase featuring a driver-side smoked-glass shortcut rail, 3-page workspace (`Home`, `EV & Tires`, `Apps & Themes`) with bottom capsule tabs, composable Now Playing + Volume card, dual-zone climate controls, live EV range/`soc_ring`/power-draw bars, 4-corner TPMS grid, compact Mini Player strip, and Rear View Monitor card.

### Gen5W Studio — Composable Now Playing Widgets & macOS Apple Silicon Port (`v0.6.0`)
- **Break-Apart Now Playing Presets (`PresetCatalog`, `MainWindow`):**
  - Added **`+ Now Playing`** (full card) and **`+ Mini Player`** (compact horizontal strip) built entirely out of standard nested `panel`/`image`/`text`/`progress_bar`/`icon` nodes so creators can inspect, customize, or break apart every element.
  - Added a live **`Media`** simulation toggle in the Studio toolbar (toggles procedural rounded album art preview, `PLAYING`/`PAUSED` metadata, progress fill, and `play.svg` ↔ `pause.svg` swapping) and synced all new sensors, icons, and actions into **AI Context**.
- **Native macOS Studio (`Gen5WStudio.Mac`):**
  - Added full Avalonia macOS (`osx-arm64`) port of Gen5W Studio with full canvas preview, simulation controls, Theme Store integration, and `.app` release packaging.

### Vehicle Telemetry, Home Button & NEMESIS Fixes
- **Fixed Swapped Left/Right TPMS Tire Pressure PSI (`DirectCarServiceBridge`):**
  - Corrected CAN-FD `0x03A1` byte order to `FL, FR, RL, RR` to match the vehicle instrument cluster without requiring any theme edits.
- **Fixed Top-Bar On-Screen Home Button While CarPlay / Android Auto Is Connected (`HomeBlockReceiver`, `AndroidManifest.xml`):**
  - Registered the OEM `com.hkmc.intent.action.HOME_KEY` / projection home-key receiver so tapping the on-screen status bar Home button reliably returns to Gen5W Launcher even when CarPlay or Android Auto is active.
- **Expanded Gen 0 EV (`AEPEEV` / Legacy CAN) Telemetry & TPMS Fallbacks (`DirectCarServiceBridge`, `usb-sensor-diag`):**
  - Added fallback polling for legacy Gen 0 EV models where CAN-FD `0x03A1` or Gen2 `IHEVService` methods differ, plus a standalone USB diagnostic script (`usb-sensor-diag/`).
- **NEMESIS Upgrade Data Preservation & Release Cleanup (`preuninstall.sh`, `scripts/release.ps1`):**
  - Added `/data/gen5w_launcher/upgrade_backup` in `preuninstall.sh` so standalone NEMESIS upgrades (both `<= 1.16.x` and LivePatch `1.17.2+`) preserve installed Theme Store themes and user preferences.
  - Added `scripts/release.ps1` and auto-pruning in `scripts/build.ps1` so `dist/` stays clean with only current release artifacts.

---

## v0.5.0 — 2026-11-23

### Standalone Native NEMESIS Architecture (Zero HMG-API Dependency)
- **Removed `HMG-API` Dependency 100% (`nemesis/NEMESIS.data.in`, `scripts/build.ps1`, `HomeSwitcher`, `DirectCarServiceBridge`):**
  - Packaged `Gen5WLauncher` as a standalone native **NEMESIS `1.1`** `type=application,service` package (`id=gen5w.launcher`, no `depends=hmgapi`), allowing users to run Gen5W Launcher alongside any other head unit mods without HMG-API conflicts.
  - Replaced all `HmgApi` client/IPC calls and build-time references with direct Gen5W OEM Binder services (`IHEVService`, `ITM_HSCANService`, `IBCMService`, `IDATCService`, `IClusterService`, `IRegulationManager`, `IModeService`, `ISoundService`), pure Java JSON stubs (`SimpleJsonParser`), and direct USB safety mount scanning (`UsbSafetyMonitor`).
  - Added automatic seamless migration from `v0.4.x` (`hmgapi.gen5w-launcher`) in `nemesis/scripts/preinstall.sh` + `HomeSwitcher.restoreUpgradeBackupIfNeeded()`: backs up existing downloaded themes and preferences before cleanly removing the legacy HMG-API mod, restores ownership/SELinux context after APK installation, and preserves active Default Home & Failsafe state across upgrades.
  - Added an in-app **Auto-Activate on Cold Boot** toggle (`SET_AUTO_BOOT`) inside Default Home / Failsafe and native `/data/nemesis/apps/*/NEMESIS.data` `[app.*]` discovery in the All Apps drawer (while opportunistically listing legacy HMG-API apps if present).

### Vehicle Telemetry & Car Control Fixes
- **Fixed EV Energy Flow Sensors (`DirectCarServiceBridge`):**
  - Implemented exact OEM `HKMC_TAppEV3` (`IHEVService` Gen2 CAN-FD & Gen1 EV) energy formulas for `energy.drivetrain_kw` (signed kW), `energy.climate_kw`, `energy.electronics_w`, and `energy.care_kw`.
- **Live Tire Pressure PSI + Parked Status Fallback (`DirectCarServiceBridge`, `LayoutEngine`):**
  - Implemented live per-wheel PSI decoding directly from CAN-FD `0x03A1` (`TPMS_01_200ms_1`) via `ITM_HSCANService.getOneTimeServiceData()` (`FR`/`FL`/`RR`/`RL`), supporting `"psi"`, `"bar"`, and `"kPa"` `unit` formatting.
  - While parked before TPMS RF wheel sensors wake up, `tyre.*_psi` automatically falls back to tire status (`"OK"` / `"LOW"`) instead of staying blank or failing.
- **Direct Binder EV & Cabin Controls (`DirectCarServiceBridge`):**
  - Migrated `hv.soc`, `odometer`, `hv.conditioning`, `hv.conditioning_failure`, `hv.v2l_active`, `hv.plug_state`, `hv.health`, `hv.battery_temp_min` (`IClusterService` callback), `battery12v.*`, `driving.restricted`, `charge_door`, `wheel_heat_toggle`, and battery preconditioning keepalive state machine directly onto OEM Binder APIs.

### Gen5W Studio — Referenced-Asset Packaging & Unused File Pruning (`v0.5.0`)
- **Excluded Unreferenced Workspace Assets from `.zip` Bundles & USB Exports (`ThemePackageService`, `PackWorkspaceService`, `UploadThemeDialog`):**
  - **Save Safe Theme `.zip` / Upload to Theme Store** (`BuildSingleThemeZip` & `AuditWorkspaceTheme`) and **Export to USB / Save Theme Copy** (`CopyReferencedThemeToDirectory`) now package **only** assets actively referenced by `layout.json` and the active `background.type`.
  - Prunes inactive background asset fields and stale widget icon fields on export, and adds a **Clean Unused** button inside **Upload / Package Theme**.
  - Updated bundled NEMESIS USB installer (`gen5w-launcher-nemesis.zip`) and `NemesisInstallerService` to `v0.5.0` standalone (`packages/gen5w.launcher.zip`), hardened bitmap decoding in `StudioCanvasControl`, and updated `--self-test` verification.

---

## v0.4.10 — 2026-11-20

### Gen5W Studio — Referenced-Asset Packaging & Unused File Pruning
- **Excluded Unreferenced Workspace Assets from `.zip` Bundles & USB Exports (`ThemePackageService`, `PackWorkspaceService`, `UploadThemeDialog`):**
  - Previously, trying multiple static wallpapers (`media/*.jpg`), converting multiple animated video/GIF loops (`anim/backdrop_HHmmss/*`), testing custom fonts/images, or seeding the 28 starter icons (`icons/*.svg`) left all unused files in the workspace folder and packaged *every* file into the final `.zip` and USB folder.
  - Added full layout-tree & active-backdrop asset dependency resolution (`ThemePackageService.CollectReferencedAssets` & `PruneInactiveFieldsForRelease`):
    - **Save Safe Theme `.zip` / Upload to Theme Store** (`BuildSingleThemeZip` & `AuditWorkspaceTheme`) and **Export to USB / Save Theme Copy** (`CopyReferencedThemeToDirectory`) now package **only** the assets actively referenced by `layout.json` and the active `background.type` (automatically excluding old wallpapers, unused `anim/*` frame directories, unused fonts, and unused icons).
    - Inactive background asset properties (e.g. a leftover `framesDir` after switching `background.type` to `bitmap` or `animated_aurora`) and stale icon fields on non-icon widgets are automatically pruned from the exported `layout.json`.
    - Added a **Clean Unused** button and skipped-file summary inside the **Upload / Package Theme** audit panel so creators can also optionally delete unused custom assets from their local workspace folder on disk.

---

## v0.4.9 — 2026-11-20

### Bug Fixes
- **Fixed `-40°F` Ambient Temperature Bug on Celsius (`°C`) Vehicles & Cross-Unit HVAC Conversion (`TemperatureNormalizer`, `DirectCarServiceBridge`, `HomeSwitcher`, `TelemetryModel`, `LayoutEngine`):**
  - On Celsius Gen5W vehicles (Canada, Europe, UK, Australia, Korea, or vehicles set to `°C`), Hyundai's `DATCService` leaves the unused `DATC_AmbientTempF` CAN byte at `0x00` and computes `0 - 0x28 = -40.0°F` while `getAmbientTempC()` holds the real ambient temperature (e.g. `14.0°C`).
  - Added hardware-verified `getAmbientTempStateF()` + `getTempUnit()` inspection in `DirectCarServiceBridge` and multi-layer normalization (`TemperatureNormalizer`) in `HomeSwitcher` and `TelemetryModel` (including raw `HMG-API` readings) so `14°C` accurately converts to `57°F` across all `°F` themes and `weather_badge` widgets (and symmetrically for `°C` themes on `°F` cars, while still preserving genuine `-40°` readings).
  - Fixed `climate.driver_temp` and `climate.passenger_temp` in `LayoutEngine` so themes specifying an explicit `°F` or `°C` unit override automatically convert from the vehicle's native HVAC unit (`21.5°C -> 71°F`, `72°F -> 22°C`).

---

## v0.4.8 — 2026-11-20

Major feature, stability, telemetry, and Studio upgrade since `v0.3.9`.

### Highlights
- **Native Android Home Picker Restored (`HomeSwitcher` & `PreferredHomeHelper`):**
  - Pressing the physical **HOME** button after installing `Gen5WLauncher` brings up Android 4.4.2's native *"Select a Home app"* (`Launcher` vs `Gen5W Home` — *Just once* / *Always*) dialog.
  - Selecting **`Gen5W Home` -> `Always`** is automatically detected and persisted across power cycles, cold boots, and NEMESIS updates without overwriting `packages.xml` back to Stock Home on shutdown.
  - Added a 1-tap **"Choose Default Home App (System Prompt)"** button inside **Default Home / Failsafe** (`PROMPT_CHOOSER`).
- **100 ms Unified Direct-Binder Vehicle Telemetry & Car Controls (`DirectCarServiceBridge`, `CarControlOverlayDialog`):**
  - Expanded live vehicle telemetry to **97 sensors** across `BCM`, `DATC`, `HSCAN`, `HEV`, `Audio`, and `HMG-API` with fast `100 ms` polling for driving/climate/door/window states and isolated background polling for slow/blocking readings.
  - Added in-theme **Car Control** actions (`car_cmd`) and an interactive **Car Control Console** overlay for climate/HVAC presets, dual-zone temp steppers, fan & vent modes, seat heat/ventilation, steering wheel heat, defoggers, door locks, power trunk/hatch, charge door, battery preconditioning, audio volume/mute, and windows/sunshade.
  - Corrected Gen5W window travel polarity and full-auto travel codes (`5 = Full Up`, `6 = Full Down`, `4 = 50% Half`, `3 = 25% Vent`, `1/2 = Inch Up/Down`) plus `All_Window_Req(1)` / `All_Sunroof_Req(1)` / `All_PTGCNTL_Req(1)` VR TX signal enabling.
  - Hardened car command execution with per-command `1.8s` timeouts, duplicate in-flight guards, and self-healing worker pools so unsupported vehicle features never block subsequent taps.
- **Long-Running Charging / V2L & IPC Stability Fixes:**
  - Fixed a critical Android 4.4 KitKat `LocalServerSocket.accept()` file-descriptor leak (`libcore.io.Libcore.os.close(fd)`) that previously exhausted socket FDs during extended charging or V2L sessions.
  - Replaced unbounded thread creation in `SwitcherClient` and `HomeSwitcher` with bounded `ThreadPoolExecutor` pools, non-overlapping status polls, and timeout-guarded `runCommandCapture` subprocess readers.
  - Removed false-positive missing-PID watchdog trips when Android reclaims the backgrounded launcher during CarPlay/Android Auto or navigation.
- **In-Car Theme Store Enhancements (`ThemeManagerActivity`, `StoreTlsHelper`):**
  - Added a creator callout banner in the **Theme Store** online browser pointing users to **[market.ioniqthemes.com](https://market.ioniqthemes.com)** to build and share custom themes with **Gen5W Studio**.
  - Expanded embedded root CA trust store (`ISRG Root X1/X2`, `GTS Root R1/R4`, `DigiCert Global Root G2`) for reliable HTTPS connections on Android 4.4.2.
- **Gen5W Studio Upgrades (`v0.4.8`):**
  - Added an **AI Context** toolbar button & dialog (`AiThemeContextBuilder`) generating an always-synchronized, copy-pasteable specification prompt (all rules, layout modes, 28 SVG icons, 97 sensor keys, car control commands, and animated background formats) so any AI assistant can build valid `ThemePack v2` themes.
  - Fixed nested `freeform` panel drag/click coordinate math (`StudioCanvasControl.cs`) so dragging or clicking items inside nested `freeform` containers preserves parent-inner-relative coordinates cleanly.
  - Added Windows Media Foundation video/GIF-to-frame-sequence conversion (`MediaConverterService`), animated tile & backdrop support, expanded action/sensor presets (`PresetCatalog`), and 16 additional built-in vector SVG icons (28 total).

---

## v0.3.9 — 2026-11-18
- Initial public release of **Gen5WLauncher**, **HomeSwitcher** 5-layer failsafe service, in-car **Theme Store**, and **Gen5W Studio** for Windows (`win-x64`).
