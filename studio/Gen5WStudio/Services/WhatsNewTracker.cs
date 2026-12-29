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
        new("NEW", "Embedded Live Map (Car OEM + Android Auto)",
            "Add live_map cards streaming Car OEM Navigation or Android Auto directly on your home screen with fixed-bounds fallbacks, 7 GPU tint presets, and PNG edge masks."),
        new("NEW", "In-Theme Day & Night Switching",
            "Define instant in-place daytime colors, wallpapers, icons, and map masks via background.day and node \"day\" overrides — with 4s tunnel debounce and live Studio preview."),
        new("NEW", "Gas / ICE & N-Series Performance Telemetry",
            "18 demand-gated sensors for RPM, boost, oil & coolant temp, HP/torque, G-force, N drive modes, fuel level, DTE, and gear position — with zero overhead on EVs."),
        new("NEW", "Unified NEMESIS v1.3 Package & Store Icon",
            "Single gen5w.launcher package now bundles the optional zero-OEM-code Android Auto LivePatch, NEMESIS Store icon, and 9 in-car NEMESIS Manager settings."),
        new("IMPROVED", "Smoother Swiping, Studio 134-Sensor Parity & AI Context",
            "Added SwipeHold animation pausing, a 4 MB animation cache cap, seamless Launcher activity migration, plus upgraded Windows & macOS Studio tools and AI Context.")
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
