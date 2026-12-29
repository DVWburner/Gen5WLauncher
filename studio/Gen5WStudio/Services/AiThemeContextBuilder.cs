using System;
using System.Globalization;
using System.Linq;
using System.Text;
using Gen5WStudio.Models;

namespace Gen5WStudio.Services;

/// <summary>
/// Dynamically generates a copy/pastable AI Agent Theme-Building Specification from live
/// <see cref="PresetCatalog"/>, <see cref="ThemePackModel"/>, and <see cref="ThemePackageService"/> rules.
/// Because catalogs, sensors, actions, icons, widget kinds, and versions are read directly from
/// <see cref="PresetCatalog"/> at runtime, this prompt stays automatically synchronized whenever
/// Studio is updated.
/// </summary>
public static class AiThemeContextBuilder
{
    public const string ExampleJsonStartMarker = "<!-- EXAMPLE_LAYOUT_JSON_START -->";
    public const string ExampleJsonEndMarker = "<!-- EXAMPLE_LAYOUT_JSON_END -->";

    public static string BuildPrompt(ThemePackModel? activeTheme = null, bool includeActiveThemeJson = false)
    {
        var sb = new StringBuilder(32768);

        sb.AppendLine($"# Gen5W Launcher & Gen5W Studio — AI Theme Authoring Context (Studio v{PresetCatalog.StudioVersion})");
        sb.AppendLine();
        sb.AppendLine("You are building a **ThemePack v2** theme (`layout.json` + optional assets) for **Gen5WLauncher** and **Gen5W Studio** on Hyundai / Kia / Genesis **Gen5W 12.3\" widescreen head units** (`1920x720`, Android 4.4.2 KitKat API 19).");
        sb.AppendLine("Follow every schema, file-structure, security, and rendering rule below strictly so the generated theme opens cleanly in **Gen5W Studio** AND runs at 60 fps on the car head unit without errors.");
        sb.AppendLine();

        // 1. Display & Viewport Rules
        sb.AppendLine("## 1. Display Geometry, Viewport & Theme Tokens");
        sb.AppendLine("- **Reference Canvas:** Always author coordinates and font/padding sizes against `referenceWidth: 1920` and `referenceHeight: 720`.");
        sb.AppendLine("- **OEM Top Status Bar (`tokens.showSystemBar`):**");
        sb.AppendLine("  - `true`: Keeps the stock 90px Hyundai/Kia status bar visible at the top; the launcher viewport is `1920x630` and scales vertical layout metrics by `scaleY = 0.875` (`630 / 720`).");
        sb.AppendLine("  - `false`: Fullscreen `1920x720` (`1.0x` scale). Include a `clock` widget if hiding the OEM status bar.");
        sb.AppendLine("- **Units & Theme Tokens (`tokens` object):**");
        sb.AppendLine("  - `speedUnit`: `\"mph\"` (miles / mph) or `\"kmh\"` (km / km/h) — Studio preview simulation default & offline fallback. On the vehicle, distance/speed sensors (`speed`, `odometer`, `hv.range`, `fuel.range`) automatically follow the car's live mi / km unit preference when `unit` is omitted (`\"\"`).");
        sb.AppendLine("  - `tempUnit`: `\"F\"` (°F) or `\"C\"` (°C) — Studio preview simulation default & offline fallback. On the vehicle, **all temperature sensors** (`outside_temp`, `hv.battery_temp_min`, `engine.oil_temp`, `engine.coolant_temp`, `climate.driver_temp`, `climate.passenger_temp`, and legacy `_c`/`_f` aliases) automatically follow the car's live °C / °F unit preference (`climate.temp_unit`). Prefer `outside_temp`, `hv.battery_temp_min`, `engine.oil_temp`, and `engine.coolant_temp` with `unit` omitted (`\"\"`).");
        sb.AppendLine("  - `soundMode`: `\"system\"`, `\"soft\"`, or `\"off\"`.");
        sb.AppendLine("  - `cornerRadiusPx`: Default card corner radius in px (e.g. `18`–`24`) used whenever a node omits `style.cornerRadiusPx`.");
        sb.AppendLine("  - `accentColor`, `okColor`, `warnColor`, `dangerColor`: `#AARRGGBB` or `#RRGGBB` hex colors.");
        sb.AppendLine("- **Color Format Rule (CRITICAL):** Every color string in `layout.json` MUST be `#RRGGBB` or `#AARRGGBB` hex (note Android alpha-first order: `#80112233` = 50% alpha, `R=11, G=22, B=33`). NEVER use CSS `rgba(...)`, `hsl(...)`, `#RGBA`, or named colors.");
        sb.AppendLine();

        // 2. Folder Layouts & Security Rules
        sb.AppendLine("## 2. Folder Layouts, USB Paths & Package Security Rules");
        sb.AppendLine("- **Option A — Single Theme Folder (open directly in Studio or zip for Theme Store):**");
        sb.AppendLine("  ```text");
        sb.AppendLine("  my-theme/");
        sb.AppendLine("  ├── layout.json              # REQUIRED (UTF-8 without BOM, LF line endings)");
        sb.AppendLine("  ├── thumbnail.png            # Optional 960x360 preview (Studio auto-captures on export/upload)");
        sb.AppendLine("  ├── icons/                   # Optional SVG vector icons (*.svg)");
        sb.AppendLine("  ├── img/                     # Optional element images (*.png, *.jpg, *.jpeg, *.webp)");
        sb.AppendLine("  ├── media/                   # Optional static wallpapers or GIFs (*.jpg, *.png, *.gif)");
        sb.AppendLine("  ├── fonts/                   # Optional custom fonts (*.ttf, *.otf)");
        sb.AppendLine("  └── anim/<slot_name>/        # Optional animated frame sequence");
        sb.AppendLine("      ├── frames.json          # {\"fps\": 16, \"frames\": [\"f_0001.jpg\", \"f_0002.jpg\", ...]}");
        sb.AppendLine("      └── f_0001.jpg ...");
        sb.AppendLine("  ```");
        sb.AppendLine("- **Option B — Multi-Theme Pack Folder (Studio Pack or Car FAT32 USB Drive):**");
        sb.AppendLine("  - Local Pack Folder: `<PackFolder>/packs/<theme-id>/layout.json` (each `<theme-id>` subfolder has its own `layout.json` and assets).");
        sb.AppendLine("  - Car USB Drive (installed / selectable themes): `<USB>/Gen5WLauncher/packs/<theme-id>/layout.json`.");
        sb.AppendLine("  - Car USB Live Preview Slot: `<USB>/Gen5WLauncher/pack/layout.json`.");
        sb.AppendLine("- **Theme ID Sanitization:** `id` must be lowercase `[a-z0-9_-]` (max 48 chars), matching its folder name in multi-theme packs.");
        sb.AppendLine("- **Valid Categories (`category`):** " + string.Join(", ", PresetCatalog.ThemeCategories.Select(c => $"`\"{c}\"`")));
        sb.AppendLine($"- **Recommended Compatibility Fields:** `\"formatVersion\": 2`, `\"minAppVersion\": \"{PresetCatalog.DefaultMinAppVersion}\"`, `\"compatibleVersions\": [\"{PresetCatalog.DefaultMinAppVersion}+\"]` (set `\"minAppVersion\": \"{PresetCatalog.StudioVersion}\"` if your theme uses `clockFormat`/`clockUppercase`, speed-linked `animSpeedKey` animations, `sxm_info`, `live_map`, in-theme Day/Night `\"day\"`/`background.day`, or Gas/ICE `engine.*`/`fuel.*` sensors).");
        sb.AppendLine("- **Strict Security Validator (`ThemePackageService` / `SafeThemeZipExtractor`):**");
        sb.AppendLine("  - Allowed file extensions ONLY: `.json`, `.svg`, `.png`, `.jpg`, `.jpeg`, `.webp`, `.gif`, `.ttf`, `.otf`.");
        sb.AppendLine("  - `.json` files are ONLY allowed at root `layout.json`, root `manifest.json`, and `anim/<slot>/frames.json`.");
        sb.AppendLine("  - Gen5W Studio automatically packages **only** the asset files actively referenced by `layout.json` (including `background.day.*` matching the active `background.type`, plus node `day.bitmapAsset`, `day.icon`, `day.style.bgBitmapAsset`/`bgAnimAsset`, and `style`/`day.style` `mapMask`/`mapMaskCar` assets) when building `.zip` bundles or exporting to USB.");
        sb.AppendLine("  - NEVER include `.html`, `.js`, `.sh`, `.ps1`, `.exe`, `.apk`, `.dex`, hidden OS files, symlinks, or `..` path segments.");
        sb.AppendLine("  - **KitKat Custom SVG Rules (`MiniSvgDrawable`):** Custom SVGs in `icons/*.svg` must be clean `<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\">` using `<path>`, `<circle>`, `<rect>`, `<line>`, `<polyline>`, `<polygon>` (path commands `M,L,H,V,C,S,Q,T,A,Z`; `fill`, `stroke`, `stroke-width`, `stroke-linecap`, `stroke-linejoin`, `opacity`). NEVER use `<script>`, `on*` event attributes, external `xlink:href`, `<foreignObject>`, CSS `<style>` classes, `<filter>`, `<mask>`, or `<text>`.");
        sb.AppendLine();

        // 3. Backgrounds (Static, Procedural & Animated)
        sb.AppendLine("## 3. Backgrounds — Procedural Shaders, Static Wallpapers & Animated Loops");
        sb.AppendLine("Supported `background.type` values: " + string.Join(", ", PresetCatalog.BackgroundTypes.Select(b => $"`\"{b}\"`")));
        sb.AppendLine();
        sb.AppendLine("```json");
        sb.AppendLine("\"background\": {");
        sb.AppendLine("  \"type\": \"animated_aurora\",");
        sb.AppendLine("  \"primaryColor\": \"#FF060B14\",");
        sb.AppendLine("  \"secondaryColor\": \"#FF0E1F38\",");
        sb.AppendLine("  \"accentColor\": \"#FF195F91\",");
        sb.AppendLine("  \"secondaryAccentColor\": \"#FF0E5A68\",");
        sb.AppendLine("  \"dimColor\": \"#48060B12\",");
        sb.AppendLine("  \"bitmapAsset\": \"media/wallpaper.jpg\",");
        sb.AppendLine("  \"framesDir\": \"anim/backdrop\",");
        sb.AppendLine("  \"gifAsset\": \"media/loop.gif\",");
        sb.AppendLine("  \"fps\": 16,");
        sb.AppendLine("  \"speed\": 1.0");
        sb.AppendLine("}");
        sb.AppendLine("```");
        sb.AppendLine("- **Zero-Asset Animated Shaders (`animated_aurora`, `animated_mesh`, `animated_grid`):** Render GPU/Canvas procedural motion using `primaryColor`, `secondaryColor`, `accentColor`, `secondaryAccentColor`, `dimColor`, and `speed` (`0.2`–`3.0`). Require zero external image files.");
        sb.AppendLine("- **Static Wallpaper (`bitmap`) / Gradient (`gradient`) / Solid (`solid`):**");
        sb.AppendLine("  - `bitmap`: Set `\"type\": \"bitmap\"` and `\"bitmapAsset\": \"media/wallpaper.jpg\"` (`1920x720` JPEG/PNG). Optional `dimColor` (`#48060B12` or `#00000000` for no darkening).");
        sb.AppendLine("  - `gradient` / `solid`: Uses `primaryColor` -> `secondaryColor` (plus `accentColor` glow).");
        sb.AppendLine("- **Animated Video / Frame-Sequence Wallpaper (`animated_frames` — RECOMMENDED for custom video loops on KitKat):**");
        sb.AppendLine("  1. Set `\"type\": \"animated_frames\"`, `\"framesDir\": \"anim/backdrop\"`, and `\"fps\": 16` (`8`–`20` fps recommended).");
        sb.AppendLine("  2. Place extracted JPEG frames (`960x360` or `1280x480`, JPEG quality ~80–85, 4–10 seconds, max ~120 frames, total < 12 MB) inside `anim/backdrop/f_0001.jpg`, `f_0002.jpg`, etc.");
        sb.AppendLine("  3. Create `anim/backdrop/frames.json` listing the exact frame filenames in playback order:");
        sb.AppendLine("     ```json");
        sb.AppendLine("     { \"fps\": 16, \"frames\": [\"f_0001.jpg\", \"f_0002.jpg\", \"f_0003.jpg\"] }");
        sb.AppendLine("     ```");
        sb.AppendLine("  4. Example `ffmpeg` command to convert any `.mp4`/`.mov`/`.gif` into a KitKat-safe `960x360` sequence (or use Gen5W Studio's built-in **Import Video / GIF Wallpaper** converter):");
        sb.AppendLine("     ```bash");
        sb.AppendLine("     mkdir -p anim/backdrop && ffmpeg -y -i input.mp4 -t 6 -vf \"fps=16,scale=960:360:force_original_aspect_ratio=increase,crop=960:360\" -q:v 4 anim/backdrop/f_%04d.jpg");
        sb.AppendLine("     ```");
        sb.AppendLine("- **Animated GIF Wallpaper (`animated_gif`):** Set `\"type\": \"animated_gif\"`, `\"gifAsset\": \"media/loop.gif\"` (software-decoded safely on Android 4.4; keep resolution <= `960x360` and size <= 6 MB).");
        sb.AppendLine("- **Animated Per-Card / Per-Tile Backgrounds:** Any panel or `tile` can also play its own animated loop via `style.bgAnimAsset` (`\"anim/card_wave\"` or `\"media/card.gif\"`), `style.bgAnimFps` (`15`), and `style.bgDimAlpha` (`0`–`230`, default `95`), or show a static card image via `style.bgBitmapAsset` (`\"img/card.jpg\"`).");
        sb.AppendLine("- **Speed-Linked Animation Rate (`animSpeedKey`, `animMinFps`, `animMaxFps`, `animSpeedRange` — Optional on `background` AND `style`):**");
        sb.AppendLine("  - Dynamically scales frame-sequence (`animated_frames` / `bgAnimAsset`) playback FPS from live vehicle telemetry (e.g. `\"speed_mph\"`, `\"speed_kmh\"`, `\"speed\"`, `\"car.speed\"`, `\"engine.rpm\"`, or any numeric telemetry key).");
        sb.AppendLine("  - `animMinFps`: `0`–`30` (default `0`). When effective FPS is `<= 0.05` (e.g. parked at 0 mph with `animMinFps: 0`), the animation cleanly **pauses** on the current frame and resumes smoothly as speed increases.");
        sb.AppendLine("  - `animMaxFps`: `1`–`30` (hard-capped at `30` FPS for KitKat CPU/GC safety).");
        sb.AppendLine("  - `animSpeedRange`: 2-element `[min, max]` array (e.g. `[0, 88]` for mph or `[0, 7000]` for `engine.rpm`). Linearly interpolates between `animMinFps` and `animMaxFps`, clamping below `min` and above `max`. Omit all 4 fields when not used.");
        sb.AppendLine("  ```json");
        sb.AppendLine("  \"background\": {");
        sb.AppendLine("    \"type\": \"animated_frames\",");
        sb.AppendLine("    \"framesDir\": \"anim/road_loop\",");
        sb.AppendLine("    \"fps\": 16,");
        sb.AppendLine("    \"animSpeedKey\": \"speed_mph\",");
        sb.AppendLine("    \"animMinFps\": 0,");
        sb.AppendLine("    \"animMaxFps\": 24,");
        sb.AppendLine("    \"animSpeedRange\": [0, 88]");
        sb.AppendLine("  }");
        sb.AppendLine("  ```");
        sb.AppendLine("  ```json");
        sb.AppendLine("  \"style\": {");
        sb.AppendLine("    \"bgAnimAsset\": \"anim/tach_glow\",");
        sb.AppendLine("    \"bgAnimFps\": 15,");
        sb.AppendLine("    \"animSpeedKey\": \"engine.rpm\",");
        sb.AppendLine("    \"animMinFps\": 2,");
        sb.AppendLine("    \"animMaxFps\": 30,");
        sb.AppendLine("    \"animSpeedRange\": [800, 6500]");
        sb.AppendLine("  }");
        sb.AppendLine("  ```");
        sb.AppendLine("- **In-Theme Daytime Backdrop (`background.day` — Optional):** Add a `\"day\": { ... }` object inside `background` to swap backdrop colors and/or media automatically when the car switches to daytime mode (4-second tunnel/underpass debounce on automatic car display sensor flips; boot reads, manual OEM Day/Night settings, and NEMESIS Manager `pagelook` overrides apply immediately; toggled live via Studio's Day preview). Omit empty keys or omit `day` completely if your theme is single-look. Studio only bundles `background.day` media keys matching the active `background.type`:");
        sb.AppendLine("  ```json");
        sb.AppendLine("  \"background\": {");
        sb.AppendLine("    \"type\": \"bitmap\",");
        sb.AppendLine("    \"primaryColor\": \"#FF060B14\",");
        sb.AppendLine("    \"secondaryColor\": \"#FF0E1F38\",");
        sb.AppendLine("    \"accentColor\": \"#FF195F91\",");
        sb.AppendLine("    \"secondaryAccentColor\": \"#FF0E5A68\",");
        sb.AppendLine("    \"dimColor\": \"#48060B12\",");
        sb.AppendLine("    \"bitmapAsset\": \"media/wallpaper_night.jpg\",");
        sb.AppendLine("    \"day\": {");
        sb.AppendLine("      \"primaryColor\": \"#FFF1F5F9\",");
        sb.AppendLine("      \"secondaryColor\": \"#FFE2E8F0\",");
        sb.AppendLine("      \"accentColor\": \"#FF0284C7\",");
        sb.AppendLine("      \"secondaryAccentColor\": \"#FF0D9488\",");
        sb.AppendLine("      \"dimColor\": \"#1AFFFFFF\",");
        sb.AppendLine("      \"bitmapAsset\": \"media/wallpaper_day.jpg\",");
        sb.AppendLine("      \"framesDir\": \"anim/backdrop_day\",");
        sb.AppendLine("      \"gifAsset\": \"media/loop_day.gif\",");
        sb.AppendLine("      \"videoAsset\": \"media/loop_day.mp4\"");
        sb.AppendLine("    }");
        sb.AppendLine("  }");
        sb.AppendLine("  ```");
        sb.AppendLine();

        // 4. Layout Containers & Composable Cards
        sb.AppendLine("## 4. Layout Containers (`type: \"panel\"`) & Composable Card Architecture");
        sb.AppendLine("The `root` node and any grouping container use `\"type\": \"panel\"` with one of 5 `layout` modes:");
        sb.AppendLine("- **`\"flex_col\"` / `\"flex_row\"`:** Vertical or horizontal flex stack.");
        sb.AppendLine("  - Uses `gapPx` (spacing between children in px) and `paddingPx: [left, top, right, bottom]`.");
        sb.AppendLine("  - Children with `\"flexWeight\": 1.0` (or any positive weight) share remaining main-axis space proportionally; children without `flexWeight` use explicit `width` / `height` (in `1920x720` px) or intrinsic size.");
        sb.AppendLine("  - Cross-axis positioning on children: `horizontalAlign` (`\"left\" | \"center\" | \"right\"`) in `flex_col`, `verticalAlign` (`\"top\" | \"center\" | \"bottom\"`) in `flex_row`.");
        sb.AppendLine("- **`\"grid\"`:** Uniform row/column grid.");
        sb.AppendLine("  - Panel properties: `columns` (default `3`), `rows` (default `2`), `gapPx` (default `16`), `paddingPx: [l, t, r, b]`.");
        sb.AppendLine("  - Child span properties: `colSpan` (`1..columns`), `rowSpan` (`1..rows`). Occupied multi-row/multi-column cells automatically advance subsequent siblings.");
        sb.AppendLine("- **`\"freeform\"`:** Exact pixel-positioned canvas (`1920x720` coordinate space relative to the freeform panel's inner box).");
        sb.AppendLine("  - Every child inside a `freeform` panel MUST specify `\"bounds\": [x, y, width, height]`. Children render in array order (later children layer on top of earlier children — great for layered HUD frames, wallpapers, and custom gauges).");
        sb.AppendLine("- **`\"pager\"`:** Swipeable horizontal multi-page workspace.");
        sb.AppendLine("  - Direct `children` of a `pager` MUST be `panel` nodes (e.g. `grid`, `flex_row`, or `freeform`), each with a `\"pageTitle\": \"Drive\"` label.");
        sb.AppendLine("  - **Button-Only Pages (`\"swipeEnabled\": false`):** Set `\"swipeEnabled\": false` on any direct child page of a `pager` to exclude it from touch swipe loops, `next`/`prev`, and page indicator bars/dots (omit when default `true`). Drivers can still jump directly to it via `{\"type\": \"goto_page\", \"cmd\": \"<page_id>\"}` (or explicit 0-based index) without cluttering normal swipe navigation.");
        sb.AppendLine("  - Built-in Page Bar: controlled on the `pager` node via `\"showDots\": true` (or `false` to hide) and optional `\"indicator\": { ... }` styling.");
        sb.AppendLine("  - Standalone Page Bar: set `\"showDots\": false` on the `pager` and place a `{\"id\": \"page_bar\", \"kind\": \"page_indicator\", \"indicator\": { ... }}` widget in an outer `flex_col` / `flex_row` / `freeform` panel so it stays anchored anywhere on screen.");
        sb.AppendLine("- **Composable Cards (Whole-Panel Tap Target — Studio Best Practice):**");
        sb.AppendLine("  - Any `panel` with `style.transparent` omitted or `false` renders a styled card (`bgColor`, `bgEndColor`, `gradientAngle`, `borderColor`, `borderWidthPx`, `cornerRadiusPx`, `bgAnimAsset`).");
        sb.AppendLine("  - Setting `\"action\": { ... }` on that `panel` makes the **entire card** interactive (press scale + ripple/highlight), while you freely compose `text`, `progress_bar`, `soc_ring`, and `icon` children inside it (leave child `action` omitted or `{\"type\": \"none\"}`).");
        sb.AppendLine("  - **CRITICAL Tap-Routing Rule:** If a `panel` has its own `action`, it absorbs all taps across its bounds — **buttons or child widgets placed inside a panel that has its own `action` will NOT receive taps.** Whenever a card needs multiple independent tappable buttons inside it (e.g. a Now Playing card with Prev/Play/Next buttons, or a Climate card with Temp +/- buttons), leave `action` omitted (or `{\"type\": \"none\"}`) on the outer container panel and attach `action` to the individual inner child buttons or sub-panels instead.");
        sb.AppendLine();

        // 5. Widget Kinds, Style, Indicator & Animation
        sb.AppendLine("## 5. Widget Kinds (`kind`), `style`, `indicator`, & `animation` Schema");
        sb.AppendLine("Supported leaf widget `kind` values (omit `type` or set `\"type\": \"widget\"`): " + string.Join(", ", PresetCatalog.WidgetKinds.Select(k => $"`\"{k}\"`")));
        sb.AppendLine("- `\"text\"` (alias `\"sensor\"`, `\"label\"`): Single or two-line typography/telemetry readout (`title`, optional `subtitle`, `telemetryKey`, `unit`, `wrapText`).");
        sb.AppendLine("- `\"progress_bar\"`: Horizontal or vertical live telemetry bar (`telemetryKey`, `minValue`, `maxValue`, `orientation`: `\"horizontal\" | \"vertical\"`, `showText`: `true | false`, `style.bgColor` track, `style.accentColor` -> `style.bgEndColor` fill gradient).");
        sb.AppendLine("- `\"soc_ring\"`: Circular arc gauge with live center value (`telemetryKey`, `minValue`, `maxValue`, `title`, `subtitle`, `style.iconSizePx` = ring diameter in px, default `88`).");
        sb.AppendLine("- `\"icon\"` / `\"image\"`: Renders SVG (`icon`: `\"icons/ev.svg\"` with optional `style.iconTint`) or raster image (`bitmapAsset`: `\"img/photo.png\"`, `scaleType`: `\"fit\" | \"cover\"`, `style.iconSizePx`).");
        sb.AppendLine("  - **Live Album Artwork & FM/HD/SXM Station Logos (`telemetryKey: \"media.art\"`):** Set `\"kind\": \"image\"`, `\"telemetryKey\": \"media.art\"`, `\"icon\": \"icons/disc.svg\"` (fallback icon when idle or on older launchers), and `\"scaleType\": \"cover\"` with `style.cornerRadiusPx` to display live rounded album art from CarPlay, Android Auto, Bluetooth, USB Music, or Nature Sounds — and live **FM / HD Radio & SiriusXM station/channel logos** automatically (tuner logos take priority over album covers while listening to radio).");
        sb.AppendLine("  - **Dynamic Play/Pause Icon (`telemetryKey: \"media.playing\"`):** Set `\"kind\": \"icon\"`, `\"icon\": \"icons/play.svg\"`, `\"telemetryKey\": \"media.playing\"`, and `\"action\": {\"type\": \"preset\", \"cmd\": \"media_play_pause\"}` — the icon automatically swaps between `icons/play.svg` and `icons/pause.svg` in real time (and reflects mute state on Radio/SXM sources).");
        sb.AppendLine("- `\"live_map\"`: Embedded live navigation map widget. Streams Phone Android Auto navigation via the built-in optional NEMESIS `1.3` LivePatch inside `gen5w.launcher` (when Android Auto is connected) and/or the car's OEM Navigation map out of the box, with a fixed-bounds fallback image/icon when inactive (see full JSON example & rules below).");
        sb.AppendLine("- `\"clock\"`: Default renders 2 lines: live time (`h:mm a`) + uppercase date (`EEE, MMM d`), customizable via `style.titleSizePx`, `style.subtitleSizePx`, `style.textColor`, `style.accentColor`, `style.fontFamily`.");
        sb.AppendLine("  - **Custom Single-Line Clock Format (`clockFormat` & `clockUppercase` — Optional):** Set `clockFormat` to any Java `SimpleDateFormat` pattern (`yyyy`, `yy`, `MMMM`, `MMM`, `MM`, `M`, `dd`, `d`, `EEEE`, `EEE`, `HH`, `H`, `hh`, `h`, `mm`, `ss`, `a`, literal `'...'`) to render **single-line only** (hides the secondary date line; invalid patterns fall back safely to `h:mm a`). Set `\"clockUppercase\": true` to uppercase the rendered clock string (omit when `false`).");
        sb.AppendLine("  ```json");
        sb.AppendLine("  {");
        sb.AppendLine("    \"id\": \"custom_clock\",");
        sb.AppendLine("    \"kind\": \"clock\",");
        sb.AppendLine("    \"clockFormat\": \"MMM, dd, yyyy, hh:mm a\",");
        sb.AppendLine("    \"clockUppercase\": true,");
        sb.AppendLine("    \"style\": { \"transparent\": true, \"titleSizePx\": 24, \"fontWeight\": \"bold\", \"textColor\": \"#FFF8FAFC\" }");
        sb.AppendLine("  }");
        sb.AppendLine("  ```");
        sb.AppendLine("- `\"telemetry_badge\"`: Compact top-bar sensor pill (uppercase `title` label above live `telemetryKey` value).");
        sb.AppendLine("- `\"tile\"`: Ready-made action/telemetry card with `icon`, `title`, `subtitle`, optional top-right `badgeText` pill, and `action`.");
        sb.AppendLine("- `\"action_pill\"`: Compact horizontal capsule button (`icon` + `title` + optional `subtitle`, default `cornerRadiusPx: 999`).");
        sb.AppendLine("- `\"ev_hero\"`: Large preset EV SOC + range + status card (or build a custom `panel` for full layout control).");
        sb.AppendLine("- `\"switcher_status\"`: Displays active default-home & 5-layer failsafe status (pair with `\"action\": {\"type\": \"open_switcher\"}`).");
        sb.AppendLine("- `\"page_indicator\"`: Standalone interactive page indicator bar linked to the workspace `pager`.");
        sb.AppendLine("- `\"divider\"`: 1–2px visual line using `style.borderColor`.");
        sb.AppendLine("- `\"spacer\"`: Empty flex spacer (typically `\"flexWeight\": 1` inside `flex_row` or `flex_col`).");
        sb.AppendLine();
        sb.AppendLine("### Embedded Live Map Widget (`kind: \"live_map\"`) — Complete Example & Rules");
        sb.AppendLine("```json");
        sb.AppendLine("{");
        sb.AppendLine("  \"id\": \"home_live_map\",");
        sb.AppendLine("  \"kind\": \"live_map\",");
        sb.AppendLine("  \"title\": \"Live Map\",");
        sb.AppendLine("  \"mapSource\": \"auto\",");
        sb.AppendLine("  \"bitmapAsset\": \"img/map_fallback.png\",");
        sb.AppendLine("  \"icon\": \"icons/navi.svg\",");
        sb.AppendLine("  \"scaleType\": \"cover\",");
        sb.AppendLine("  \"action\": { \"type\": \"preset\", \"cmd\": \"map\" },");
        sb.AppendLine("  \"style\": {");
        sb.AppendLine("    \"bgColor\": \"#D40D1829\",");
        sb.AppendLine("    \"borderColor\": \"#5538BDF8\",");
        sb.AppendLine("    \"borderWidthPx\": 2,");
        sb.AppendLine("    \"cornerRadiusPx\": 22,");
        sb.AppendLine("    \"phoneColorMatrix\": [0.62, 0, 0.12, 0, -10, 0, 0.88, 0.18, 0, 2, 0.04, 0.22, 1.15, 0, 18, 0, 0, 0, 1, 0],");
        sb.AppendLine("    \"phoneDayColorMatrix\": [0.96, 0.02, 0.02, 0, 14, 0.02, 0.97, 0.02, 0, 16, 0.02, 0.04, 0.98, 0, 18, 0, 0, 0, 1, 0],");
        sb.AppendLine("    \"carColorMatrix\": [0.62, 0, 0.12, 0, -10, 0, 0.88, 0.18, 0, 2, 0.04, 0.22, 1.15, 0, 18, 0, 0, 0, 1, 0],");
        sb.AppendLine("    \"carDayColorMatrix\": [0.96, 0.02, 0.02, 0, 14, 0.02, 0.97, 0.02, 0, 16, 0.02, 0.04, 0.98, 0, 18, 0, 0, 0, 1, 0],");
        sb.AppendLine("    \"mapMask\": \"img/map_mask.png\",");
        sb.AppendLine("    \"mapMaskCar\": \"img/map_mask_car.png\"");
        sb.AppendLine("  },");
        sb.AppendLine("  \"day\": {");
        sb.AppendLine("    \"bitmapAsset\": \"img/map_fallback_day.png\",");
        sb.AppendLine("    \"icon\": \"icons/navi.svg\",");
        sb.AppendLine("    \"style\": {");
        sb.AppendLine("      \"bgColor\": \"#E8F1F5F9\",");
        sb.AppendLine("      \"borderColor\": \"#550284C7\",");
        sb.AppendLine("      \"mapMask\": \"img/map_mask_day.png\",");
        sb.AppendLine("      \"mapMaskCar\": \"img/map_mask_car_day.png\"");
        sb.AppendLine("    }");
        sb.AppendLine("  }");
        sb.AppendLine("}");
        sb.AppendLine("```");
        sb.AppendLine("- **`mapSource` Priority:** `\"auto\"` (default — omit in JSON when default; prefers Phone AA -> Car OEM Nav -> Fallback), `\"car\"` (Car OEM Nav -> Fallback), or `\"phone\"` (Phone AA -> Fallback).");
        sb.AppendLine("- **Fixed-Bounds Fallback Guarantee:** `live_map` and its fallback `bitmapAsset` / `icon` (`scaleType`: `\"cover\"` default or `\"fit\"`) always render strictly inside the card's fixed layout bounds — **it never expands, shrinks, or reflows neighboring widgets** when connecting or disconnecting a live map stream.");
        sb.AppendLine("- **GPU Hardware ColorMatrix Tinting (20-float 4×5 row-major Android `ColorMatrix`):**");
        sb.AppendLine("  - `style.phoneColorMatrix` (Phone AA Night), `style.phoneDayColorMatrix` (Phone AA Day), `style.carColorMatrix` (Car OEM Nav Night), and `style.carDayColorMatrix` (Car OEM Nav Day).");
        sb.AppendLine("  - Exact format: 20 numbers arranged as 4 rows (`R`, `G`, `B`, `A`) × 5 columns `[rScale, gScale, bScale, aScale, offset(-255..255)]`. Applied in GPU hardware with zero per-frame CPU overhead. Omit any key to leave that map untinted. Gen5W Studio also includes 7 built-in presets (`Original (No Tint)`, `Midnight Cyan`, `Obsidian Circuit`, `Emerald EV`, `Amber Tactical`, `Monochrome Dark`, `Soft Day Light`).");
        sb.AppendLine("- **Soft Edge PNG Alpha Fade Masks:** `style.mapMask` (`\"img/map_mask.png\"`, PNG alpha channel fades map edges or creates custom shaped cutouts) and optional `style.mapMaskCar` (car-map-specific mask; falls back to `mapMask` when omitted). Both can also be overridden inside `day.style`.");
        sb.AppendLine("- **Conditional Fallback & Source Swaps (`map.active` & `map.source`):** Use `\"visibleWhen\": \"!map.active\"` on an overlay/placeholder card when no map is streaming, `\"visibleWhen\": \"map.active\"` for map-only HUD pills, or `\"visibleWhen\": \"map.source == 'phone'\"` / `\"map.source == 'car'\"` for source-specific badges.");
        sb.AppendLine("- **Smart Tap Action:** Pairing `live_map` with `\"action\": {\"type\": \"preset\", \"cmd\": \"map\"}` opens full-screen Android Auto when the Phone map is active, or OEM Navigation when the Car map is active.");
        sb.AppendLine();
        sb.AppendLine("### `style` Object Properties (all optional)");
        sb.AppendLine("```json");
        sb.AppendLine("\"style\": {");
        sb.AppendLine("  \"transparent\": false,");
        sb.AppendLine("  \"bgColor\": \"#D4111D2D\",");
        sb.AppendLine("  \"bgEndColor\": \"#D4162840\",");
        sb.AppendLine("  \"gradientAngle\": 135,");
        sb.AppendLine("  \"pressedColor\": \"#EE1E3A5F\",");
        sb.AppendLine("  \"borderColor\": \"#4438BDF8\",");
        sb.AppendLine("  \"borderWidthPx\": 2,");
        sb.AppendLine("  \"accentColor\": \"#FF38BDF8\",");
        sb.AppendLine("  \"textColor\": \"#FFF1F5F9\",");
        sb.AppendLine("  \"subTextColor\": \"#FF94A3B8\",");
        sb.AppendLine("  \"iconTint\": \"#FF38BDF8\",");
        sb.AppendLine("  \"cornerRadiusPx\": 20,");
        sb.AppendLine("  \"iconSizePx\": 48,");
        sb.AppendLine("  \"titleSizePx\": 24,");
        sb.AppendLine("  \"subtitleSizePx\": 15,");
        sb.AppendLine("  \"textAlign\": \"left\",");
        sb.AppendLine("  \"verticalAlign\": \"center\",");
        sb.AppendLine("  \"fontFamily\": \"sans-serif\",");
        sb.AppendLine("  \"fontWeight\": \"bold\",");
        sb.AppendLine("  \"fontItalic\": false,");
        sb.AppendLine("  \"opacity\": 1.0,");
        sb.AppendLine("  \"bgBitmapAsset\": \"img/card_bg.jpg\",");
        sb.AppendLine("  \"bgAnimAsset\": \"anim/card_loop\",");
        sb.AppendLine("  \"bgAnimFps\": 15,");
        sb.AppendLine("  \"animSpeedKey\": \"speed_mph\",");
        sb.AppendLine("  \"animMinFps\": 0,");
        sb.AppendLine("  \"animMaxFps\": 24,");
        sb.AppendLine("  \"animSpeedRange\": [0, 88],");
        sb.AppendLine("  \"bgDimAlpha\": 95,");
        sb.AppendLine("  \"phoneColorMatrix\": [0.62, 0, 0.12, 0, -10, 0, 0.88, 0.18, 0, 2, 0.04, 0.22, 1.15, 0, 18, 0, 0, 0, 1, 0],");
        sb.AppendLine("  \"phoneDayColorMatrix\": [0.96, 0.02, 0.02, 0, 14, 0.02, 0.97, 0.02, 0, 16, 0.02, 0.04, 0.98, 0, 18, 0, 0, 0, 1, 0],");
        sb.AppendLine("  \"carColorMatrix\": [0.62, 0, 0.12, 0, -10, 0, 0.88, 0.18, 0, 2, 0.04, 0.22, 1.15, 0, 18, 0, 0, 0, 1, 0],");
        sb.AppendLine("  \"carDayColorMatrix\": [0.96, 0.02, 0.02, 0, 14, 0.02, 0.97, 0.02, 0, 16, 0.02, 0.04, 0.98, 0, 18, 0, 0, 0, 1, 0],");
        sb.AppendLine("  \"mapMask\": \"img/map_mask.png\",");
        sb.AppendLine("  \"mapMaskCar\": \"img/map_mask_car.png\",");
        sb.AppendLine("  \"paddingPx\": [18, 14, 18, 14]");
        sb.AppendLine("}");
        sb.AppendLine("```");
        sb.AppendLine("### In-Theme Day / Night Overrides (`\"day\"` on ANY `panel` or widget) — Complete Example & Rules");
        sb.AppendLine("```json");
        sb.AppendLine("\"day\": {");
        sb.AppendLine("  \"bitmapAsset\": \"img/card_day.png\",");
        sb.AppendLine("  \"icon\": \"icons/navi_day.svg\",");
        sb.AppendLine("  \"style\": {");
        sb.AppendLine("    \"bgColor\": \"#E8F1F5F9\",");
        sb.AppendLine("    \"bgEndColor\": \"#E8E2E8F0\",");
        sb.AppendLine("    \"pressedColor\": \"#F0CBD5E1\",");
        sb.AppendLine("    \"borderColor\": \"#550284C7\",");
        sb.AppendLine("    \"accentColor\": \"#FF0284C7\",");
        sb.AppendLine("    \"textColor\": \"#FF0F172A\",");
        sb.AppendLine("    \"subTextColor\": \"#FF475569\",");
        sb.AppendLine("    \"iconTint\": \"#FF0284C7\",");
        sb.AppendLine("    \"bgBitmapAsset\": \"img/panel_day.jpg\",");
        sb.AppendLine("    \"bgAnimAsset\": \"anim/panel_day\",");
        sb.AppendLine("    \"bgDimAlpha\": 40,");
        sb.AppendLine("    \"mapMask\": \"img/map_mask_day.png\",");
        sb.AppendLine("    \"mapMaskCar\": \"img/map_mask_car_day.png\"");
        sb.AppendLine("  }");
        sb.AppendLine("}");
        sb.AppendLine("```");
        sb.AppendLine("- **Supported Node `\"day\"` Keys:** Optional node-level `bitmapAsset` and `icon` (for `image`, `icon`, `tile`, `action_pill`, `live_map`) plus optional `day.style` overrides (`bgColor`, `bgEndColor`, `pressedColor`, `borderColor`, `accentColor`, `textColor`, `subTextColor`, `iconTint`, `bgBitmapAsset`, `bgAnimAsset`, `bgDimAlpha`, `mapMask`, `mapMaskCar`). Layout/sizing fields never change between night and day.");
        sb.AppendLine("- **Zero-Rebuild In-Place Swap:** Night <-> Day transitions mutate styles, artwork, masks, and card media strictly **in place** — the layout hierarchy is NOT rebuilt, the current page is preserved, and active `live_map` streams stay continuously connected without reconnecting or flickering.");
        sb.AppendLine("- **4-Second Tunnel Debounce & `car.day_mode`:** On the vehicle, automatic car display/headlight sensor flips (`CarLight` / `IVideoSetupService`) wait `4s` before switching so driving through tunnels or underpasses never flashes the screen (initial boot reads, manual OEM Day/Night settings, and NEMESIS Manager `pagelook` overrides apply immediately). Use the local `car.day_mode` telemetry key (`DAY` / `NIGHT`, `1` / `0`) for day/night status badges or `visibleWhen` rules.");
        sb.AppendLine("- **`gradientAngle` Android Octants:** `0` (Left->Right), `45` (BottomLeft->TopRight), `90` (Bottom->Top), `135` (BottomRight->TopLeft), `180` (Right->Left), `225` (TopRight->BottomLeft), `270` (Top->Bottom), `315` (TopLeft->BottomRight).");
        sb.AppendLine("- **Fonts (`style.fontFamily`):** Built-in presets: " + string.Join(", ", PresetCatalog.FontPresets.Where(f => !string.IsNullOrEmpty(f)).Select(f => $"`\"{f}\"`")) + ", OR a bundled font file path `\"fonts/myfont.ttf\"` / `\"fonts/myfont.otf\"`.");
        sb.AppendLine("- **Idle & Press Animations (`animation` object on any panel or widget):**");
        sb.AppendLine("  - `pressScale`: e.g. `0.96`");
        sb.AppendLine("  - `enterDelayMs`: `0..1500`, `enterDurationMs`: `120..900`");
        sb.AppendLine("  - `idleEffect`: " + string.Join(", ", PresetCatalog.IdleEffects.Select(fx => $"`\"{fx}\"`")));
        sb.AppendLine("  - `idleSpeed`: `0.4`–`2.5` (default `1.0`), `idleIntensity`: `0.3`–`2.0` (default `1.0`).");
        sb.AppendLine("- **Pager `indicator` Object Properties (on `pager` panel or `page_indicator` widget):**");
        sb.AppendLine("  - `mode`: `\"pills\"` (shows `pageTitle` chips), `\"numbers\"` (`1, 2, 3`), `\"dots\"` (compact capsules), or `\"none\"`.");
        sb.AppendLine("  - `align`: `\"left\" | \"center\" | \"right\"`, `activeFillColor`, `inactiveFillColor`, `activeBorderColor`, `inactiveBorderColor`, `activeTextColor`, `inactiveTextColor`, `fontFamily`, `fontWeight`, `fontItalic`, `textSizePx`, `cornerRadiusPx`, `borderWidthPx`, `gapPx`, `padXPx`, `padYPx`, `dotWidthPx`, `dotHeightPx`, `activeDotWidthPx`.");
        sb.AppendLine("- **Conditional Visibility (`visibleWhen` & `hideMode` on ANY panel or widget):**");
        sb.AppendLine($"  - `visibleWhen`: Optional live telemetry rule string (omit or `\"\"` = always visible; max `{VisibilityRuleEvaluator.MaxExpressionLength}` chars). Supports `||`/`OR`, `&&`/`AND`, `!`/`NOT`, `(...)`, comparisons `==`, `!=`, `>=`, `<=`, `>`, `<`, numbers, quoted strings (`'PARK'`, `'CarPlay'`, `'N'`, `'phone'`, `'car'`), state words (`PARK`, `DRIVE`, `ON`, `OFF`, `OPEN`, `CLOSED`, `CHARGING`, `IDLE`, `READY`, `STANDBY`, `MOVING`, `STOPPED`, `LOCKED`, `UNLOCKED`, `PLAYING`, `PAUSED`, `MUTED`, `ACTIVE`, `OK`, `LOW`, `MED`, `HIGH`, `FAULT`, `LO`, `HI`, `AUTO`, `DAY`, `NIGHT`, `PHONE`, `CAR`, `NONE`), and bare truthy checks (`gear.park`, `!gear.park`, `moving`, `charging`, `door.any_open`, `media.playing`, `hv.utility_mode`, `engine.running`, `map.active`, `car.day_mode`).");
        sb.AppendLine("  - Examples: `\"visibleWhen\": \"gear.park\"`, `\"visibleWhen\": \"speed_mph >= 30\"`, `\"visibleWhen\": \"hv.soc < 20 && !charging\"`, `\"visibleWhen\": \"hv.utility_mode\"`, `\"visibleWhen\": \"engine.drive_mode == 'N'\"`, `\"visibleWhen\": \"map.active\"`, `\"visibleWhen\": \"!map.active\"`, `\"visibleWhen\": \"map.source == 'phone'\"`, `\"visibleWhen\": \"map.source == 'car'\"`, `\"visibleWhen\": \"car.day_mode\"`, `\"visibleWhen\": \"!car.day_mode\"`.");
        sb.AppendLine("  - `hideMode`: `\"hidden\"` (default, omit when default -> `View.INVISIBLE`, keeps layout slot reserved so grids never jump while driving) or `\"collapse\"` (`View.GONE`, reclaims layout space in flex/grid containers).");
        sb.AppendLine("  - Safety guarantee: blank or malformed `visibleWhen` expressions always fail open to visible and never throw.");
        sb.AppendLine();

        // 6. Live Telemetry Binding & Full Sensor Catalog
        sb.AppendLine("## 6. Live Telemetry Binding Rules & Complete Sensor Catalog");
        sb.AppendLine("- **Primary Sensor (`telemetryKey`):** Bind a widget (`text`, `progress_bar`, `soc_ring`, `telemetry_badge`, `tile`, `action_pill`) to any sensor key below.");
        sb.AppendLine("  - If `title` is empty or `\"{value}\"` on a `text` widget, it displays the formatted live value (e.g. `\"78%\"`, `\"72°F\"`, `\"LOCKED\"`).");
        sb.AppendLine("  - On `tile` or `action_pill`, if `title` is static (e.g. `\"Climate\"`) and `subtitle` is empty or `\"State: {value}\"`, `{value}` resolves `telemetryKey` automatically.");
        sb.AppendLine("- **Multi-Sensor String Interpolation (`{any_sensor_key}`):** `title`, `subtitle`, and `badgeText` can embed **any number** of sensor keys in curly braces, e.g. `\"subtitle\": \"SOC {hv.soc} • Range {hv.range} • Pack {hv.battery_temp_min}\"`.");
        sb.AppendLine("- **Custom `unit` Override:** Leave `unit` omitted/empty to use the sensor's smart formatted string (respecting `tokens.speedUnit` and `tokens.tempUnit`), or set `unit` explicitly when needed.");
        sb.AppendLine("- **Direct Standalone Vehicle Bus Notes (Standalone Native NEMESIS, no HMG-API required):**");
        sb.AppendLine("  - `tyre.fl_psi`, `tyre.fr_psi`, `tyre.rl_psi`, `tyre.rr_psi` decode live CAN-FD `0x03A1` TPMS pressures once rolling (automatically falling back to `\"OK\"` / `\"LOW\"` while parked before TPMS RF sensors wake, and supporting `\"psi\"`, `\"bar\"`, or `\"kPa\"` `unit` overrides).");
        sb.AppendLine("  - `energy.drivetrain_kw`, `energy.climate_kw`, `energy.electronics_w`, and `energy.care_kw` report live EV Energy Flow directly from `IHEVService` with zero HMG-API dependency.");
        sb.AppendLine("  - **EV Utility Mode (`hv.utility_mode` + `utility_mode_toggle` / `utility_mode_on` / `utility_mode_off`):** `hv.utility_mode` reports live VCU Utility Mode state (`ON` / `OFF`, `1` / `0`) with active-state widget highlighting and `visibleWhen` support. The paired `car_cmd` controls enforce fail-closed PARK (`gear.park == 1`) and EV Ready preconditions before engaging.");
        sb.AppendLine("  - **Hybrid / HEV Fuel Economy (`hev.average`, `hev.secondary`, `hev.secondary_label`):** Demand-gated (only polled when the active theme references a `hev.*` key — zero overhead on pure EVs). Leave `unit` empty to display the car's native `AVG_FCU` unit (`km/L`, `L/100km`, `MPG`), or set `unit` to `\"km/L\"`, `\"L/100km\"`, or `\"MPG\"` to force unit conversion.");
        sb.AppendLine("  - **Gas / ICE & N-Series Performance Telemetry (18 sensors — `engine.*`, `fuel.*`, `gear.position`):** Strictly **demand-gated** (zero overhead on pure EV themes — `INModeService` and ICE HSCAN polling activate only when the active theme references an `engine.*`, `fuel.*`, or `gear.position` key). `engine.oil_temp` and `engine.coolant_temp` automatically follow the car's live °C / °F preference (holding the last valid temperature across quiet event-driven OEM gaps); `fuel.range` automatically follows the car's live mi / km preference; `engine.boost_psi` defaults to `\"psi\"` (floored at `0.0` at idle/vacuum) and supports optional `\"bar\"` or `\"kPa\"` `unit` overrides; `engine.drive_mode` emits `\"NORMAL\"`, `\"SPORT\"`, `\"ECO\"`, `\"CUSTOM 1\"`, `\"N\"`, or `\"CUSTOM 2\"` (filtering transient OEM code `15`).");
        sb.AppendLine("  - **Live Map & Display Mode (`map.active`, `map.source`, `car.day_mode`):** Local launcher telemetry keys (never sent over CAN/HomeSwitcher IPC). `map.active` reports `ACTIVE`/`OFF` (`1`/`0`), `map.source` reports `phone`/`car`/`none`, and `car.day_mode` reports `DAY`/`NIGHT` (`1`/`0`). Pair with `visibleWhen` (e.g. `\"!map.active\"`, `\"map.source == 'phone'\"`, or `\"car.day_mode\"`) for dynamic map overlays or day/night badges.");
        sb.AppendLine("  - **Radio, SiriusXM & Audio Mute (`media.art`, `audio.muted`, `sxm_info`):** Live FM/HD Radio and SiriusXM station/channel logos flow automatically through `media.art` on compatible head units (no theme JSON changes needed). Bind `audio.muted` (`MUTED`/`ACTIVE`, `1`/`0`) for mute state indicators or `visibleWhen` rules, and optionally wire a button to `{\"type\": \"sxm_info\"}` to open the Radio / SiriusXM diagnostics popup.");
        sb.AppendLine();
        sb.AppendLine("### Available Live Telemetry Keys (`telemetryKey`)");
        foreach (var s in PresetCatalog.TelemetrySensors)
        {
            if (s.IsHeader)
            {
                string cleanHdr = s.Display.Replace("────", "").Trim();
                sb.AppendLine();
                sb.AppendLine($"#### {cleanHdr}");
                continue;
            }
            if (string.IsNullOrEmpty(s.Key)) continue;
            string unitNote = string.IsNullOrEmpty(s.DefaultUnit) ? "auto" : s.DefaultUnit;
            sb.AppendLine(string.Create(CultureInfo.InvariantCulture,
                $"- `{s.Key}` — {s.Display} (unit: `{unitNote}`, gauge range: `{s.DefaultMin}`..`{s.DefaultMax}`)"));
        }
        sb.AppendLine();

        // 7. Interactive Actions, OEM Shortcuts & Live Car Controls
        sb.AppendLine("## 7. Tap Actions (`action`) — Launcher Built-ins, OEM Shortcuts (`preset`), & Live Car Controls (`car_cmd`)");
        sb.AppendLine("Attach an `action` object to any interactive `panel`, `tile`, `action_pill`, `icon`, `image`, `live_map`, `text`, `soc_ring`, or `ev_hero`:");
        sb.AppendLine("- **Built-in Launcher Actions:**");
        sb.AppendLine("  - `{\"type\": \"open_drawer\"}` — Open All Apps & Stock Menu Drawer");
        sb.AppendLine("  - `{\"type\": \"open_car_controls\"}` — Open Live Car Controls Popup Console (AC, Doors, Hatch, Windows, Seats)");
        sb.AppendLine("  - `{\"type\": \"open_theme_store\"}` — Open Online Theme Store");
        sb.AppendLine("  - `{\"type\": \"open_themes\"}` — Open Installed Themes & USB Importer");
        sb.AppendLine("  - `{\"type\": \"open_switcher\"}` — Open Home Switcher & 5-Layer Failsafe Dialog");
        sb.AppendLine("  - `{\"type\": \"open_stock_tester\"}` — Open Stock Shortcut Diagnostic Tester");
        sb.AppendLine("  - `{\"type\": \"sxm_info\"}` — Open FM / HD Radio & SiriusXM Diagnostics Dialog");
        sb.AppendLine("  - `{\"type\": \"launch_stock\"}` — Jump to Original Hyundai/Kia Stock Home Screen");
        sb.AppendLine("  - `{\"type\": \"launch_climate\"}` — Open OEM Climate Control Screen (auto-detects car firmware)");
        sb.AppendLine("  - `{\"type\": \"goto_page\", \"cmd\": \"next\"}` — Switch pager page (`\"next\"`, `\"prev\"`, a page's `id` like `\"page_controls\"`, or 0-based page index `\"0\"`, `\"1\"`, `\"2\"`...; works with `\"swipeEnabled\": false` button-only pages too)");
        sb.AppendLine("  - `{\"type\": \"toggle_bar\"}` — Toggle 90px OEM System Status Bar");
        sb.AppendLine("  - `{\"type\": \"cycle_sound\"}` — Cycle Click Sound (`system` / `soft` / `off`)");
        sb.AppendLine("  - `{\"type\": \"toggle_bg\"}` — Cycle Backdrop Preview Mode");
        sb.AppendLine("- **Custom Android Component / Fuzzy App Search Actions (for NEMESIS, sideloaded, or future apps):**");
        sb.AppendLine("  - Smart App Search: `{\"type\": \"launch_search\", \"cmd\": \"Battery Watchdog\"}` (searches installed NEMESIS IDs, Android launcher apps, HMG-API mods, and OEM apps by exact ID, exact name, starts-with, or contains; supports comma-separated fallbacks like `\"Precondition, com.paytondev.precondition\"`).");
        sb.AppendLine("  - Driver-Bindable Custom Slot: `{\"type\": \"launch_search\", \"cmd\": \"slot:1\"}` (first tap on the headunit opens an on-car app picker and saves the driver's choice; long-press any `launch_search` button to rebind).");
        sb.AppendLine("  - Direct Activity launch: `{\"type\": \"launch\", \"package\": \"org.videolan.vlc\", \"class\": \"org.videolan.vlc.StartActivity\"}` (omit `class` to launch package default launcher activity; use `\"root_start\"` or `\"root_service\"` for non-exported OEM components).");
        sb.AppendLine("  - Broadcast: `{\"type\": \"broadcast\", \"intentAction\": \"com.example.ACTION\", \"package\": \"com.example\", \"extraKey\": \"k\", \"extraType\": \"int\", \"extraVal\": \"1\"}` (or `\"root_broadcast\"`).");
        sb.AppendLine("- **OEM Head-Unit Shortcuts (`{\"type\": \"preset\", \"cmd\": \"<cmd>\"}`) & Direct Vehicle Controls (`{\"type\": \"car_cmd\", \"cmd\": \"<cmd>\"}`):**");
        sb.AppendLine("  > Tip: For `car_cmd` buttons, bind `telemetryKey` to the paired sensor shown below and use `\"{value}\"` in `subtitle` so the button reflects live vehicle state!");

        foreach (var p in PresetCatalog.ActionPresets)
        {
            if (p.IsHeader)
            {
                string cleanHdr = p.Display.Replace("────", "").Trim();
                sb.AppendLine();
                sb.AppendLine($"#### {cleanHdr}");
                continue;
            }
            if (p.ActionType == "none") continue;
            string cmdPart = string.IsNullOrEmpty(p.Cmd)
                ? $"{{\"type\": \"{p.ActionType}\"}}"
                : $"{{\"type\": \"{p.ActionType}\", \"cmd\": \"{p.Cmd}\"}}";
            string sensorPart = string.IsNullOrEmpty(p.DefaultSensorKey)
                ? ""
                : $" -> pair with `telemetryKey: \"{p.DefaultSensorKey}\"`";
            sb.AppendLine($"- `{cmdPart}` — {p.Display}{sensorPart}");
        }
        sb.AppendLine();
        sb.AppendLine("- **Additional Per-Window Partial / Inching Commands (`car_cmd`):** For `fl`, `fr`, `rl`, or `rr`, you may also use `window_<pos>_half` (50%), `window_<pos>_vent` (25%), `window_<pos>_inch_up` (~1\" up), or `window_<pos>_inch_down` (~1\" down).");
        sb.AppendLine();

        // 8. Built-in Icons & Validated Complete Example
        sb.AppendLine("## 8. Built-in Vector Icons (Always Available Without Extra Files)");
        sb.AppendLine($"Gen5W Launcher & Gen5W Studio bundle these {PresetCatalog.BuiltInIcons.Count} crisp SVG icons automatically:");
        sb.AppendLine(string.Join(", ", PresetCatalog.BuiltInIcons.Select(i => $"`\"{i}\"`")));
        sb.AppendLine();

        sb.AppendLine("## 9. Complete Validated ThemePack v2 `layout.json` Example");
        sb.AppendLine(ExampleJsonStartMarker);
        sb.AppendLine("```json");
        sb.AppendLine(BuildCanonicalExampleJson().TrimEnd());
        sb.AppendLine("```");
        sb.AppendLine(ExampleJsonEndMarker);

        if (includeActiveThemeJson && activeTheme != null)
        {
            sb.AppendLine();
            sb.AppendLine($"## 10. Currently Open Theme (`{activeTheme.Name}` — `{activeTheme.Id}`) for Remixing / Editing");
            sb.AppendLine("```json");
            sb.AppendLine(activeTheme.ToJsonString().TrimEnd());
            sb.AppendLine("```");
        }

        return sb.ToString().Replace("\r\n", "\n");
    }

    public static string BuildCanonicalExampleJson()
    {
        return $$"""
        {
          "formatVersion": 2,
          "id": "neon-horizon-ev",
          "name": "Neon Horizon EV",
          "author": "AI Theme Builder",
          "version": "1.0.0",
          "revision": 1,
          "category": "EV & Telemetry",
          "minAppVersion": "{{PresetCatalog.DefaultMinAppVersion}}",
          "compatibleVersions": [
            "{{PresetCatalog.DefaultMinAppVersion}}+"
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
                    "telemetryKey": "outside_temp",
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
        """;
    }

    public static string ExtractEmbeddedExampleJson(string promptText)
    {
        int s = promptText.IndexOf(ExampleJsonStartMarker, StringComparison.Ordinal);
        int e = promptText.IndexOf(ExampleJsonEndMarker, StringComparison.Ordinal);
        if (s < 0 || e <= s)
            throw new InvalidOperationException("AI Context prompt missing example JSON markers.");
        string block = promptText.Substring(s + ExampleJsonStartMarker.Length, e - (s + ExampleJsonStartMarker.Length)).Trim();
        if (block.StartsWith("```json", StringComparison.Ordinal))
            block = block["```json".Length..];
        if (block.EndsWith("```", StringComparison.Ordinal))
            block = block[..^3];
        return block.Trim();
    }
}
