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
        new("NEW", "In-Editor Snapshot Tray & Upload Snapshot Picker",
            "Click \U0001F4F7 Snap right on the preview toolbar as you switch pages, Day/Night, charging, or Live Map states to save labeled 1280\u00D7480 PNG snapshots per theme (stored safely outside your theme folder). Open Upload to Theme Store to visually pick up to 5 snapshots, reorder #1\u2013#5, or promote any snapshot as your Cover thumbnail."),
        new("NEW", "Theme Store Multi-Screenshot & Demo Video Uploads",
            "Attach up to 5 extra screenshots (from your Snapshot Tray, Snap Current, or auto-resized image files) plus a Demo Video (.mp4/.mov H.264/HEVC or animated .gif up to 15s) \u2014 server auto-transcodes to KitKat-ready silent H.264 MP4 with zero ffmpeg needed in Studio."),
        new("NEW", "In-Studio & In-Car Theme Store Gallery & Video Preview",
            "Browse Store cards with Video and +N Photos pills, switch between Cover, extra screenshots, and looping demo video previews directly inside Studio and the in-car Theme Store."),
        new("NEW", "Revision Media Carry-Forward & 95 MB Upload Guard",
            "Keep existing Store screenshots & demo video on revision updates with one checkbox (without touching manifest.json inside your .zip), backed by a live 95 MB Cloudflare upload size meter.")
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
