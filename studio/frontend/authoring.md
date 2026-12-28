# Gen5W Launcher & Gen5W Studio — AI Theme Authoring Context (Studio v@STUDIO_VERSION@)

You are building a **ThemePack v2** theme (`layout.json` + optional assets) for **Gen5WLauncher** and **Gen5W Studio** on Hyundai / Kia / Genesis **Gen5W 12.3" widescreen head units** (`1920x720`, Android 4.4.2 KitKat API 19).
Follow every schema, file-structure, security, and rendering rule below strictly so the generated theme opens cleanly in **Gen5W Studio** AND runs at 60 fps on the car head unit without errors.

## 1. Display Geometry, Viewport & Theme Tokens
- **Reference Canvas:** Always author coordinates and font/padding sizes against `referenceWidth: 1920` and `referenceHeight: 720`.
- **OEM Top Status Bar (`tokens.showSystemBar`):**
  - `true`: Keeps the stock 90px Hyundai/Kia status bar visible at the top; the launcher viewport is `1920x630` and scales vertical layout metrics by `scaleY = 0.875` (`630 / 720`).
  - `false`: Fullscreen `1920x720` (`1.0x` scale). Include a `clock` widget if hiding the OEM status bar.
- **Units & Theme Tokens (`tokens` object):**
  - `speedUnit`: `"mph"` (miles / mph) or `"kmh"` (km / km/h).
  - `tempUnit`: `"F"` (°F) or `"C"` (°C) — Studio preview simulation default & offline fallback. On the vehicle, **all temperature sensors** (`outside_temp`, `hv.battery_temp_min`, `climate.driver_temp`, `climate.passenger_temp`, and legacy `_c`/`_f` aliases) automatically follow the car's live °C / °F unit preference (`climate.temp_unit`). Prefer `outside_temp` and `hv.battery_temp_min` with `unit` omitted (`""`).
  - `soundMode`: `"system"`, `"soft"`, or `"off"`.
  - `cornerRadiusPx`: Default card corner radius in px (e.g. `18`–`24`) used whenever a node omits `style.cornerRadiusPx`.
  - `accentColor`, `okColor`, `warnColor`, `dangerColor`: `#AARRGGBB` or `#RRGGBB` hex colors.
- **Color Format Rule (CRITICAL):** Every color string in `layout.json` MUST be `#RRGGBB` or `#AARRGGBB` hex (note Android alpha-first order: `#80112233` = 50% alpha, `R=11, G=22, B=33`). NEVER use CSS `rgba(...)`, `hsl(...)`, `#RGBA`, or named colors.

## 2. Folder Layouts, USB Paths & Package Security Rules
- **Option A — Single Theme Folder (open directly in Studio or zip for Theme Store):**
  ```text
  my-theme/
  ├── layout.json              # REQUIRED (UTF-8 without BOM, LF line endings)
  ├── thumbnail.png            # Optional 960x360 preview (Studio auto-captures on export/upload)
  ├── icons/                   # Optional SVG vector icons (*.svg)
  ├── img/                     # Optional element images (*.png, *.jpg, *.jpeg, *.webp)
  ├── media/                   # Optional static wallpapers or GIFs (*.jpg, *.png, *.gif)
  ├── fonts/                   # Optional custom fonts (*.ttf, *.otf)
  └── anim/<slot_name>/        # Optional animated frame sequence
      ├── frames.json          # {"fps": 16, "frames": ["f_0001.jpg", "f_0002.jpg", ...]}
      └── f_0001.jpg ...
  ```
- **Option B — Multi-Theme Pack Folder (Studio Pack or Car FAT32 USB Drive):**
  - Local Pack Folder: `<PackFolder>/packs/<theme-id>/layout.json` (each `<theme-id>` subfolder has its own `layout.json` and assets).
  - Car USB Drive (installed / selectable themes): `<USB>/Gen5WLauncher/packs/<theme-id>/layout.json`.
  - Car USB Live Preview Slot: `<USB>/Gen5WLauncher/pack/layout.json`.
- **Theme ID Sanitization:** `id` must be lowercase `[a-z0-9_-]` (max 48 chars), matching its folder name in multi-theme packs.
- **Valid Categories (`category`):** `"EV & Telemetry"`, `"Minimal"`, `"OEM+"`, `"Sports / Performance"`, `"Animated"`, `"Anime / Gaming"`, `"Nature"`, `"Dark / AMOLED"`, `"Utility"`, `"Other"`
- **Recommended Compatibility Fields:** `"formatVersion": 2`, `"minAppVersion": "0.4.0"`, `"compatibleVersions": ["0.4.0+"]`.
- **Strict Security Validator (`ThemePackageService` / `SafeThemeZipExtractor`):**
  - Allowed file extensions ONLY: `.json`, `.svg`, `.png`, `.jpg`, `.jpeg`, `.webp`, `.gif`, `.ttf`, `.otf`.
  - `.json` files are ONLY allowed at root `layout.json`, root `manifest.json`, and `anim/<slot>/frames.json`.
  - Gen5W Studio automatically packages **only** the asset files actively referenced by `layout.json` (and the active `background.type`) when building `.zip` bundles or exporting to USB.
  - NEVER include `.html`, `.js`, `.sh`, `.ps1`, `.exe`, `.apk`, `.dex`, hidden OS files, symlinks, or `..` path segments.
  - **KitKat Custom SVG Rules (`MiniSvgDrawable`):** Custom SVGs in `icons/*.svg` must be clean `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">` using `<path>`, `<circle>`, `<rect>`, `<line>`, `<polyline>`, `<polygon>` (path commands `M,L,H,V,C,S,Q,T,A,Z`; `fill`, `stroke`, `stroke-width`, `stroke-linecap`, `stroke-linejoin`, `opacity`). NEVER use `<script>`, `on*` event attributes, external `xlink:href`, `<foreignObject>`, CSS `<style>` classes, `<filter>`, `<mask>`, or `<text>`.

## 3. Backgrounds — Procedural Shaders, Static Wallpapers & Animated Loops
Supported `background.type` values: `"animated_aurora"`, `"animated_grid"`, `"animated_mesh"`, `"animated_frames"`, `"animated_gif"`, `"bitmap"`, `"gradient"`, `"solid"`

```json
"background": {
  "type": "animated_aurora",
  "primaryColor": "#FF060B14",
  "secondaryColor": "#FF0E1F38",
  "accentColor": "#FF195F91",
  "secondaryAccentColor": "#FF0E5A68",
  "dimColor": "#48060B12",
  "bitmapAsset": "media/wallpaper.jpg",
  "framesDir": "anim/backdrop",
  "gifAsset": "media/loop.gif",
  "fps": 16,
  "speed": 1.0
}
```
- **Zero-Asset Animated Shaders (`animated_aurora`, `animated_mesh`, `animated_grid`):** Render GPU/Canvas procedural motion using `primaryColor`, `secondaryColor`, `accentColor`, `secondaryAccentColor`, `dimColor`, and `speed` (`0.2`–`3.0`). Require zero external image files.
- **Static Wallpaper (`bitmap`) / Gradient (`gradient`) / Solid (`solid`):**
  - `bitmap`: Set `"type": "bitmap"` and `"bitmapAsset": "media/wallpaper.jpg"` (`1920x720` JPEG/PNG). Optional `dimColor` (`#48060B12` or `#00000000` for no darkening).
  - `gradient` / `solid`: Uses `primaryColor` -> `secondaryColor` (plus `accentColor` glow).
- **Animated Video / Frame-Sequence Wallpaper (`animated_frames` — RECOMMENDED for custom video loops on KitKat):**
  1. Set `"type": "animated_frames"`, `"framesDir": "anim/backdrop"`, and `"fps": 16` (`8`–`20` fps recommended).
  2. Place extracted JPEG frames (`960x360` or `1280x480`, JPEG quality ~80–85, 4–10 seconds, max ~120 frames, total < 12 MB) inside `anim/backdrop/f_0001.jpg`, `f_0002.jpg`, etc.
  3. Create `anim/backdrop/frames.json` listing the exact frame filenames in playback order:
     ```json
     { "fps": 16, "frames": ["f_0001.jpg", "f_0002.jpg", "f_0003.jpg"] }
     ```
  4. Example `ffmpeg` command to convert any `.mp4`/`.mov`/`.gif` into a KitKat-safe `960x360` sequence (or use Gen5W Studio's built-in **Import Video / GIF Wallpaper** converter):
     ```bash
     mkdir -p anim/backdrop && ffmpeg -y -i input.mp4 -t 6 -vf "fps=16,scale=960:360:force_original_aspect_ratio=increase,crop=960:360" -q:v 4 anim/backdrop/f_%04d.jpg
     ```
- **Animated GIF Wallpaper (`animated_gif`):** Set `"type": "animated_gif"`, `"gifAsset": "media/loop.gif"` (software-decoded safely on Android 4.4; keep resolution <= `960x360` and size <= 6 MB).
- **Animated Per-Card / Per-Tile Backgrounds:** Any panel or `tile` can also play its own animated loop via `style.bgAnimAsset` (`"anim/card_wave"` or `"media/card.gif"`), `style.bgAnimFps` (`15`), and `style.bgDimAlpha` (`0`–`230`, default `95`), or show a static card image via `style.bgBitmapAsset` (`"img/card.jpg"`).

## 4. Layout Containers (`type: "panel"`) & Composable Card Architecture
The `root` node and any grouping container use `"type": "panel"` with one of 5 `layout` modes:
- **`"flex_col"` / `"flex_row"`:** Vertical or horizontal flex stack.
  - Uses `gapPx` (spacing between children in px) and `paddingPx: [left, top, right, bottom]`.
  - Children with `"flexWeight": 1.0` (or any positive weight) share remaining main-axis space proportionally; children without `flexWeight` use explicit `width` / `height` (in `1920x720` px) or intrinsic size.
  - Cross-axis positioning on children: `horizontalAlign` (`"left" | "center" | "right"`) in `flex_col`, `verticalAlign` (`"top" | "center" | "bottom"`) in `flex_row`.
- **`"grid"`:** Uniform row/column grid.
  - Panel properties: `columns` (default `3`), `rows` (default `2`), `gapPx` (default `16`), `paddingPx: [l, t, r, b]`.
  - Child span properties: `colSpan` (`1..columns`), `rowSpan` (`1..rows`). Occupied multi-row/multi-column cells automatically advance subsequent siblings.
- **`"freeform"`:** Exact pixel-positioned canvas (`1920x720` coordinate space relative to the freeform panel's inner box).
  - Every child inside a `freeform` panel MUST specify `"bounds": [x, y, width, height]`. Children render in array order (later children layer on top of earlier children — great for layered HUD frames, wallpapers, and custom gauges).
- **`"pager"`:** Swipeable horizontal multi-page workspace.
  - Direct `children` of a `pager` MUST be `panel` nodes (e.g. `grid`, `flex_row`, or `freeform`), each with a `"pageTitle": "Drive"` label.
  - **Button-Only Pages (`"swipeEnabled": false`):** Set `"swipeEnabled": false` on any direct child page of a `pager` to exclude it from touch swipe loops, `next`/`prev`, and page indicator bars/dots (omit when default `true`). Drivers can still jump directly to it via `{"type": "goto_page", "cmd": "<page_id>"}` (or explicit 0-based index) without cluttering normal swipe navigation.
  - Built-in Page Bar: controlled on the `pager` node via `"showDots": true` (or `false` to hide) and optional `"indicator": { ... }` styling.
  - Standalone Page Bar: set `"showDots": false` on the `pager` and place a `{"id": "page_bar", "kind": "page_indicator", "indicator": { ... }}` widget in an outer `flex_col` / `flex_row` / `freeform` panel so it stays anchored anywhere on screen.
- **Composable Cards (Whole-Panel Tap Target — Studio Best Practice):**
  - Any `panel` with `style.transparent` omitted or `false` renders a styled card (`bgColor`, `bgEndColor`, `gradientAngle`, `borderColor`, `borderWidthPx`, `cornerRadiusPx`, `bgAnimAsset`).
  - Setting `"action": { ... }` on that `panel` makes the **entire card** interactive (press scale + ripple/highlight), while you freely compose `text`, `progress_bar`, `soc_ring`, and `icon` children inside it (leave child `action` omitted or `{"type": "none"}`).

## 5. Widget Kinds (`kind`), `style`, `indicator`, & `animation` Schema
Supported leaf widget `kind` values (omit `type` or set `"type": "widget"`): `"text"`, `"progress_bar"`, `"soc_ring"`, `"icon"`, `"image"`, `"clock"`, `"telemetry_badge"`, `"switcher_status"`, `"action_pill"`, `"ev_hero"`, `"tile"`, `"page_indicator"`, `"label"`, `"divider"`, `"spacer"`
- `"text"` (alias `"sensor"`, `"label"`): Single or two-line typography/telemetry readout (`title`, optional `subtitle`, `telemetryKey`, `unit`, `wrapText`).
- `"progress_bar"`: Horizontal or vertical live telemetry bar (`telemetryKey`, `minValue`, `maxValue`, `orientation`: `"horizontal" | "vertical"`, `showText`: `true | false`, `style.bgColor` track, `style.accentColor` -> `style.bgEndColor` fill gradient).
- `"soc_ring"`: Circular arc gauge with live center value (`telemetryKey`, `minValue`, `maxValue`, `title`, `subtitle`, `style.iconSizePx` = ring diameter in px, default `88`).
- `"icon"` / `"image"`: Renders SVG (`icon`: `"icons/ev.svg"` with optional `style.iconTint`) or raster image (`bitmapAsset`: `"img/photo.png"`, `scaleType`: `"fit" | "cover"`, `style.iconSizePx`).
  - **Live Album Artwork (`telemetryKey: "media.art"`):** Set `"kind": "image"`, `"telemetryKey": "media.art"`, `"icon": "icons/disc.svg"` (fallback icon when idle or on older launchers), and `"scaleType": "cover"` with `style.cornerRadiusPx` to display live rounded album art from CarPlay, Android Auto, Bluetooth, USB Music, or Nature Sounds.
  - **Dynamic Play/Pause Icon (`telemetryKey: "media.playing"`):** Set `"kind": "icon"`, `"icon": "icons/play.svg"`, `"telemetryKey": "media.playing"`, and `"action": {"type": "preset", "cmd": "media_play_pause"}` — the icon automatically swaps between `icons/play.svg` and `icons/pause.svg` in real time.
- `"clock"`: Live time (`h:mm a`) + uppercase date (`EEE, MMM d`); customizable via `style.titleSizePx`, `style.subtitleSizePx`, `style.textColor`, `style.accentColor`, `style.fontFamily`.
- `"telemetry_badge"`: Compact top-bar sensor pill (uppercase `title` label above live `telemetryKey` value).
- `"tile"`: Ready-made action/telemetry card with `icon`, `title`, `subtitle`, optional top-right `badgeText` pill, and `action`.
- `"action_pill"`: Compact horizontal capsule button (`icon` + `title` + optional `subtitle`, default `cornerRadiusPx: 999`).
- `"ev_hero"`: Large preset EV SOC + range + status card (or build a custom `panel` for full layout control).
- `"switcher_status"`: Displays active default-home & 5-layer failsafe status (pair with `"action": {"type": "open_switcher"}`).
- `"page_indicator"`: Standalone interactive page indicator bar linked to the workspace `pager`.
- `"divider"`: 1–2px visual line using `style.borderColor`.
- `"spacer"`: Empty flex spacer (typically `"flexWeight": 1` inside `flex_row` or `flex_col`).

### `style` Object Properties (all optional)
```json
"style": {
  "transparent": false,
  "bgColor": "#D4111D2D",
  "bgEndColor": "#D4162840",
  "gradientAngle": 135,
  "pressedColor": "#EE1E3A5F",
  "borderColor": "#4438BDF8",
  "borderWidthPx": 2,
  "accentColor": "#FF38BDF8",
  "textColor": "#FFF1F5F9",
  "subTextColor": "#FF94A3B8",
  "iconTint": "#FF38BDF8",
  "cornerRadiusPx": 20,
  "iconSizePx": 48,
  "titleSizePx": 24,
  "subtitleSizePx": 15,
  "textAlign": "left",
  "verticalAlign": "center",
  "fontFamily": "sans-serif",
  "fontWeight": "bold",
  "fontItalic": false,
  "opacity": 1.0,
  "bgBitmapAsset": "img/card_bg.jpg",
  "bgAnimAsset": "anim/card_loop",
  "bgAnimFps": 15,
  "bgDimAlpha": 95,
  "paddingPx": [18, 14, 18, 14]
}
```
- **`gradientAngle` Android Octants:** `0` (Left->Right), `45` (BottomLeft->TopRight), `90` (Bottom->Top), `135` (BottomRight->TopLeft), `180` (Right->Left), `225` (TopRight->BottomLeft), `270` (Top->Bottom), `315` (TopLeft->BottomRight).
- **Fonts (`style.fontFamily`):** Built-in presets: `"sans-serif"`, `"sans-serif-light"`, `"sans-serif-thin"`, `"sans-serif-condensed"`, `"serif"`, `"monospace"`, OR a bundled font file path `"fonts/myfont.ttf"` / `"fonts/myfont.otf"`.
- **Idle & Press Animations (`animation` object on any panel or widget):**
  - `pressScale`: e.g. `0.96`
  - `enterDelayMs`: `0..1500`, `enterDurationMs`: `120..900`
  - `idleEffect`: `"none"`, `"pulse"`, `"breathe"`, `"float"`, `"shimmer"`, `"glow"`, `"border_glow"`, `"ev_reactive"`
  - `idleSpeed`: `0.4`–`2.5` (default `1.0`), `idleIntensity`: `0.3`–`2.0` (default `1.0`).
- **Pager `indicator` Object Properties (on `pager` panel or `page_indicator` widget):**
  - `mode`: `"pills"` (shows `pageTitle` chips), `"numbers"` (`1, 2, 3`), `"dots"` (compact capsules), or `"none"`.
  - `align`: `"left" | "center" | "right"`, `activeFillColor`, `inactiveFillColor`, `activeBorderColor`, `inactiveBorderColor`, `activeTextColor`, `inactiveTextColor`, `fontFamily`, `fontWeight`, `fontItalic`, `textSizePx`, `cornerRadiusPx`, `borderWidthPx`, `gapPx`, `padXPx`, `padYPx`, `dotWidthPx`, `dotHeightPx`, `activeDotWidthPx`.
- **Conditional Visibility (`visibleWhen` & `hideMode` on ANY panel or widget):**
  - `visibleWhen`: Optional live telemetry rule string (omit or `""` = always visible). Supports `||`/`OR`, `&&`/`AND`, `!`/`NOT`, `(...)`, comparisons `==`, `!=`, `>=`, `<=`, `>`, `<`, numbers, quoted strings (`'PARK'`, `'CarPlay'`), state words (`PARK`, `DRIVE`, `ON`, `OFF`, `OPEN`, `CLOSED`, `CHARGING`, `IDLE`), and bare truthy checks (`gear.park`, `!gear.park`, `moving`, `charging`, `door.any_open`, `media.playing`).
  - Examples: `"visibleWhen": "gear.park"`, `"visibleWhen": "speed_mph >= 30"`, `"visibleWhen": "hv.soc < 20 && !charging"`, `"visibleWhen": "door.any_open || trunk.open"`.
  - `hideMode`: `"hidden"` (default, omit when default -> `View.INVISIBLE`, keeps layout slot reserved so grids never jump while driving) or `"collapse"` (`View.GONE`, reclaims layout space in flex/grid containers).
  - Safety guarantee: blank or malformed `visibleWhen` expressions always fail open to visible and never throw.

## 6. Live Telemetry Binding Rules & Complete Sensor Catalog
- **Primary Sensor (`telemetryKey`):** Bind a widget (`text`, `progress_bar`, `soc_ring`, `telemetry_badge`, `tile`, `action_pill`) to any sensor key below.
  - If `title` is empty or `"{value}"` on a `text` widget, it displays the formatted live value (e.g. `"78%"`, `"72°F"`, `"LOCKED"`).
  - On `tile` or `action_pill`, if `title` is static (e.g. `"Climate"`) and `subtitle` is empty or `"State: {value}"`, `{value}` resolves `telemetryKey` automatically.
- **Multi-Sensor String Interpolation (`{any_sensor_key}`):** `title`, `subtitle`, and `badgeText` can embed **any number** of sensor keys in curly braces, e.g. `"subtitle": "SOC {hv.soc} • Range {hv.range} • Pack {hv.battery_temp_min}"`.
- **Custom `unit` Override:** Leave `unit` omitted/empty to use the sensor's smart formatted string (respecting `tokens.speedUnit` and `tokens.tempUnit`), or set `unit` explicitly when needed.
- **Direct Standalone Vehicle Bus Notes (`v0.5.0`, no HMG-API required):**
  - `tyre.fl_psi`, `tyre.fr_psi`, `tyre.rl_psi`, `tyre.rr_psi` decode live CAN-FD `0x03A1` TPMS pressures once rolling (automatically falling back to `"OK"` / `"LOW"` while parked before TPMS RF sensors wake, and supporting `"psi"`, `"bar"`, or `"kPa"` `unit` overrides).
  - `energy.drivetrain_kw`, `energy.climate_kw`, `energy.electronics_w`, and `energy.care_kw` report live EV Energy Flow directly from `IHEVService` with zero HMG-API dependency.
  - **Hybrid / HEV Fuel Economy (`hev.average`, `hev.secondary`, `hev.secondary_label`):** Demand-gated (only polled when the active theme references a `hev.*` key, zero overhead on EVs). Leave `unit` empty to display the car's native `AVG_FCU` unit (`km/L`, `L/100km`, `MPG`), or set `unit` to `"km/L"`, `"L/100km"`, or `"MPG"` to force unit conversion.

### Available Live Telemetry Keys (`telemetryKey`)

#### EV BATTERY, RANGE & CHARGING
- `hv.soc` — HV Battery State of Charge (%) (unit: `%`, gauge range: `0`..`100`)
- `hv.range` — EV Estimated Range (Uses Theme Unit) (unit: `auto`, gauge range: `0`..`350`)
- `hv.range_mi` — EV Estimated Range (Always mi) (unit: `mi`, gauge range: `0`..`350`)
- `hv.range_km` — EV Estimated Range (Always km) (unit: `km`, gauge range: `0`..`550`)
- `charging` — Charging Status (CHARGING / IDLE) (unit: `auto`, gauge range: `0`..`1`)
- `charging.remain_min` — Charging Time Remaining (unit: `auto`, gauge range: `0`..`600`)
- `hv.plug_state` — EV Charge Plug Connected (PLUGGED / UNPLUGGED) (unit: `auto`, gauge range: `0`..`2`)
- `hv.v2l_active` — Vehicle-to-Load V2L Active (ACTIVE / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `hv.utility_mode` — EV Utility Mode Active (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `hv.ready` — EV Ready Status (READY / STANDBY) (unit: `auto`, gauge range: `0`..`1`)
- `hv.conditioning` — Battery Conditioning Setting (unit: `auto`, gauge range: `0`..`2`)
- `hv.conditioning_active` — Battery Conditioning Active (unit: `auto`, gauge range: `0`..`1`)
- `conditioning.state` — Conditioning Request State (unit: `auto`, gauge range: `0`..`1`)
- `hv.battery_temp_min` — HV Pack Min Cell Temp (Auto °C / °F from Car) (unit: `auto`, gauge range: `-20`..`60`)
- `hv.battery_temp_min_c` — HV Pack Min Cell Temp (Legacy Alias — Auto Car °C / °F) (unit: `auto`, gauge range: `-20`..`60`)
- `hv.battery_temp_min_f` — HV Pack Min Cell Temp (Legacy Alias — Auto Car °C / °F) (unit: `auto`, gauge range: `0`..`140`)
- `hv.health` — HV Battery Health Index (unit: `auto`, gauge range: `0`..`100`)

#### HYBRID / HEV FUEL ECONOMY
- `hev.average` — Hybrid Average Fuel Economy (Auto Car MPG / km/L / L/100km; optional unit override) (unit: `auto`, gauge range: `0`..`60`)
- `hev.secondary` — Hybrid Current Drive Fuel Economy (Auto Car Unit; optional unit override) (unit: `auto`, gauge range: `0`..`60`)
- `hev.secondary_label` — Hybrid Secondary Economy Label (Drive Avg) (unit: `auto`, gauge range: `0`..`1`)

#### SPEED, DRIVE, GEAR & PEDALS
- `speed` — Vehicle Speed (Uses Theme Unit) (unit: `auto`, gauge range: `0`..`180`)
- `speed_mph` — Vehicle Speed (Always mph) (unit: `mph`, gauge range: `0`..`120`)
- `speed_kmh` — Vehicle Speed (Always km/h) (unit: `km/h`, gauge range: `0`..`180`)
- `gear_speed` — Gear / Speed Combo (Uses Theme Unit) (unit: `auto`, gauge range: `0`..`180`)
- `gear.park` — Park Gear Status (PARK / DRIVE) (unit: `auto`, gauge range: `0`..`1`)
- `parking_brake` — Electronic Parking Brake (unit: `auto`, gauge range: `0`..`1`)
- `odometer` — Odometer (Uses Theme Unit) (unit: `auto`, gauge range: `0`..`300000`)
- `odometer_mi` — Odometer (Always mi) (unit: `mi`, gauge range: `0`..`200000`)
- `odometer_km` — Odometer (Always km) (unit: `km`, gauge range: `0`..`300000`)
- `moving` — Vehicle Moving (0/1) (unit: `auto`, gauge range: `0`..`1`)
- `driving.restricted` — Driving Restriction Active (unit: `auto`, gauge range: `0`..`1`)
- `steering.angle` — Steering Wheel Angle (°) (unit: `°`, gauge range: `-540`..`540`)
- `pedal.accel` — Accelerator Pedal (%) (unit: `%`, gauge range: `0`..`100`)
- `brake.pressure` — Brake Cylinder Pressure (raw) (unit: `auto`, gauge range: `0`..`100`)
- `guide_lines` — Rear Camera Dynamic Guidelines (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)

#### CLIMATE & HVAC (TEMPS, FAN & MODES)
- `outside_temp` — Outside Ambient Temp (Auto °C / °F from Car) (unit: `auto`, gauge range: `-30`..`50`)
- `outside_temp_f` — Outside Ambient Temp (Legacy Alias — Auto Car °C / °F) (unit: `auto`, gauge range: `-20`..`120`)
- `climate.on` — Climate Power (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `climate.auto` — Climate AUTO Mode (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `climate.auto_level` — Climate AUTO Intensity Step (0-3) (unit: `auto`, gauge range: `0`..`3`)
- `climate.ac` — Climate A/C State (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `climate.heat` — Cabin Heater HEAT State (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `climate.temp_unit` — HVAC Display Temp Unit (C / F) (unit: `auto`, gauge range: `0`..`1`)
- `climate.driver_temp` — Driver Climate Target Temp (Auto °C / °F from Car) (unit: `auto`, gauge range: `60`..`90`)
- `climate.passenger_temp` — Passenger Climate Target Temp (Auto °C / °F from Car) (unit: `auto`, gauge range: `60`..`90`)
- `climate.fan_speed` — Climate Blower Fan Speed (0-8) (unit: `auto`, gauge range: `0`..`8`)
- `climate.vent_mode` — Climate Air Vent Mode (unit: `auto`, gauge range: `0`..`10`)
- `climate.recirc` — Air Recirculation (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `climate.sync` — Dual-Zone Temp SYNC (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `climate.driver_only` — Climate Driver Only (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `climate.front_defrost` — Front Windshield Defrost (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `climate.rear_on` — Rear Climate Zone Power (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `climate.rear_lock` — Rear Climate Controls Lock (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `climate.air_clean` — Air Cleaning Ionizer (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `climate.smart_vent` — Smart Ventilation (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `climate.auto_defog` — Auto Windshield Defog (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `climate.after_blow` — After-Blow Evaporator Fan (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)

#### SEATS, STEERING WHEEL & DEFOGGER
- `seat_heat.driver` — Driver Seat Heat (0-3) (unit: `auto`, gauge range: `0`..`3`)
- `seat_heat.passenger` — Passenger Seat Heat (0-3) (unit: `auto`, gauge range: `0`..`3`)
- `seat_heat.rear_left` — Rear Left Seat Heat (0-3) (unit: `auto`, gauge range: `0`..`3`)
- `seat_heat.rear_right` — Rear Right Seat Heat (0-3) (unit: `auto`, gauge range: `0`..`3`)
- `seat_vent.driver` — Driver Seat Vent (0-3) (unit: `auto`, gauge range: `0`..`3`)
- `seat_vent.passenger` — Passenger Seat Vent (0-3) (unit: `auto`, gauge range: `0`..`3`)
- `wheel_heat` — Steering Wheel Heat (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)
- `defogger` — Rear Defogger (ON / OFF) (unit: `auto`, gauge range: `0`..`1`)

#### DOORS, LOCKS, TRUNK/HATCH & WINDOWS
- `door.lock_state` — All Doors Lock Status (LOCKED / UNLOCKED) (unit: `auto`, gauge range: `0`..`1`)
- `door.any_open` — Any Door Open (ALL CLOSED / DOOR OPEN) (unit: `auto`, gauge range: `0`..`1`)
- `door.fl` — Front-Left Door (CLOSED / OPEN) (unit: `auto`, gauge range: `0`..`1`)
- `door.fr` — Front-Right Door (CLOSED / OPEN) (unit: `auto`, gauge range: `0`..`1`)
- `door.rl` — Rear-Left Door (CLOSED / OPEN) (unit: `auto`, gauge range: `0`..`1`)
- `door.rr` — Rear-Right Door (CLOSED / OPEN) (unit: `auto`, gauge range: `0`..`1`)
- `door.lock.fl` — Front-Left Door Lock (LOCKED / UNLOCKED) (unit: `auto`, gauge range: `0`..`1`)
- `door.lock.fr` — Front-Right Door Lock (LOCKED / UNLOCKED) (unit: `auto`, gauge range: `0`..`1`)
- `door.lock.rl` — Rear-Left Door Lock (LOCKED / UNLOCKED) (unit: `auto`, gauge range: `0`..`1`)
- `door.lock.rr` — Rear-Right Door Lock (LOCKED / UNLOCKED) (unit: `auto`, gauge range: `0`..`1`)
- `trunk.open` — Trunk / Liftgate State (CLOSED / OPEN) (unit: `auto`, gauge range: `0`..`1`)
- `trunk.ptg_state` — Power Tailgate Open Flag (CLOSED / OPEN) (unit: `auto`, gauge range: `0`..`1`)
- `charge_door.open` — EV Charge Port Door (CLOSED / OPEN) (unit: `auto`, gauge range: `0`..`1`)
- `hood.open` — Hood / Frunk State (CLOSED / OPEN) (unit: `auto`, gauge range: `0`..`1`)
- `window.fl` — Front-Left Window (CLOSED / OPEN) (unit: `auto`, gauge range: `0`..`1`)
- `window.fr` — Front-Right Window (CLOSED / OPEN) (unit: `auto`, gauge range: `0`..`1`)
- `window.rl` — Rear-Left Window (CLOSED / OPEN) (unit: `auto`, gauge range: `0`..`1`)
- `window.rr` — Rear-Right Window (CLOSED / OPEN) (unit: `auto`, gauge range: `0`..`1`)
- `sunroof.open` — Sunroof State (CLOSED / OPEN) (unit: `auto`, gauge range: `0`..`1`)

#### NOW PLAYING & MEDIA METADATA
- `media.title` — Now Playing Track / Station Title (unit: `auto`, gauge range: `0`..`1`)
- `media.artist` — Now Playing Artist / Station Info (unit: `auto`, gauge range: `0`..`1`)
- `media.album` — Now Playing Album / Category (unit: `auto`, gauge range: `0`..`1`)
- `media.source` — Active Media Source (CarPlay / AA / BT / Radio / SXM) (unit: `auto`, gauge range: `0`..`1`)
- `media.state` — Playback State Text (PLAYING / PAUSED / IDLE) (unit: `auto`, gauge range: `0`..`1`)
- `media.playing` — Playback Active Flag (PLAYING / PAUSED; swaps play/pause icon) (unit: `auto`, gauge range: `0`..`1`)
- `media.progress` — Track Playback Progress (%) (unit: `%`, gauge range: `0`..`100`)
- `media.elapsed` — Track Elapsed Time (m:ss or LIVE) (unit: `auto`, gauge range: `0`..`1`)
- `media.duration` — Track Total Duration (m:ss or LIVE) (unit: `auto`, gauge range: `0`..`1`)
- `media.art` — Live Album Artwork (use on image widget with fallback icon) (unit: `auto`, gauge range: `0`..`1`)

#### AUDIO, TIRES, 12V & ENERGY DRAW
- `audio.volume` — Active Audio Volume Level (unit: `auto`, gauge range: `0`..`45`)
- `audio.muted` — Audio Mute Status (MUTED / ACTIVE) (unit: `auto`, gauge range: `0`..`1`)
- `battery12v.soc` — 12V Aux Battery State of Charge (%) (unit: `%`, gauge range: `0`..`100`)
- `battery12v.saver` — Aux 12V Battery Saver Flag (unit: `auto`, gauge range: `0`..`1`)
- `tyre.fl_status` — Front-Left Tire Status (OK / LOW) (unit: `auto`, gauge range: `0`..`1`)
- `tyre.fr_status` — Front-Right Tire Status (OK / LOW) (unit: `auto`, gauge range: `0`..`1`)
- `tyre.rl_status` — Rear-Left Tire Status (OK / LOW) (unit: `auto`, gauge range: `0`..`1`)
- `tyre.rr_status` — Rear-Right Tire Status (OK / LOW) (unit: `auto`, gauge range: `0`..`1`)
- `tyre.fl_psi` — Front-Left Tire Pressure (Live PSI while rolling; OK/LOW parked) (unit: `psi`, gauge range: `0`..`60`)
- `tyre.fr_psi` — Front-Right Tire Pressure (Live PSI while rolling; OK/LOW parked) (unit: `psi`, gauge range: `0`..`60`)
- `tyre.rl_psi` — Rear-Left Tire Pressure (Live PSI while rolling; OK/LOW parked) (unit: `psi`, gauge range: `0`..`60`)
- `tyre.rr_psi` — Rear-Right Tire Pressure (Live PSI while rolling; OK/LOW parked) (unit: `psi`, gauge range: `0`..`60`)
- `energy.drivetrain_kw` — Drivetrain Power Draw (kW) (unit: `kW`, gauge range: `0`..`250`)
- `energy.climate_kw` — Climate Power Draw (kW) (unit: `kW`, gauge range: `0`..`10`)
- `energy.electronics_w` — Electronics Load (W) (unit: `W`, gauge range: `0`..`1500`)
- `energy.care_kw` — Battery Care Power Draw (kW) (unit: `kW`, gauge range: `0`..`10`)
- `profile.name` — Active Car Driver Profile Name (e.g. Alex / Driver 1 / Guest) (unit: `auto`, gauge range: `0`..`1`)
- `profile.id` — Active Car Driver Profile ID (1 / 2 / 0) (unit: `auto`, gauge range: `0`..`3`)

## 7. Tap Actions (`action`) — Launcher Built-ins, OEM Shortcuts (`preset`), & Live Car Controls (`car_cmd`)
Attach an `action` object to any interactive `panel`, `tile`, `action_pill`, `icon`, `image`, `text`, `soc_ring`, or `ev_hero`:
- **Built-in Launcher Actions:**
  - `{"type": "open_drawer"}` — Open All Apps & Stock Menu Drawer
  - `{"type": "open_car_controls"}` — Open Live Car Controls Popup Console (AC, Doors, Hatch, Windows, Seats)
  - `{"type": "open_theme_store"}` — Open Online Theme Store
  - `{"type": "open_themes"}` — Open Installed Themes & USB Importer
  - `{"type": "open_switcher"}` — Open Home Switcher & 5-Layer Failsafe Dialog
  - `{"type": "open_stock_tester"}` — Open Stock Shortcut Diagnostic Tester
  - `{"type": "launch_stock"}` — Jump to Original Hyundai/Kia Stock Home Screen
  - `{"type": "launch_climate"}` — Open OEM Climate Control Screen (auto-detects car firmware)
  - `{"type": "goto_page", "cmd": "next"}` — Switch pager page (`"next"`, `"prev"`, or 0-based page index `"0"`, `"1"`, `"2"`...)
  - `{"type": "toggle_bar"}` — Toggle 90px OEM System Status Bar
  - `{"type": "cycle_sound"}` — Cycle Click Sound (`system` / `soft` / `off`)
  - `{"type": "toggle_bg"}` — Cycle Backdrop Preview Mode
- **Custom Android Component / Fuzzy App Search Actions (for NEMESIS, sideloaded, or future apps):**
  - Smart App Search: `{"type": "launch_search", "cmd": "Battery Watchdog"}` (searches installed NEMESIS IDs, Android launcher apps, HMG-API mods, and OEM apps by exact ID, exact name, starts-with, or contains; supports comma-separated fallbacks like `"Precondition, com.paytondev.precondition"`).
  - Driver-Bindable Custom Slot: `{"type": "launch_search", "cmd": "slot:1"}` (first tap on the headunit opens an on-car app picker and saves the driver's choice; long-press any `launch_search` button to rebind).
  - Direct Activity launch: `{"type": "launch", "package": "org.videolan.vlc", "class": "org.videolan.vlc.StartActivity"}` (omit `class` to launch package default launcher activity; use `"root_start"` or `"root_service"` for non-exported OEM components).
  - Broadcast: `{"type": "broadcast", "intentAction": "com.example.ACTION", "package": "com.example", "extraKey": "k", "extraType": "int", "extraVal": "1"}` (or `"root_broadcast"`).
- **OEM Head-Unit Shortcuts (`{"type": "preset", "cmd": "<cmd>"}`) & Direct Vehicle Controls (`{"type": "car_cmd", "cmd": "<cmd>"}`):**
  > Tip: For `car_cmd` buttons, bind `telemetryKey` to the paired sensor shown below and use `"{value}"` in `subtitle` so the button reflects live vehicle state!

#### EV, HYBRID & DRIVING
- `{"type": "preset", "cmd": "ev"}` — EV & Energy (Auto EV / HEV / PHEV)
- `{"type": "preset", "cmd": "ev3_main"}` — EV Menu (EV3 Main)
- `{"type": "preset", "cmd": "ev3_ign"}` — EV Menu (EV3 Ignition)
- `{"type": "preset", "cmd": "ev1_ign"}` — EV Legacy Menu
- `{"type": "preset", "cmd": "driving_info"}` — Driving Info & Efficiency (Eco)
- `{"type": "preset", "cmd": "hev_ign"}` — Hybrid / HEV Info (Direct)
- `{"type": "preset", "cmd": "phev_ign"}` — Plug-in Hybrid / PHEV Info (Direct)
- `{"type": "preset", "cmd": "n_mode"}` — Hyundai N Mode

#### CLIMATE, SEATS & AIR
- `{"type": "launch_climate"}` — Climate Control (Auto Fallback)
- `{"type": "preset", "cmd": "climate_new_ctrl"}` — Climate Control (NewClimateControl)
- `{"type": "preset", "cmd": "climate_interior_new"}` — Climate Control (InteriorClimateNew)
- `{"type": "preset", "cmd": "climate_interior"}` — Climate Control (InteriorClimate Classic)
- `{"type": "preset", "cmd": "climate_req"}` — Climate Overlay (Broadcast Entry 0)
- `{"type": "preset", "cmd": "climate_req1"}` — Climate Overlay (Broadcast Entry 1)
- `{"type": "preset", "cmd": "seat_popup"}` — Seat Heat & Vent Popup
- `{"type": "preset", "cmd": "seat_front"}` — Front Seats & Steering Wheel Heat/Vent
- `{"type": "preset", "cmd": "seat_front_bcast"}` — Front Seats Heat/Vent (Broadcast Popup)
- `{"type": "preset", "cmd": "seat_rear"}` — Rear Seat Heat & Ventilation
- `{"type": "preset", "cmd": "rear_climate"}` — Rear Climate Control (Broadcast)
- `{"type": "preset", "cmd": "climate_rear_act"}` — Rear Climate Control (Direct Activity)
- `{"type": "preset", "cmd": "smart_pure_air"}` — Smart Pure Air

#### PHONE & PROJECTION
- `{"type": "preset", "cmd": "projection"}` — CarPlay / Android Auto (Smart Auto)
- `{"type": "preset", "cmd": "carplay"}` — Apple CarPlay
- `{"type": "preset", "cmd": "android_auto"}` — Android Auto
- `{"type": "preset", "cmd": "device_connections"}` — Phone Projection Connections
- `{"type": "preset", "cmd": "micom_proj_popup"}` — Phone Projection Popup
- `{"type": "preset", "cmd": "phone"}` — Bluetooth Phone
- `{"type": "preset", "cmd": "bt_shortcut"}` — Bluetooth Phone Shortcut (Service)
- `{"type": "preset", "cmd": "voice_dialer"}` — Voice Dialer
- `{"type": "preset", "cmd": "carlife"}` — Baidu CarLife
- `{"type": "preset", "cmd": "mirrorlink"}` — MirrorLink

#### NAVIGATION, CAMERA & SAFETY
- `{"type": "preset", "cmd": "navi"}` — Navigation
- `{"type": "preset", "cmd": "map"}` — Live Map
- `{"type": "preset", "cmd": "navi_curpos"}` — Navigation Current Position
- `{"type": "preset", "cmd": "navi_menu"}` — Navigation Menu
- `{"type": "preset", "cmd": "drvm"}` — Rear View Camera
- `{"type": "preset", "cmd": "dvrs_act"}` — Built-in Dashcam (DVRS)
- `{"type": "preset", "cmd": "dvrs_bcast"}` — Built-in Dashcam (DVRS Broadcast)
- `{"type": "preset", "cmd": "bluelink"}` — BlueLink / Kia Connect
- `{"type": "preset", "cmd": "bluelink_settings"}` — BlueLink / Kia Connect Settings
- `{"type": "preset", "cmd": "maintenance"}` — Maintenance & Service Intervals
- `{"type": "preset", "cmd": "iot_act"}` — Car-to-Home Smart Control (IoT)
- `{"type": "preset", "cmd": "iot_bcast"}` — Car-to-Home Smart Control (Broadcast)
- `{"type": "preset", "cmd": "carpay"}` — In-Car Payment (CarPay)
- `{"type": "preset", "cmd": "valet_mode"}` — Valet Mode
- `{"type": "preset", "cmd": "notifications"}` — System Notifications

#### RADIO, AUDIO & MEDIA
- `{"type": "preset", "cmd": "media_play_pause"}` — Now Playing: Play / Pause -> pair with `telemetryKey: "media.playing"`
- `{"type": "preset", "cmd": "media_next"}` — Now Playing: Next Track / Preset
- `{"type": "preset", "cmd": "media_prev"}` — Now Playing: Previous Track / Preset
- `{"type": "preset", "cmd": "media_open"}` — Now Playing: Open Active Player -> pair with `telemetryKey: "media.title"`
- `{"type": "preset", "cmd": "radio"}` — Radio / SiriusXM (Auto Region)
- `{"type": "preset", "cmd": "radio_na"}` — Radio NA / SiriusXM (Direct)
- `{"type": "preset", "cmd": "radio_drm"}` — Radio DAB / DRM (Direct)
- `{"type": "preset", "cmd": "radio_ge"}` — Radio Global FM / AM (Direct)
- `{"type": "preset", "cmd": "mediagate"}` — Media Sources
- `{"type": "preset", "cmd": "mediagate_shortcut"}` — Media Source Shortcut
- `{"type": "preset", "cmd": "bt_audio"}` — Bluetooth Audio
- `{"type": "preset", "cmd": "usb_music"}` — USB Music
- `{"type": "preset", "cmd": "usb_video"}` — USB Video
- `{"type": "preset", "cmd": "nature_sound"}` — Sounds of Nature
- `{"type": "preset", "cmd": "hd_data"}` — HD Radio Data
- `{"type": "preset", "cmd": "doppler_radar"}` — Weather Doppler Radar
- `{"type": "preset", "cmd": "soundhound"}` — SoundHound Music Search
- `{"type": "preset", "cmd": "voice_memo"}` — Voice Memo Recorder
- `{"type": "preset", "cmd": "quiet_mode"}` — Quiet Mode
- `{"type": "preset", "cmd": "passenger_talk"}` — Passenger Talk Intercom
- `{"type": "preset", "cmd": "driver_watch"}` — Driver Watch Monitor
- `{"type": "preset", "cmd": "global_mode_bc"}` — Online / Streaming Media
- `{"type": "preset", "cmd": "dmb"}` — DMB Digital TV

#### SETTINGS & PREFERENCES
- `{"type": "preset", "cmd": "setup"}` — System Setup (All Settings)
- `{"type": "preset", "cmd": "vehicle_settings"}` — Vehicle Settings (ADAS, Doors, Lights)
- `{"type": "preset", "cmd": "seat_settings"}` — Seat Position & Steering Memory
- `{"type": "preset", "cmd": "sound_settings"}` — Sound & Audio Settings
- `{"type": "preset", "cmd": "display_settings"}` — Display & Screen Settings
- `{"type": "preset", "cmd": "screen_saver"}` — Screen Saver / Standby Clock
- `{"type": "preset", "cmd": "button_settings"}` — Steering Wheel & Button Settings
- `{"type": "preset", "cmd": "general_settings"}` — General System Settings
- `{"type": "preset", "cmd": "storage_settings"}` — Storage & Memory Info
- `{"type": "preset", "cmd": "bt_settings"}` — Bluetooth Settings
- `{"type": "preset", "cmd": "wifi_settings"}` — Wi-Fi / Network Settings
- `{"type": "preset", "cmd": "user_profile"}` — User Profile Switcher
- `{"type": "preset", "cmd": "theme_settings"}` — Stock Screen Theme Settings
- `{"type": "preset", "cmd": "sml_check"}` — Interior Mood Lamp (SML)
- `{"type": "preset", "cmd": "my_menu"}` — My Menu
- `{"type": "preset", "cmd": "manual"}` — Owner's Web Manual
- `{"type": "preset", "cmd": "driving_tip_only"}` — Driving Tips Guide

#### LAUNCHER, THEME STORE & MODS
- `{"type": "launch_search", "cmd": "Battery Watchdog"}` — Launch App (Search by Name / ID / Package)
- `{"type": "launch_search", "cmd": "slot:1"}` — Custom App Slot (Pick on Car)
- `{"type": "open_drawer"}` — All Apps Drawer (Stock + Installed)
- `{"type": "open_theme_store"}` — Theme Store (Online)
- `{"type": "open_themes"}` — Installed Themes & USB Importer
- `{"type": "preset", "cmd": "hmgapi"}` — HMG-API Manager
- `{"type": "preset", "cmd": "nemesis"}` — NEMESIS Manager
- `{"type": "launch_stock"}` — Stock Hyundai / Kia Home Screen
- `{"type": "preset", "cmd": "stock_apps_menu"}` — Stock All Menus Screen
- `{"type": "preset", "cmd": "edit_stock_home"}` — Edit Stock Home Icons
- `{"type": "open_switcher"}` — Launcher Failsafe & Switcher Status
- `{"type": "open_stock_tester"}` — Stock Buttons Diagnostic Tester
- `{"type": "toggle_bar"}` — Toggle Top System Status Bar
- `{"type": "cycle_sound"}` — Cycle Click Sound Effect
- `{"type": "toggle_bg"}` — Cycle Backdrop Preview Effect
- `{"type": "goto_page", "cmd": "next"}` — Jump To Page

#### LIVE CAR CONTROLS — POPUP CONSOLE & DOORS / LOCKS
- `{"type": "open_car_controls"}` — Live Car Controls (Popup Console)
- `{"type": "car_cmd", "cmd": "door_lock"}` — Lock All Doors -> pair with `telemetryKey: "door.lock_state"`
- `{"type": "car_cmd", "cmd": "door_unlock"}` — Unlock All Doors -> pair with `telemetryKey: "door.lock_state"`
- `{"type": "car_cmd", "cmd": "door_lock_toggle"}` — Toggle Door Locks -> pair with `telemetryKey: "door.lock_state"`
- `{"type": "car_cmd", "cmd": "door_open_all"}` — Open All Doors (Parked) -> pair with `telemetryKey: "door.any_open"`
- `{"type": "car_cmd", "cmd": "door_close_all"}` — Close All Doors -> pair with `telemetryKey: "door.any_open"`

#### LIVE CAR CONTROLS — TRUNK / LIFTGATE & CHARGE PORT
- `{"type": "car_cmd", "cmd": "trunk_open"}` — Open Trunk / Liftgate (Park Only) -> pair with `telemetryKey: "trunk.open"`
- `{"type": "car_cmd", "cmd": "trunk_close"}` — Close Trunk / Liftgate (Park Only) -> pair with `telemetryKey: "trunk.open"`
- `{"type": "car_cmd", "cmd": "trunk_toggle"}` — Toggle Trunk / Liftgate (Park Only) -> pair with `telemetryKey: "trunk.open"`
- `{"type": "car_cmd", "cmd": "trunk_height_set:1"}` — Set Trunk Opening Height — Level 1 -> pair with `telemetryKey: "trunk.open"`
- `{"type": "car_cmd", "cmd": "trunk_height_set:2"}` — Set Trunk Opening Height — Level 2 -> pair with `telemetryKey: "trunk.open"`
- `{"type": "car_cmd", "cmd": "trunk_height_set:3"}` — Set Trunk Opening Height — Level 3 -> pair with `telemetryKey: "trunk.open"`
- `{"type": "car_cmd", "cmd": "trunk_height_set:4"}` — Set Trunk Opening Height — Full Open -> pair with `telemetryKey: "trunk.open"`
- `{"type": "car_cmd", "cmd": "trunk_speed_set:1"}` — Set Trunk Opening Speed — Normal -> pair with `telemetryKey: "trunk.open"`
- `{"type": "car_cmd", "cmd": "trunk_speed_set:2"}` — Set Trunk Opening Speed — Fast -> pair with `telemetryKey: "trunk.open"`
- `{"type": "car_cmd", "cmd": "charge_door_open"}` — Open Charge Port Door (Park Only) -> pair with `telemetryKey: "charge_door.open"`
- `{"type": "car_cmd", "cmd": "charge_door_close"}` — Close Charge Port Door (Park Only) -> pair with `telemetryKey: "charge_door.open"`
- `{"type": "car_cmd", "cmd": "charge_door_toggle"}` — Toggle Charge Port Door (Park Only) -> pair with `telemetryKey: "charge_door.open"`

#### LIVE CAR CONTROLS — POWER WINDOWS & SUNROOF
- `{"type": "car_cmd", "cmd": "window_all_open"}` — Open All Windows (Full Down) -> pair with `telemetryKey: "window.fl"`
- `{"type": "car_cmd", "cmd": "window_all_half"}` — Open All Windows 50% (Half) -> pair with `telemetryKey: "window.fl"`
- `{"type": "car_cmd", "cmd": "window_all_vent"}` — Vent All Windows (25%) -> pair with `telemetryKey: "window.fl"`
- `{"type": "car_cmd", "cmd": "window_all_close"}` — Close All Windows (Full Up) -> pair with `telemetryKey: "window.fl"`
- `{"type": "car_cmd", "cmd": "window_fl_open"}` — Driver Window Full Down (FL) -> pair with `telemetryKey: "window.fl"`
- `{"type": "car_cmd", "cmd": "window_fl_close"}` — Driver Window Full Up (FL) -> pair with `telemetryKey: "window.fl"`
- `{"type": "car_cmd", "cmd": "window_fr_open"}` — Passenger Window Full Down (FR) -> pair with `telemetryKey: "window.fr"`
- `{"type": "car_cmd", "cmd": "window_fr_close"}` — Passenger Window Full Up (FR) -> pair with `telemetryKey: "window.fr"`
- `{"type": "car_cmd", "cmd": "window_rl_open"}` — Rear-Left Window Full Down (RL) -> pair with `telemetryKey: "window.rl"`
- `{"type": "car_cmd", "cmd": "window_rl_close"}` — Rear-Left Window Full Up (RL) -> pair with `telemetryKey: "window.rl"`
- `{"type": "car_cmd", "cmd": "window_rr_open"}` — Rear-Right Window Full Down (RR) -> pair with `telemetryKey: "window.rr"`
- `{"type": "car_cmd", "cmd": "window_rr_close"}` — Rear-Right Window Full Up (RR) -> pair with `telemetryKey: "window.rr"`
- `{"type": "car_cmd", "cmd": "sunroof_open"}` — Open Sunroof -> pair with `telemetryKey: "sunroof.open"`
- `{"type": "car_cmd", "cmd": "sunroof_close"}` — Close Sunroof -> pair with `telemetryKey: "sunroof.open"`
- `{"type": "car_cmd", "cmd": "sunshade_open"}` — Open Sunroof Shade -> pair with `telemetryKey: "sunroof.open"`
- `{"type": "car_cmd", "cmd": "sunshade_close"}` — Close Sunroof Shade -> pair with `telemetryKey: "sunroof.open"`

#### LIVE CAR CONTROLS — CLIMATE POWER, MODES & DEFROST
- `{"type": "car_cmd", "cmd": "climate_toggle"}` — Climate Power Toggle (On / Off) -> pair with `telemetryKey: "climate.on"`
- `{"type": "car_cmd", "cmd": "climate_on"}` — Climate Power ON -> pair with `telemetryKey: "climate.on"`
- `{"type": "car_cmd", "cmd": "climate_off"}` — Climate Power OFF -> pair with `telemetryKey: "climate.on"`
- `{"type": "car_cmd", "cmd": "climate_auto_toggle"}` — Climate AUTO Mode Toggle -> pair with `telemetryKey: "climate.auto"`
- `{"type": "car_cmd", "cmd": "climate_auto_on"}` — Set Climate AUTO ON -> pair with `telemetryKey: "climate.auto"`
- `{"type": "car_cmd", "cmd": "climate_auto_off"}` — Set Climate AUTO OFF -> pair with `telemetryKey: "climate.auto"`
- `{"type": "car_cmd", "cmd": "climate_ac_toggle"}` — A/C Compressor Toggle -> pair with `telemetryKey: "climate.ac"`
- `{"type": "car_cmd", "cmd": "climate_ac_on"}` — Set A/C Compressor ON -> pair with `telemetryKey: "climate.ac"`
- `{"type": "car_cmd", "cmd": "climate_ac_off"}` — Set A/C Compressor OFF -> pair with `telemetryKey: "climate.ac"`
- `{"type": "car_cmd", "cmd": "climate_heat_toggle"}` — Cabin Heater (HEAT) Toggle -> pair with `telemetryKey: "climate.heat"`
- `{"type": "car_cmd", "cmd": "climate_heat_on"}` — Set Cabin Heater ON -> pair with `telemetryKey: "climate.heat"`
- `{"type": "car_cmd", "cmd": "climate_heat_off"}` — Set Cabin Heater OFF -> pair with `telemetryKey: "climate.heat"`
- `{"type": "car_cmd", "cmd": "climate_max_ac"}` — MAX A/C Cool Down -> pair with `telemetryKey: "climate.ac"`
- `{"type": "car_cmd", "cmd": "climate_max_defrost"}` — MAX Windshield Defrost -> pair with `telemetryKey: "climate.front_defrost"`
- `{"type": "car_cmd", "cmd": "climate_sync_toggle"}` — Dual-Zone Temp SYNC Toggle -> pair with `telemetryKey: "climate.sync"`
- `{"type": "car_cmd", "cmd": "climate_sync_on"}` — Set Dual-Zone SYNC ON -> pair with `telemetryKey: "climate.sync"`
- `{"type": "car_cmd", "cmd": "climate_sync_off"}` — Set Dual-Zone SYNC OFF -> pair with `telemetryKey: "climate.sync"`
- `{"type": "car_cmd", "cmd": "climate_recirc_toggle"}` — Air Recirculation Toggle -> pair with `telemetryKey: "climate.recirc"`
- `{"type": "car_cmd", "cmd": "climate_recirc_on"}` — Set Recirculation ON -> pair with `telemetryKey: "climate.recirc"`
- `{"type": "car_cmd", "cmd": "climate_fresh_air"}` — Set Fresh Outside Air -> pair with `telemetryKey: "climate.recirc"`
- `{"type": "car_cmd", "cmd": "climate_driver_only_toggle"}` — Driver-Only Climate Toggle -> pair with `telemetryKey: "climate.driver_only"`
- `{"type": "car_cmd", "cmd": "climate_driver_only_on"}` — Set Driver-Only Climate ON -> pair with `telemetryKey: "climate.driver_only"`
- `{"type": "car_cmd", "cmd": "climate_driver_only_off"}` — Set Driver-Only Climate OFF -> pair with `telemetryKey: "climate.driver_only"`
- `{"type": "car_cmd", "cmd": "climate_front_defrost_toggle"}` — Front Windshield Defrost Toggle -> pair with `telemetryKey: "climate.front_defrost"`
- `{"type": "car_cmd", "cmd": "climate_front_defrost_on"}` — Set Front Defrost ON -> pair with `telemetryKey: "climate.front_defrost"`
- `{"type": "car_cmd", "cmd": "climate_front_defrost_off"}` — Set Front Defrost OFF -> pair with `telemetryKey: "climate.front_defrost"`

#### LIVE CAR CONTROLS — SET AC TEMP, VENTS & FAN SPEED
- `{"type": "car_cmd", "cmd": "climate_vent_cycle"}` — Cycle Air Vent Mode -> pair with `telemetryKey: "climate.vent_mode"`
- `{"type": "car_cmd", "cmd": "climate_vent_set:1"}` — Set Air Vent — Face -> pair with `telemetryKey: "climate.vent_mode"`
- `{"type": "car_cmd", "cmd": "climate_vent_set:2"}` — Set Air Vent — Bi-Level (Face+Floor) -> pair with `telemetryKey: "climate.vent_mode"`
- `{"type": "car_cmd", "cmd": "climate_vent_set:3"}` — Set Air Vent — Floor -> pair with `telemetryKey: "climate.vent_mode"`
- `{"type": "car_cmd", "cmd": "climate_vent_set:4"}` — Set Air Vent — Floor + Defrost -> pair with `telemetryKey: "climate.vent_mode"`
- `{"type": "car_cmd", "cmd": "climate_vent_set:5"}` — Set Air Vent — Defrost -> pair with `telemetryKey: "climate.vent_mode"`
- `{"type": "car_cmd", "cmd": "climate_set_temp:LO"}` — Set AC Temp — LO (Max Cool) -> pair with `telemetryKey: "climate.driver_temp"`
- `{"type": "car_cmd", "cmd": "climate_set_temp:66"}` — Set AC Temp — 66°F (19°C) -> pair with `telemetryKey: "climate.driver_temp"`
- `{"type": "car_cmd", "cmd": "climate_set_temp:68"}` — Set AC Temp — 68°F (20°C) -> pair with `telemetryKey: "climate.driver_temp"`
- `{"type": "car_cmd", "cmd": "climate_set_temp:70"}` — Set AC Temp — 70°F (21°C) -> pair with `telemetryKey: "climate.driver_temp"`
- `{"type": "car_cmd", "cmd": "climate_set_temp:72"}` — Set AC Temp — 72°F (22°C) -> pair with `telemetryKey: "climate.driver_temp"`
- `{"type": "car_cmd", "cmd": "climate_set_temp:74"}` — Set AC Temp — 74°F (23°C) -> pair with `telemetryKey: "climate.driver_temp"`
- `{"type": "car_cmd", "cmd": "climate_set_temp:76"}` — Set AC Temp — 76°F (24°C) -> pair with `telemetryKey: "climate.driver_temp"`
- `{"type": "car_cmd", "cmd": "climate_set_temp:HI"}` — Set AC Temp — HI (Max Heat) -> pair with `telemetryKey: "climate.driver_temp"`
- `{"type": "car_cmd", "cmd": "climate_driver_temp_up"}` — Driver Temp + Step -> pair with `telemetryKey: "climate.driver_temp"`
- `{"type": "car_cmd", "cmd": "climate_driver_temp_down"}` — Driver Temp - Step -> pair with `telemetryKey: "climate.driver_temp"`
- `{"type": "car_cmd", "cmd": "climate_passenger_temp_up"}` — Passenger Temp + Step -> pair with `telemetryKey: "climate.passenger_temp"`
- `{"type": "car_cmd", "cmd": "climate_passenger_temp_down"}` — Passenger Temp - Step -> pair with `telemetryKey: "climate.passenger_temp"`
- `{"type": "car_cmd", "cmd": "climate_fan_up"}` — Climate Fan Speed + -> pair with `telemetryKey: "climate.fan_speed"`
- `{"type": "car_cmd", "cmd": "climate_fan_down"}` — Climate Fan Speed - -> pair with `telemetryKey: "climate.fan_speed"`
- `{"type": "car_cmd", "cmd": "climate_fan_set:0"}` — Set Fan Speed — OFF (0) -> pair with `telemetryKey: "climate.fan_speed"`
- `{"type": "car_cmd", "cmd": "climate_fan_set:1"}` — Set Fan Speed — Level 1 -> pair with `telemetryKey: "climate.fan_speed"`
- `{"type": "car_cmd", "cmd": "climate_fan_set:2"}` — Set Fan Speed — Level 2 -> pair with `telemetryKey: "climate.fan_speed"`
- `{"type": "car_cmd", "cmd": "climate_fan_set:3"}` — Set Fan Speed — Level 3 -> pair with `telemetryKey: "climate.fan_speed"`
- `{"type": "car_cmd", "cmd": "climate_fan_set:4"}` — Set Fan Speed — Level 4 -> pair with `telemetryKey: "climate.fan_speed"`
- `{"type": "car_cmd", "cmd": "climate_fan_set:5"}` — Set Fan Speed — Level 5 -> pair with `telemetryKey: "climate.fan_speed"`
- `{"type": "car_cmd", "cmd": "climate_fan_set:6"}` — Set Fan Speed — Level 6 -> pair with `telemetryKey: "climate.fan_speed"`
- `{"type": "car_cmd", "cmd": "climate_fan_set:7"}` — Set Fan Speed — Level 7 -> pair with `telemetryKey: "climate.fan_speed"`
- `{"type": "car_cmd", "cmd": "climate_fan_set:8"}` — Set Fan Speed — Level 8 (Max) -> pair with `telemetryKey: "climate.fan_speed"`

#### LIVE CAR CONTROLS — CABIN EXTRAS & REAR HVAC
- `{"type": "car_cmd", "cmd": "climate_smart_vent_toggle"}` — Smart Ventilation Toggle -> pair with `telemetryKey: "climate.smart_vent"`
- `{"type": "car_cmd", "cmd": "climate_auto_defog_toggle"}` — Auto Defog Toggle -> pair with `telemetryKey: "climate.auto_defog"`
- `{"type": "car_cmd", "cmd": "climate_after_blow_toggle"}` — After-Blow Evaporator Dry Toggle -> pair with `telemetryKey: "climate.after_blow"`
- `{"type": "car_cmd", "cmd": "climate_air_clean_toggle"}` — Air Cleaning Ionizer Toggle -> pair with `telemetryKey: "climate.air_clean"`
- `{"type": "car_cmd", "cmd": "rear_climate_toggle"}` — Rear Climate Power Toggle -> pair with `telemetryKey: "climate.rear_on"`
- `{"type": "car_cmd", "cmd": "rear_climate_auto_toggle"}` — Rear Climate AUTO Toggle -> pair with `telemetryKey: "climate.rear_on"`
- `{"type": "car_cmd", "cmd": "rear_climate_lock_toggle"}` — Rear Climate Lock Toggle -> pair with `telemetryKey: "climate.rear_lock"`
- `{"type": "car_cmd", "cmd": "rear_climate_temp_up"}` — Rear Climate Temp + -> pair with `telemetryKey: "climate.rear_on"`
- `{"type": "car_cmd", "cmd": "rear_climate_temp_down"}` — Rear Climate Temp - -> pair with `telemetryKey: "climate.rear_on"`
- `{"type": "car_cmd", "cmd": "rear_climate_fan_up"}` — Rear Climate Fan + -> pair with `telemetryKey: "climate.rear_on"`
- `{"type": "car_cmd", "cmd": "rear_climate_fan_down"}` — Rear Climate Fan - -> pair with `telemetryKey: "climate.rear_on"`

#### LIVE CAR CONTROLS — SEATS, STEERING WHEEL & AUDIO
- `{"type": "car_cmd", "cmd": "seat_heat_driver_cycle"}` — Driver Seat Heat (Cycle 0-3) -> pair with `telemetryKey: "seat_heat.driver"`
- `{"type": "car_cmd", "cmd": "seat_heat_driver_set:0"}` — Set Driver Seat Heat — Off -> pair with `telemetryKey: "seat_heat.driver"`
- `{"type": "car_cmd", "cmd": "seat_heat_driver_set:3"}` — Set Driver Seat Heat — High (3) -> pair with `telemetryKey: "seat_heat.driver"`
- `{"type": "car_cmd", "cmd": "seat_heat_passenger_cycle"}` — Passenger Seat Heat (Cycle 0-3) -> pair with `telemetryKey: "seat_heat.passenger"`
- `{"type": "car_cmd", "cmd": "seat_heat_passenger_set:0"}` — Set Passenger Seat Heat — Off -> pair with `telemetryKey: "seat_heat.passenger"`
- `{"type": "car_cmd", "cmd": "seat_heat_passenger_set:3"}` — Set Passenger Seat Heat — High (3) -> pair with `telemetryKey: "seat_heat.passenger"`
- `{"type": "car_cmd", "cmd": "seat_vent_driver_cycle"}` — Driver Seat Vent (Cycle 0-3) -> pair with `telemetryKey: "seat_vent.driver"`
- `{"type": "car_cmd", "cmd": "seat_vent_passenger_cycle"}` — Passenger Seat Vent (Cycle 0-3) -> pair with `telemetryKey: "seat_vent.passenger"`
- `{"type": "car_cmd", "cmd": "seat_heat_rl_cycle"}` — Rear-Left Seat Heat (Cycle 0-3) -> pair with `telemetryKey: "seat_heat.rear_left"`
- `{"type": "car_cmd", "cmd": "seat_heat_rr_cycle"}` — Rear-Right Seat Heat (Cycle 0-3) -> pair with `telemetryKey: "seat_heat.rear_right"`
- `{"type": "car_cmd", "cmd": "wheel_heat_toggle"}` — Steering Wheel Heater Toggle -> pair with `telemetryKey: "wheel_heat"`
- `{"type": "car_cmd", "cmd": "rear_defrost_toggle"}` — Rear Window Defogger Toggle -> pair with `telemetryKey: "defogger"`
- `{"type": "car_cmd", "cmd": "volume_up"}` — Audio Volume + -> pair with `telemetryKey: "audio.volume"`
- `{"type": "car_cmd", "cmd": "volume_down"}` — Audio Volume - -> pair with `telemetryKey: "audio.volume"`
- `{"type": "car_cmd", "cmd": "volume_mute_toggle"}` — Audio Mute Toggle -> pair with `telemetryKey: "audio.muted"`

#### LIVE CAR CONTROLS — EV & CHARGING
- `{"type": "car_cmd", "cmd": "precondition_toggle"}` — HV Battery Preconditioning -> pair with `telemetryKey: "hv.conditioning_active"`
- `{"type": "car_cmd", "cmd": "utility_mode_toggle"}` — Utility Mode (Toggle) -> pair with `telemetryKey: "hv.utility_mode"`
- `{"type": "car_cmd", "cmd": "utility_mode_on"}` — Utility Mode ON -> pair with `telemetryKey: "hv.utility_mode"`
- `{"type": "car_cmd", "cmd": "utility_mode_off"}` — Utility Mode OFF -> pair with `telemetryKey: "hv.utility_mode"`

- **Additional Per-Window Partial / Inching Commands (`car_cmd`):** For `fl`, `fr`, `rl`, or `rr`, you may also use `window_<pos>_half` (50%), `window_<pos>_vent` (25%), `window_<pos>_inch_up` (~1" up), or `window_<pos>_inch_down` (~1" down).

## 8. Built-in Vector Icons (Always Available Without Extra Files)
Gen5W Launcher & Gen5W Studio bundle these 33 crisp SVG icons automatically:
`"icons/ev.svg"`, `"icons/battery.svg"`, `"icons/climate.svg"`, `"icons/fan.svg"`, `"icons/temp.svg"`, `"icons/defrost.svg"`, `"icons/seat.svg"`, `"icons/steering.svg"`, `"icons/car.svg"`, `"icons/navi.svg"`, `"icons/camera.svg"`, `"icons/radio.svg"`, `"icons/media.svg"`, `"icons/music.svg"`, `"icons/disc.svg"`, `"icons/play.svg"`, `"icons/pause.svg"`, `"icons/skip_prev.svg"`, `"icons/skip_next.svg"`, `"icons/volume.svg"`, `"icons/projection.svg"`, `"icons/bluetooth.svg"`, `"icons/phone.svg"`, `"icons/wifi.svg"`, `"icons/user.svg"`, `"icons/settings.svg"`, `"icons/wrench.svg"`, `"icons/shield.svg"`, `"icons/store.svg"`, `"icons/apps.svg"`, `"icons/home.svg"`, `"icons/stock.svg"`, `"icons/power.svg"`

## 9. Complete Validated ThemePack v2 `layout.json` Example
<!-- EXAMPLE_LAYOUT_JSON_START -->
```json
{
  "formatVersion": 2,
  "id": "neon-horizon-ev",
  "name": "Neon Horizon EV",
  "author": "AI Theme Builder",
  "version": "1.0.0",
  "revision": 1,
  "category": "EV & Telemetry",
  "minAppVersion": "0.4.0",
  "compatibleVersions": [
    "0.4.0+"
  ],
  "description": "Two-page widescreen EV cockpit with composable telemetry cards, live HVAC/door controls, and procedural aurora backdrop.",
  "referenceWidth": 1920,
  "referenceHeight": 720,
  "tokens": {
    "showSystemBar": true,
    "soundMode": "system",
    "speedUnit": "mph",
    "tempUnit": "F",
    "cornerRadiusPx": 20,
    "accentColor": "#FF38BDF8",
    "okColor": "#FF10B981",
    "warnColor": "#FFF59E0B",
    "dangerColor": "#FFEF4444"
  },
  "background": {
    "type": "animated_aurora",
    "primaryColor": "#FF060B14",
    "secondaryColor": "#FF0E1F38",
    "accentColor": "#FF195F91",
    "secondaryAccentColor": "#FF0E5A68",
    "dimColor": "#44060B12",
    "fps": 16,
    "speed": 1.0
  },
  "root": {
    "id": "root_shell",
    "type": "panel",
    "layout": "flex_col",
    "gapPx": 12,
    "paddingPx": [24, 14, 24, 14],
    "style": { "transparent": true },
    "children": [
      {
        "id": "top_bar",
        "type": "panel",
        "layout": "flex_row",
        "height": 68,
        "gapPx": 10,
        "paddingPx": [16, 8, 16, 8],
        "style": {
          "bgColor": "#C80D1626",
          "borderColor": "#4438BDF8",
          "borderWidthPx": 1,
          "cornerRadiusPx": 16
        },
        "children": [
          {
            "id": "hdr_clock",
            "kind": "clock",
            "width": 200,
            "style": { "transparent": true, "titleSizePx": 26, "subtitleSizePx": 12 }
          },
          {
            "id": "hdr_gear",
            "kind": "telemetry_badge",
            "width": 135,
            "title": "DRIVE",
            "telemetryKey": "gear_speed",
            "style": { "bgColor": "#88132338", "borderColor": "#3338BDF8", "borderWidthPx": 1, "cornerRadiusPx": 12 }
          },
          {
            "id": "hdr_ext",
            "kind": "telemetry_badge",
            "width": 120,
            "title": "OUTSIDE",
            "telemetryKey": "outside_temp_f",
            "style": { "bgColor": "#88132338", "borderColor": "#3338BDF8", "borderWidthPx": 1, "cornerRadiusPx": 12 }
          },
          { "id": "hdr_spacer", "kind": "spacer", "flexWeight": 1 },
          {
            "id": "hdr_console",
            "kind": "action_pill",
            "width": 190,
            "title": "Car Controls",
            "subtitle": "AC & Body",
            "icon": "icons/car.svg",
            "style": { "bgColor": "#BB0E3554", "borderColor": "#8838BDF8", "borderWidthPx": 1 },
            "action": { "type": "open_car_controls" }
          },
          {
            "id": "hdr_apps",
            "kind": "action_pill",
            "width": 165,
            "title": "All Apps",
            "icon": "icons/apps.svg",
            "style": { "bgColor": "#AA152236", "borderColor": "#4464748B", "borderWidthPx": 1 },
            "action": { "type": "open_drawer" }
          }
        ]
      },
      {
        "id": "main_pager",
        "type": "panel",
        "layout": "pager",
        "flexWeight": 1,
        "showDots": true,
        "indicator": { "mode": "pills", "align": "center" },
        "style": { "transparent": true },
        "children": [
          {
            "id": "page_cockpit",
            "type": "panel",
            "layout": "grid",
            "pageTitle": "EV Cockpit",
            "columns": 3,
            "rows": 2,
            "gapPx": 14,
            "style": { "transparent": true },
            "children": [
              {
                "id": "ev_card",
                "type": "panel",
                "layout": "flex_col",
                "rowSpan": 2,
                "gapPx": 12,
                "paddingPx": [24, 20, 24, 20],
                "style": {
                  "bgColor": "#D80E1A2B",
                  "bgEndColor": "#D8132942",
                  "gradientAngle": 135,
                  "borderColor": "#6638BDF8",
                  "borderWidthPx": 2
                },
                "animation": { "pressScale": 0.98, "idleEffect": "ev_reactive" },
                "action": { "type": "preset", "cmd": "ev" },
                "children": [
                  {
                    "id": "ev_hdr",
                    "kind": "text",
                    "title": "HV BATTERY • {hv.ready}",
                    "subtitle": "Range {hv.range} • Pack Min {hv.battery_temp_min}",
                    "style": { "transparent": true, "titleSizePx": 18, "subtitleSizePx": 14, "textColor": "#FF7DD3FC" }
                  },
                  {
                    "id": "ev_soc_big",
                    "kind": "text",
                    "title": "{value}",
                    "telemetryKey": "hv.soc",
                    "style": { "transparent": true, "titleSizePx": 72, "fontWeight": "bold" }
                  },
                  {
                    "id": "ev_bar",
                    "kind": "progress_bar",
                    "height": 22,
                    "telemetryKey": "hv.soc",
                    "minValue": 0,
                    "maxValue": 100,
                    "style": { "bgColor": "#551E293B", "accentColor": "#FF38BDF8", "bgEndColor": "#FF10B981", "cornerRadiusPx": 11 }
                  },
                  { "id": "ev_sp", "kind": "spacer", "flexWeight": 1 },
                  {
                    "id": "ev_aux",
                    "kind": "text",
                    "title": "12V Aux {battery12v.soc} • Plug {hv.plug_state}",
                    "style": { "transparent": true, "titleSizePx": 16, "textColor": "#FF94A3B8" }
                  }
                ]
              },
              {
                "id": "tile_navi",
                "kind": "tile",
                "title": "Navigation",
                "subtitle": "Map & Guidance",
                "icon": "icons/navi.svg",
                "action": { "type": "preset", "cmd": "map" }
              },
              {
                "id": "tile_proj",
                "kind": "tile",
                "title": "CarPlay / AA",
                "subtitle": "Phone Projection",
                "icon": "icons/projection.svg",
                "action": { "type": "preset", "cmd": "projection" }
              },
              {
                "id": "tile_climate",
                "kind": "tile",
                "title": "Climate {climate.driver_temp}",
                "subtitle": "HVAC: {value} • Fan: {climate.fan_speed}",
                "badgeText": "AC:{climate.ac}",
                "icon": "icons/climate.svg",
                "telemetryKey": "climate.on",
                "action": { "type": "car_cmd", "cmd": "climate_toggle" }
              },
              {
                "id": "tile_locks",
                "kind": "tile",
                "title": "Door Locks",
                "subtitle": "{value} • {door.any_open}",
                "icon": "icons/shield.svg",
                "telemetryKey": "door.lock_state",
                "action": { "type": "car_cmd", "cmd": "door_lock_toggle" }
              }
            ]
          },
          {
            "id": "page_controls",
            "type": "panel",
            "layout": "grid",
            "pageTitle": "Quick Controls",
            "columns": 4,
            "rows": 2,
            "gapPx": 14,
            "style": { "transparent": true },
            "children": [
              {
                "id": "c_seat_drv",
                "kind": "tile",
                "title": "Driver Heat",
                "subtitle": "{value}",
                "icon": "icons/seat.svg",
                "telemetryKey": "seat_heat.driver",
                "action": { "type": "car_cmd", "cmd": "seat_heat_driver_cycle" }
              },
              {
                "id": "c_wheel",
                "kind": "tile",
                "title": "Wheel Heat",
                "subtitle": "{value}",
                "icon": "icons/steering.svg",
                "telemetryKey": "wheel_heat",
                "action": { "type": "car_cmd", "cmd": "wheel_heat_toggle" }
              },
              {
                "id": "c_trunk",
                "kind": "tile",
                "title": "Trunk / Hatch",
                "subtitle": "{value}",
                "icon": "icons/car.svg",
                "telemetryKey": "trunk.open",
                "action": { "type": "car_cmd", "cmd": "trunk_toggle" }
              },
              {
                "id": "c_chg_door",
                "kind": "tile",
                "title": "Charge Door",
                "subtitle": "{value}",
                "icon": "icons/ev.svg",
                "telemetryKey": "charge_door.open",
                "action": { "type": "car_cmd", "cmd": "charge_door_toggle" }
              },
              {
                "id": "c_media",
                "kind": "tile",
                "title": "Radio / SXM",
                "subtitle": "Vol: {audio.volume}",
                "icon": "icons/radio.svg",
                "action": { "type": "preset", "cmd": "radio" }
              },
              {
                "id": "c_setup",
                "kind": "tile",
                "title": "Vehicle Setup",
                "subtitle": "OEM Settings",
                "icon": "icons/settings.svg",
                "action": { "type": "preset", "cmd": "vehicle_settings" }
              },
              {
                "id": "c_store",
                "kind": "tile",
                "title": "Theme Store",
                "subtitle": "Online Catalog",
                "icon": "icons/store.svg",
                "action": { "type": "open_theme_store" }
              },
              {
                "id": "c_stock",
                "kind": "tile",
                "title": "Stock Home",
                "subtitle": "OEM Launcher",
                "icon": "icons/stock.svg",
                "action": { "type": "launch_stock" }
              }
            ]
          }
        ]
      }
    ]
  }
}
```
<!-- EXAMPLE_LAYOUT_JSON_END -->
