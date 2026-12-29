using System;
using System.Collections.Generic;
using System.IO;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace Gen5WStudio.Services;

public sealed class WhatsNewHighlight
{
    public string Badge { get; }
    public string Title { get; }
    public string Summary { get; }

    public WhatsNewHighlight(string badge, string title, string summary)
    {
        Badge = badge;
        Title = title;
        Summary = summary;
    }
}

/// <summary>
/// Persists lightweight Studio user settings (including <c>lastSeenWhatsNewVersion</c>)
/// so the "What's New" dialog appears automatically at most once per Studio version.
/// </summary>
public static class WhatsNewTracker
{
    private static readonly object FileLock = new();
    private static readonly UTF8Encoding Utf8NoBom = new(encoderShouldEmitUTF8Identifier: false);
    private static readonly JsonSerializerOptions JsonOpts = new()
    {
        WriteIndented = true,
        PropertyNameCaseInsensitive = true
    };

    private sealed class StudioSettingsModel
    {
        [JsonPropertyName("lastSeenWhatsNewVersion")]
        public string? LastSeenWhatsNewVersion { get; set; }

        [JsonExtensionData]
        public Dictionary<string, JsonElement>? ExtensionData { get; set; }
    }

    public static string DefaultSettingsPath
    {
        get
        {
            if (OperatingSystem.IsMacOS())
            {
                return Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),
                    "Library",
                    "Application Support",
                    "Gen5WStudio",
                    "settings.json");
            }

            return Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "Gen5WStudio",
                "settings.json");
        }
    }

    public static string DialogTitle => $"What's New in Gen5W Studio v{PresetCatalog.StudioVersion}";

    public static string DialogSubtitle =>
        "Here are the latest theme design tools, vehicle telemetry upgrades, and reliability improvements.";

    public static IReadOnlyList<WhatsNewHighlight> Highlights { get; } = new List<WhatsNewHighlight>
    {
        new("FIXED", "Bluetooth Audio Play/Pause & Track Controls",
            "Fixed Bluetooth Audio play/pause and next/previous track buttons directly from the Home Now Playing card."),
        new("NEW", "Quiet Mode Automatic Fader Fallback",
            "Automatic front-speaker fader fallback with per-driver restore on vehicles without OEM Rear Care / Quiet Mode."),
        new("NEW", "Per-Driver Android Auto / CarPlay Full-Screen Toggle",
            "Toggle full-screen vs split-screen phone projection per driver profile inside the Switcher panel (parked safety guarded)."),
        new("NEW", "FM/HD Radio & SiriusXM Logos, Preset Skipping & Mute",
            "Station and channel logos now flow automatically through Now Playing artwork alongside saved preset skipping, radio mute, and Radio / SXM diagnostics (sxm_info)."),
        new("NEW", "Custom Clock Formats & Speed-Linked Animation FPS",
            "Format clock widgets on a single line with SimpleDateFormat patterns + uppercase, and scale bgAnimAsset / animated wallpaper FPS dynamically from vehicle speed or RPM (0–30 FPS).")
    };

    public static bool ShouldShowForVersion(string? currentVersion = null, string? settingsFilePath = null)
    {
        string target = string.IsNullOrWhiteSpace(currentVersion) ? PresetCatalog.StudioVersion : currentVersion.Trim();
        if (string.IsNullOrWhiteSpace(target)) return false;

        string path = ResolvePath(settingsFilePath);
        lock (FileLock)
        {
            var model = ReadNoThrow(path);
            return !string.Equals(model.LastSeenWhatsNewVersion?.Trim(), target, StringComparison.OrdinalIgnoreCase);
        }
    }

    public static void MarkSeen(string? currentVersion = null, string? settingsFilePath = null)
    {
        string target = string.IsNullOrWhiteSpace(currentVersion) ? PresetCatalog.StudioVersion : currentVersion.Trim();
        if (string.IsNullOrWhiteSpace(target)) return;

        string path = ResolvePath(settingsFilePath);
        lock (FileLock)
        {
            var model = ReadNoThrow(path);
            if (string.Equals(model.LastSeenWhatsNewVersion?.Trim(), target, StringComparison.OrdinalIgnoreCase))
                return;

            model.LastSeenWhatsNewVersion = target;
            WriteAtomic(path, model);
        }
    }

    public static string? GetLastSeenVersion(string? settingsFilePath = null)
    {
        string path = ResolvePath(settingsFilePath);
        lock (FileLock)
        {
            return ReadNoThrow(path).LastSeenWhatsNewVersion;
        }
    }

    private static string ResolvePath(string? overridePath) =>
        string.IsNullOrWhiteSpace(overridePath) ? DefaultSettingsPath : overridePath.Trim();

    private static StudioSettingsModel ReadNoThrow(string path)
    {
        try
        {
            if (!File.Exists(path)) return new StudioSettingsModel();
            string json = File.ReadAllText(path);
            if (string.IsNullOrWhiteSpace(json)) return new StudioSettingsModel();
            return JsonSerializer.Deserialize<StudioSettingsModel>(json, JsonOpts) ?? new StudioSettingsModel();
        }
        catch
        {
            return new StudioSettingsModel();
        }
    }

    private static void WriteAtomic(string path, StudioSettingsModel model)
    {
        try
        {
            string? dir = Path.GetDirectoryName(path);
            if (!string.IsNullOrWhiteSpace(dir)) Directory.CreateDirectory(dir);
            string json = JsonSerializer.Serialize(model, JsonOpts);
            string tempPath = path + ".tmp_" + Guid.NewGuid().ToString("N")[..6];
            try
            {
                File.WriteAllText(tempPath, json, Utf8NoBom);
                File.Move(tempPath, path, overwrite: true);
            }
            finally
            {
                if (File.Exists(tempPath))
                {
                    try { File.Delete(tempPath); } catch { }
                }
            }
        }
        catch
        {
            // Never crash startup if local app data is read-only
        }
    }
}
