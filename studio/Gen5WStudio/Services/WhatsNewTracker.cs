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
        new("NEW", "Button-Only Pages",
            "Uncheck \"Swipeable\" on any pager page to keep sub-pages out of swipe loops and page bars while still opening them with a goto_page button."),
        new("NEW", "Conditional Show & Hide Rules",
            "Show or hide any widget or panel live based on car state (Park, Driving, Charging, Doors, Low Battery, Media, or custom rules) with one-click presets and live canvas preview."),
        new("NEW", "Hybrid (HEV / PHEV) Fuel Economy Sensors",
            "Bind widgets to live hybrid fuel economy sensors (hev.average, hev.secondary, hev.secondary_label) with MPG, km/L, and L/100km support."),
        new("FIXED", "Climate Sync & CarPlay Media Controls",
            "Improved dual-zone climate SYNC behavior and CarPlay play/pause & track progress reliability on newer Gen5W head unit firmware."),
        new("UPDATED", "Synced AI Theme Context",
            "The AI Context prompt now documents button-only pages, conditional visibility rules, and hybrid economy sensors automatically.")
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
