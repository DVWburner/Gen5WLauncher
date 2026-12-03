using System;
using System.Collections.Generic;
using System.IO;
using Avalonia.Media;
using SkiaSharp;

namespace Gen5WStudio.Services;

public static class FontResolver
{
    private static readonly Dictionary<string, FontFamily> Cache = new(StringComparer.OrdinalIgnoreCase);

    public static FontFamily ResolveFontFamily(PackWorkspaceService? workspace, string? fontRef)
    {
        string key = fontRef?.Trim() ?? "";
        string defaultName = OperatingSystem.IsMacOS() ? "Helvetica Neue, SF Pro Display, Arial" : "Segoe UI";
        if (string.IsNullOrEmpty(key) || string.Equals(key, "default", StringComparison.OrdinalIgnoreCase))
            return new FontFamily(defaultName);

        string cacheKey = (workspace?.WorkspaceDir ?? "") + "|" + key;
        if (Cache.TryGetValue(cacheKey, out var cached)) return cached;

        FontFamily resolved = key.ToLowerInvariant() switch
        {
            "sans-serif" => new FontFamily(defaultName),
            "sans-serif-light" => new FontFamily(OperatingSystem.IsMacOS() ? "Helvetica Neue, Arial" : "Segoe UI Light"),
            "sans-serif-thin" => new FontFamily(OperatingSystem.IsMacOS() ? "Helvetica Neue, Arial" : "Segoe UI Semilight"),
            "sans-serif-condensed" => new FontFamily(OperatingSystem.IsMacOS() ? "Arial Narrow, Helvetica Neue" : "Bahnschrift Condensed, Arial Narrow, Segoe UI"),
            "serif" => new FontFamily("Georgia, Times New Roman"),
            "monospace" => new FontFamily(OperatingSystem.IsMacOS() ? "Menlo, Courier New" : "Consolas, Courier New"),
            _ => new FontFamily(defaultName)
        };

        if (workspace != null && (key.EndsWith(".ttf", StringComparison.OrdinalIgnoreCase) || key.EndsWith(".otf", StringComparison.OrdinalIgnoreCase)))
        {
            string full = workspace.ResolveAssetFullPath(key);
            if (File.Exists(full))
            {
                try
                {
                    using var tf = SKTypeface.FromFile(full);
                    if (tf != null && !string.IsNullOrWhiteSpace(tf.FamilyName))
                    {
                        resolved = new FontFamily(new Uri(full).AbsoluteUri + "#" + tf.FamilyName);
                    }
                }
                catch
                {
                    resolved = new FontFamily(defaultName);
                }
            }
        }
        else if (!key.StartsWith("sans-serif", StringComparison.OrdinalIgnoreCase)
                 && !string.Equals(key, "serif", StringComparison.OrdinalIgnoreCase)
                 && !string.Equals(key, "monospace", StringComparison.OrdinalIgnoreCase))
        {
            try { resolved = new FontFamily(key); } catch { }
        }

        Cache[cacheKey] = resolved;
        return resolved;
    }
}
