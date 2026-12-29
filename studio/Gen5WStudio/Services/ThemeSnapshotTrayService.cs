using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using Gen5WStudio.Models;

namespace Gen5WStudio.Services;

public sealed class ThemeSnapshotEntry
{
    [JsonPropertyName("id")]
    public string Id { get; set; } = "";

    [JsonPropertyName("fileName")]
    public string FileName { get; set; } = "";

    [JsonPropertyName("label")]
    public string Label { get; set; } = "";

    [JsonPropertyName("pageLabel")]
    public string PageLabel { get; set; } = "";

    [JsonPropertyName("isDayMode")]
    public bool IsDayMode { get; set; }

    [JsonPropertyName("createdUtc")]
    public string CreatedUtc { get; set; } = "";

    [JsonPropertyName("width")]
    public int Width { get; set; }

    [JsonPropertyName("height")]
    public int Height { get; set; }

    [JsonPropertyName("sizeBytes")]
    public long SizeBytes { get; set; }

    [JsonIgnore]
    public string DimensionsLabel => Width > 0 && Height > 0 ? $"{Width}\u00D7{Height}" : "";

    [JsonIgnore]
    public string FriendlySizeLabel => StoreMediaHelper.FormatSize(SizeBytes);
}

/// <summary>
/// Per-theme editor Snapshot Tray persisted strictly OUTSIDE theme workspaces
/// under LocalApplicationData/Gen5WStudio/Snapshots/&lt;safeThemeId&gt;/ so
/// ThemePackageService audits and ZIP exports are never polluted.
/// </summary>
public static class ThemeSnapshotTrayService
{
    public const int MaxSnapshotsPerTheme = 24;
    private const string IndexFileName = "snapshots.json";

    private static readonly object FileLock = new();
    private static readonly UTF8Encoding Utf8NoBom = new(encoderShouldEmitUTF8Identifier: false);
    private static readonly JsonSerializerOptions JsonOpts = new()
    {
        WriteIndented = true,
        PropertyNameCaseInsensitive = true
    };

    private static readonly HashSet<string> ReservedWindowsNames = new(StringComparer.OrdinalIgnoreCase)
    {
        "con", "prn", "aux", "nul",
        "com1", "com2", "com3", "com4", "com5", "com6", "com7", "com8", "com9",
        "lpt1", "lpt2", "lpt3", "lpt4", "lpt5", "lpt6", "lpt7", "lpt8", "lpt9"
    };

    /// <summary>
    /// Optional root override used by automated --self-test runs to isolate snapshot I/O
    /// from the user's real LocalApplicationData folder.
    /// </summary>
    public static string? RootDirectoryOverride { get; set; }

    public static string DefaultSnapshotsRoot => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "Gen5WStudio",
        "Snapshots");

    public static string SafeThemeFolder(string? themeId)
    {
        string safe = PackWorkspaceService.SanitizeId(themeId);
        if (ReservedWindowsNames.Contains(safe))
            safe = "theme_" + safe;
        return safe;
    }

    public static string GetThemeSnapshotsDir(string? themeId)
    {
        string root = string.IsNullOrWhiteSpace(RootDirectoryOverride)
            ? DefaultSnapshotsRoot
            : RootDirectoryOverride.Trim();
        return Path.Combine(root, SafeThemeFolder(themeId));
    }

    public static ThemeSnapshotEntry SaveSnapshot(
        string? themeId,
        byte[] pngBytes,
        string? label,
        string? pageLabel = null,
        bool isDayMode = false)
    {
        if (pngBytes == null || pngBytes.Length == 0)
            throw new ArgumentException("Snapshot PNG bytes must not be empty.", nameof(pngBytes));

        var info = StoreMediaHelper.TryInspectImageBytes(pngBytes);
        if (!info.IsValid || !string.Equals(info.ContentType, "image/png", StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException(info.Error ?? "Snapshot data must be a valid PNG image.");

        DateTime utcNow = DateTime.UtcNow;
        string shortId = Guid.NewGuid().ToString("N")[..8];
        string fileName = $"{utcNow:yyyyMMdd_HHmmss_fff}_{shortId}.png";
        string cleanPage = (pageLabel ?? "").Trim();
        string cleanLabel = string.IsNullOrWhiteSpace(label)
            ? BuildDefaultSnapshotLabel(cleanPage, isDayMode)
            : label.Trim();

        var entry = new ThemeSnapshotEntry
        {
            Id = shortId,
            FileName = fileName,
            Label = cleanLabel,
            PageLabel = cleanPage,
            IsDayMode = isDayMode,
            CreatedUtc = utcNow.ToString("yyyy-MM-ddTHH:mm:ss.fffZ", CultureInfo.InvariantCulture),
            Width = info.Width,
            Height = info.Height,
            SizeBytes = pngBytes.Length
        };

        lock (FileLock)
        {
            string dir = GetThemeSnapshotsDir(themeId);
            Directory.CreateDirectory(dir);

            var list = LoadAndHealLocked(dir, out _);

            string targetPath = Path.Combine(dir, fileName);
            WriteBytesAtomic(targetPath, pngBytes);

            list.Add(entry);

            // Enforce 24-snapshot cap per theme (evicting oldest first)
            while (list.Count > MaxSnapshotsPerTheme)
            {
                var evicted = list[0];
                list.RemoveAt(0);
                TryDeleteSnapshotFileLocked(dir, evicted.FileName);
            }

            WriteIndexAtomicLocked(dir, list);
        }

        return entry;
    }

    public static List<ThemeSnapshotEntry> ListSnapshots(string? themeId)
    {
        lock (FileLock)
        {
            string dir = GetThemeSnapshotsDir(themeId);
            if (!Directory.Exists(dir))
                return new List<ThemeSnapshotEntry>();

            var list = LoadAndHealLocked(dir, out bool healed);
            if (healed)
            {
                if (list.Count == 0)
                    TryDeleteIndexAndEmptyDirLocked(dir);
                else
                    WriteIndexAtomicLocked(dir, list);
            }
            return list;
        }
    }

    public static string? GetSnapshotPath(string? themeId, string? snapshotId)
    {
        if (string.IsNullOrWhiteSpace(snapshotId)) return null;
        string targetId = snapshotId.Trim();

        lock (FileLock)
        {
            string dir = GetThemeSnapshotsDir(themeId);
            if (!Directory.Exists(dir)) return null;

            var list = LoadAndHealLocked(dir, out bool healed);
            if (healed)
            {
                if (list.Count == 0)
                    TryDeleteIndexAndEmptyDirLocked(dir);
                else
                    WriteIndexAtomicLocked(dir, list);
            }

            var match = list.FirstOrDefault(s => string.Equals(s.Id, targetId, StringComparison.OrdinalIgnoreCase));
            if (match == null || !IsSafeLeafFileName(match.FileName))
                return null;

            string full = Path.Combine(dir, match.FileName);
            return File.Exists(full) ? full : null;
        }
    }

    public static byte[]? ReadSnapshotBytes(string? themeId, string? snapshotId)
    {
        string? path = GetSnapshotPath(themeId, snapshotId);
        if (string.IsNullOrWhiteSpace(path) || !File.Exists(path))
            return null;

        try
        {
            return File.ReadAllBytes(path);
        }
        catch
        {
            return null;
        }
    }

    public static bool DeleteSnapshot(string? themeId, string? snapshotId)
    {
        if (string.IsNullOrWhiteSpace(snapshotId)) return false;
        string targetId = snapshotId.Trim();

        lock (FileLock)
        {
            string dir = GetThemeSnapshotsDir(themeId);
            if (!Directory.Exists(dir)) return false;

            var list = LoadAndHealLocked(dir, out bool healed);
            int idx = list.FindIndex(s => string.Equals(s.Id, targetId, StringComparison.OrdinalIgnoreCase));
            if (idx < 0)
            {
                if (healed)
                {
                    if (list.Count == 0) TryDeleteIndexAndEmptyDirLocked(dir);
                    else WriteIndexAtomicLocked(dir, list);
                }
                return false;
            }

            var removed = list[idx];
            list.RemoveAt(idx);
            TryDeleteSnapshotFileLocked(dir, removed.FileName);

            if (list.Count == 0)
                TryDeleteIndexAndEmptyDirLocked(dir);
            else
                WriteIndexAtomicLocked(dir, list);

            return true;
        }
    }

    public static int ClearSnapshots(string? themeId)
    {
        lock (FileLock)
        {
            string dir = GetThemeSnapshotsDir(themeId);
            if (!Directory.Exists(dir)) return 0;

            var list = LoadAndHealLocked(dir, out _);
            int count = list.Count;

            foreach (var item in list)
                TryDeleteSnapshotFileLocked(dir, item.FileName);

            // Also clean up any leftover orphaned .png snapshots in this theme's tray folder
            try
            {
                foreach (string png in Directory.GetFiles(dir, "*.png"))
                {
                    try { File.Delete(png); } catch { }
                }
            }
            catch { }

            TryDeleteIndexAndEmptyDirLocked(dir);
            return count;
        }
    }

    public static int CountSnapshots(string? themeId) => ListSnapshots(themeId).Count;

    public static string BuildDefaultSnapshotLabel(
        string? pageLabel,
        bool isDayMode,
        bool charging = false,
        bool inPark = true,
        string? mapSource = null,
        bool hasLiveMap = false)
    {
        var parts = new List<string>(4);
        string page = string.IsNullOrWhiteSpace(pageLabel) ? "Main" : pageLabel.Trim();
        if (page.Length > 28) page = page[..28].TrimEnd() + "\u2026";
        parts.Add(page);
        parts.Add(isDayMode ? "Day" : "Night");

        if (charging)
            parts.Add("Charging");
        if (!inPark)
            parts.Add("Drive");

        if (hasLiveMap && !string.IsNullOrWhiteSpace(mapSource))
        {
            string ms = mapSource.Trim().ToLowerInvariant();
            if (ms == "car") parts.Add("Car Nav");
            else if (ms == "none") parts.Add("Map Off");
        }

        return string.Join(" \u00B7 ", parts);
    }

    public static bool PackContainsLiveMap(LayoutNodeModel? node)
    {
        if (node == null) return false;
        if (!node.IsPanel && string.Equals(node.Kind, "live_map", StringComparison.OrdinalIgnoreCase))
            return true;
        if (node.Children != null)
        {
            foreach (var ch in node.Children)
            {
                if (PackContainsLiveMap(ch)) return true;
            }
        }
        return false;
    }

    private static List<ThemeSnapshotEntry> LoadAndHealLocked(string dir, out bool healed)
    {
        healed = false;
        string indexPath = Path.Combine(dir, IndexFileName);
        if (!File.Exists(indexPath))
            return new List<ThemeSnapshotEntry>();

        List<ThemeSnapshotEntry>? raw;
        try
        {
            string json = File.ReadAllText(indexPath, Encoding.UTF8);
            if (string.IsNullOrWhiteSpace(json))
                return new List<ThemeSnapshotEntry>();
            raw = JsonSerializer.Deserialize<List<ThemeSnapshotEntry>>(json, JsonOpts);
        }
        catch
        {
            healed = true;
            return new List<ThemeSnapshotEntry>();
        }

        if (raw == null || raw.Count == 0)
            return new List<ThemeSnapshotEntry>();

        var result = new List<ThemeSnapshotEntry>(raw.Count);
        var seenIds = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        foreach (var item in raw)
        {
            if (item == null
                || string.IsNullOrWhiteSpace(item.Id)
                || !IsSafeLeafFileName(item.FileName)
                || !seenIds.Add(item.Id))
            {
                healed = true;
                continue;
            }

            string fullPath = Path.Combine(dir, item.FileName);
            if (!File.Exists(fullPath))
            {
                healed = true;
                continue;
            }

            try
            {
                var fi = new FileInfo(fullPath);
                if (fi.Length <= 0)
                {
                    healed = true;
                    continue;
                }
                if (item.SizeBytes != fi.Length)
                {
                    item.SizeBytes = fi.Length;
                    healed = true;
                }
            }
            catch
            {
                healed = true;
                continue;
            }

            result.Add(item);
        }

        return result;
    }

    private static bool IsSafeLeafFileName(string? fileName)
    {
        if (string.IsNullOrWhiteSpace(fileName)) return false;
        string trimmed = fileName.Trim();
        if (trimmed.Contains('/') || trimmed.Contains('\\') || trimmed.Contains("..", StringComparison.Ordinal))
            return false;
        return string.Equals(Path.GetFileName(trimmed), trimmed, StringComparison.Ordinal);
    }

    private static void TryDeleteSnapshotFileLocked(string dir, string? fileName)
    {
        if (!IsSafeLeafFileName(fileName)) return;
        string fullPath = Path.Combine(dir, fileName!);
        try
        {
            if (File.Exists(fullPath))
                File.Delete(fullPath);
        }
        catch { }
    }

    private static void TryDeleteIndexAndEmptyDirLocked(string dir)
    {
        string indexPath = Path.Combine(dir, IndexFileName);
        try { if (File.Exists(indexPath)) File.Delete(indexPath); } catch { }
        try
        {
            if (Directory.Exists(dir) && !Directory.EnumerateFileSystemEntries(dir).Any())
                Directory.Delete(dir, false);
        }
        catch { }
    }

    private static void WriteIndexAtomicLocked(string dir, List<ThemeSnapshotEntry> entries)
    {
        Directory.CreateDirectory(dir);
        string indexPath = Path.Combine(dir, IndexFileName);
        string json = JsonSerializer.Serialize(entries, JsonOpts).Replace("\r\n", "\n") + "\n";
        string tmp = indexPath + ".tmp_" + Guid.NewGuid().ToString("N")[..6];
        try
        {
            File.WriteAllText(tmp, json, Utf8NoBom);
            File.Move(tmp, indexPath, overwrite: true);
        }
        finally
        {
            if (File.Exists(tmp))
            {
                try { File.Delete(tmp); } catch { }
            }
        }
    }

    private static void WriteBytesAtomic(string targetPath, byte[] data)
    {
        string? dir = Path.GetDirectoryName(targetPath);
        if (!string.IsNullOrWhiteSpace(dir)) Directory.CreateDirectory(dir);
        string tmp = targetPath + ".tmp_" + Guid.NewGuid().ToString("N")[..6];
        try
        {
            File.WriteAllBytes(tmp, data);
            File.Move(tmp, targetPath, overwrite: true);
        }
        finally
        {
            if (File.Exists(tmp))
            {
                try { File.Delete(tmp); } catch { }
            }
        }
    }
}
