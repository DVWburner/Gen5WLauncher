using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Text.Json.Serialization;

namespace Gen5WStudio.Models;

public sealed class ThemeManifestFileEntry
{
    [JsonPropertyName("path")]
    public string Path { get; set; } = "";

    [JsonPropertyName("size")]
    public long Size { get; set; }

    [JsonPropertyName("sha256")]
    public string Sha256 { get; set; } = "";
}

public sealed class ThemeManifestMetadataModel
{
    [JsonPropertyName("id")]
    public string Id { get; set; } = "";

    [JsonPropertyName("name")]
    public string Name { get; set; } = "";

    [JsonPropertyName("author")]
    public string Author { get; set; } = "";

    [JsonPropertyName("version")]
    public string Version { get; set; } = "1.0.0";

    [JsonPropertyName("revision")]
    public int Revision { get; set; } = 1;

    [JsonPropertyName("category")]
    public string Category { get; set; } = "EV & Telemetry";

    [JsonPropertyName("description")]
    public string Description { get; set; } = "";

    [JsonPropertyName("minAppVersion")]
    public string MinAppVersion { get; set; } = "0.3.4";

    [JsonPropertyName("compatibleVersions")]
    public List<string> CompatibleVersions { get; set; } = new() { "0.3.4+" };

    [JsonPropertyName("formatVersion")]
    public int FormatVersion { get; set; } = 2;

    [JsonPropertyName("showSystemBar")]
    public bool ShowSystemBar { get; set; } = true;

    [JsonPropertyName("speedUnit")]
    public string SpeedUnit { get; set; } = "kmh";

    [JsonPropertyName("tempUnit")]
    public string TempUnit { get; set; } = "F";

    [JsonPropertyName("createdAt")]
    public string CreatedAt { get; set; } = "";

    [JsonPropertyName("updatedAt")]
    public string UpdatedAt { get; set; } = "";

    [JsonPropertyName("thumbnail")]
    public string Thumbnail { get; set; } = "thumbnail.png";

    [JsonPropertyName("fileCount")]
    public int FileCount { get; set; }

    [JsonPropertyName("totalBytes")]
    public long TotalBytes { get; set; }

    [JsonPropertyName("studioVersion")]
    public string StudioVersion { get; set; } = "0.3.4";

    [JsonPropertyName("packageSha256")]
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public string? PackageSha256 { get; set; }
}

public sealed class ThemeManifestModel
{
    [JsonPropertyName("manifestVersion")]
    public int ManifestVersion { get; set; } = 1;

    [JsonPropertyName("singleTheme")]
    public bool SingleTheme { get; set; } = true;

    [JsonPropertyName("theme")]
    public ThemeManifestMetadataModel Theme { get; set; } = new();

    [JsonPropertyName("files")]
    public List<ThemeManifestFileEntry> Files { get; set; } = new();
}

public sealed class ThemeSecurityAuditResult
{
    public bool IsSingleTheme { get; set; } = true;
    public List<string> Errors { get; } = new();
    public List<string> Warnings { get; } = new();
    public List<ThemeManifestFileEntry> IncludedFiles { get; } = new();
    public List<string> RejectedFiles { get; } = new();
    public List<string> ExcludedUnusedFiles { get; } = new();
    public long ExcludedUnusedBytes { get; set; }
    public long TotalBytes { get; set; }
    public bool IsSafe => IsSingleTheme && Errors.Count == 0 && RejectedFiles.Count == 0;
}

public sealed class StoreThemeListing
{
    [JsonPropertyName("id")]
    public string Id { get; set; } = "";

    [JsonPropertyName("name")]
    public string Name { get; set; } = "";

    [JsonPropertyName("author")]
    public string Author { get; set; } = "";

    [JsonPropertyName("version")]
    public string Version { get; set; } = "1.0.0";

    [JsonPropertyName("revision")]
    public int Revision { get; set; } = 1;

    [JsonPropertyName("category")]
    public string Category { get; set; } = "Other";

    [JsonPropertyName("description")]
    public string? Description { get; set; }

    [JsonPropertyName("compatibleVersions")]
    public List<string>? CompatibleVersions { get; set; }

    [JsonPropertyName("minAppVersion")]
    public string? MinAppVersion { get; set; }

    [JsonPropertyName("formatVersion")]
    public int FormatVersion { get; set; } = 2;

    [JsonPropertyName("showSystemBar")]
    public bool? ShowSystemBar { get; set; }

    [JsonPropertyName("createdAt")]
    public string? CreatedAt { get; set; }

    [JsonPropertyName("updatedAt")]
    public string? UpdatedAt { get; set; }

    [JsonPropertyName("downloadUrl")]
    public string? DownloadUrl { get; set; }

    [JsonPropertyName("thumbnailUrl")]
    public string? ThumbnailUrl { get; set; }

    [JsonPropertyName("fileSizeBytes")]
    public long? FileSizeBytes { get; set; }

    [JsonPropertyName("sha256")]
    public string? Sha256 { get; set; }

    [JsonPropertyName("downloads")]
    public int? Downloads { get; set; }

    [JsonPropertyName("tags")]
    public List<string>? Tags { get; set; }

    [JsonPropertyName("isOwner")]
    public bool? IsOwner { get; set; }

    [JsonPropertyName("screenshots")]
    public List<StoreScreenshotItem>? Screenshots { get; set; }

    [JsonPropertyName("previewVideo")]
    public StorePreviewVideoInfo? PreviewVideo { get; set; }

    [JsonIgnore]
    public bool IsOwnedByCurrentUser => IsOwner == true;

    [JsonIgnore]
    public int ScreenshotCount => Screenshots?.Count(s => !string.IsNullOrWhiteSpace(s?.Url)) ?? 0;

    [JsonIgnore]
    public bool HasScreenshots => ScreenshotCount > 0;

    [JsonIgnore]
    public bool HasPreviewVideo => PreviewVideo != null && !string.IsNullOrWhiteSpace(PreviewVideo.Url);

    [JsonIgnore]
    public bool HasExtraMedia => HasScreenshots || HasPreviewVideo;

    [JsonIgnore]
    public string? ExtraPhotosBadgeLabel => HasScreenshots
        ? (ScreenshotCount == 1 ? "+1 Photo" : $"+{ScreenshotCount} Photos")
        : null;

    [JsonIgnore]
    public string? VideoBadgeLabel => HasPreviewVideo ? "\u25B6 Video" : null;

    public DateTimeOffset ResolveSortDate()
    {
        if (DateTimeOffset.TryParse(UpdatedAt, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out var upd))
            return upd;
        if (DateTimeOffset.TryParse(CreatedAt, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out var cre))
            return cre;
        return DateTimeOffset.MinValue;
    }

    public string FriendlyDateLabel
    {
        get
        {
            var dt = ResolveSortDate();
            return dt == DateTimeOffset.MinValue ? "Unknown date" : dt.ToLocalTime().ToString("yyyy-MM-dd");
        }
    }

    public string FriendlyCompatLabel
    {
        get
        {
            if (CompatibleVersions != null && CompatibleVersions.Count > 0)
                return string.Join(", ", CompatibleVersions);
            if (!string.IsNullOrWhiteSpace(MinAppVersion))
                return $"{MinAppVersion}+";
            return $"Format v{Math.Max(1, FormatVersion)}";
        }
    }

    public string FriendlySizeLabel
    {
        get
        {
            long b = FileSizeBytes ?? 0;
            if (b <= 0) return "";
            if (b < 1024) return $"{b} B";
            if (b < 1024 * 1024) return $"{b / 1024.0:0.#} KB";
            return $"{b / (1024.0 * 1024.0):0.##} MB";
        }
    }
}

public sealed class StoreScreenshotItem
{
    [JsonPropertyName("url")]
    public string Url { get; set; } = "";

    [JsonPropertyName("contentType")]
    public string? ContentType { get; set; }

    [JsonPropertyName("width")]
    public int Width { get; set; }

    [JsonPropertyName("height")]
    public int Height { get; set; }
}

public sealed class StorePreviewVideoInfo
{
    [JsonPropertyName("url")]
    public string Url { get; set; } = "";

    [JsonPropertyName("contentType")]
    public string? ContentType { get; set; }

    [JsonPropertyName("posterUrl")]
    public string? PosterUrl { get; set; }

    [JsonPropertyName("posterContentType")]
    public string? PosterContentType { get; set; }

    [JsonPropertyName("width")]
    public int Width { get; set; }

    [JsonPropertyName("height")]
    public int Height { get; set; }

    [JsonPropertyName("durationMs")]
    public int DurationMs { get; set; }

    [JsonPropertyName("fileSizeBytes")]
    public long FileSizeBytes { get; set; }

    [JsonIgnore]
    public string FriendlyDurationLabel => DurationMs > 0
        ? (DurationMs / 1000.0).ToString("0.0", CultureInfo.InvariantCulture) + "s"
        : "";

    [JsonIgnore]
    public string FriendlySizeLabel
    {
        get
        {
            long b = FileSizeBytes;
            if (b <= 0) return "";
            if (b < 1024) return $"{b} B";
            if (b < 1024 * 1024) return $"{b / 1024.0:0.#} KB";
            return $"{b / (1024.0 * 1024.0):0.##} MB";
        }
    }

    [JsonIgnore]
    public string FriendlySummaryLabel
    {
        get
        {
            var parts = new List<string>();
            if (Width > 0 && Height > 0) parts.Add($"{Width}\u00D7{Height}");
            if (DurationMs > 0) parts.Add(FriendlyDurationLabel);
            if (FileSizeBytes > 0) parts.Add(FriendlySizeLabel);
            return string.Join(" \u00B7 ", parts);
        }
    }
}

public sealed class StoreUploadScreenshot
{
    public string FileName { get; set; } = "screenshot.png";
    public string ContentType { get; set; } = "image/png";
    public byte[] Bytes { get; set; } = Array.Empty<byte>();
    public int Width { get; set; }
    public int Height { get; set; }
    public bool WasResized { get; set; }
    public string? ResizeNote { get; set; }

    [JsonIgnore]
    public string? SourceSnapshotId { get; set; }

    [JsonIgnore]
    public string? DisplayLabel { get; set; }
}

public sealed class StoreUploadVideo
{
    public string FileName { get; set; } = "demo.mp4";
    public string ContentType { get; set; } = "video/mp4";
    public byte[] Bytes { get; set; } = Array.Empty<byte>();
    public int Width { get; set; }
    public int Height { get; set; }
    public int DurationMs { get; set; }
    public string Codec { get; set; } = "";
    public bool HasAudio { get; set; }
    public bool IsGif { get; set; }
    public bool WillServerNormalize { get; set; }
    public string StatusNote { get; set; } = "";
    public byte[]? PosterBytes { get; set; }
    public string? PosterFileName { get; set; }
    public string? PosterContentType { get; set; }
}

public sealed class StoreUploadMediaPayload
{
    public List<StoreUploadScreenshot> Screenshots { get; set; } = new();
    public StoreUploadVideo? PreviewVideo { get; set; }
    public bool KeepExistingMedia { get; set; }

    public long TotalMediaBytes
    {
        get
        {
            long sum = 0;
            if (Screenshots != null)
            {
                foreach (var s in Screenshots)
                    if (s?.Bytes != null) sum += s.Bytes.Length;
            }
            if (PreviewVideo?.Bytes != null) sum += PreviewVideo.Bytes.Length;
            if (PreviewVideo?.PosterBytes != null) sum += PreviewVideo.PosterBytes.Length;
            return sum;
        }
    }
}

public sealed class StoreCatalogResponse
{
    [JsonPropertyName("apiVersion")]
    public int ApiVersion { get; set; } = 1;

    [JsonPropertyName("generatedAt")]
    public string? GeneratedAt { get; set; }

    [JsonPropertyName("categories")]
    public List<string>? Categories { get; set; }

    [JsonPropertyName("total")]
    public int? Total { get; set; }

    [JsonPropertyName("themes")]
    public List<StoreThemeListing>? Themes { get; set; }

    [JsonPropertyName("items")]
    public List<StoreThemeListing>? Items { get; set; }

    [JsonPropertyName("data")]
    public List<StoreThemeListing>? Data { get; set; }
}

public sealed class StoreUploadResponse
{
    [JsonPropertyName("ok")]
    public bool Ok { get; set; }

    [JsonPropertyName("message")]
    public string? Message { get; set; }

    [JsonPropertyName("error")]
    public string? Error { get; set; }

    [JsonPropertyName("theme")]
    public StoreThemeListing? Theme { get; set; }
}

public sealed class StoreAccountInfo
{
    [JsonPropertyName("username")]
    public string Username { get; set; } = "";

    [JsonPropertyName("createdAt")]
    public string? CreatedAt { get; set; }
}

public sealed class StoreAuthRequest
{
    [JsonPropertyName("username")]
    public string Username { get; set; } = "";

    [JsonPropertyName("password")]
    public string Password { get; set; } = "";
}

public sealed class StoreAuthResponse
{
    [JsonPropertyName("ok")]
    public bool Ok { get; set; }

    [JsonPropertyName("message")]
    public string? Message { get; set; }

    [JsonPropertyName("error")]
    public string? Error { get; set; }

    [JsonPropertyName("token")]
    public string? Token { get; set; }

    [JsonPropertyName("tokenType")]
    public string? TokenType { get; set; }

    [JsonPropertyName("expiresAt")]
    public string? ExpiresAt { get; set; }

    [JsonPropertyName("account")]
    public StoreAccountInfo? Account { get; set; }
}

public sealed class StoreMeResponse
{
    [JsonPropertyName("ok")]
    public bool Ok { get; set; }

    [JsonPropertyName("error")]
    public string? Error { get; set; }

    [JsonPropertyName("account")]
    public StoreAccountInfo? Account { get; set; }
}

public sealed class StoreDeleteResponse
{
    [JsonPropertyName("ok")]
    public bool Ok { get; set; }

    [JsonPropertyName("message")]
    public string? Message { get; set; }

    [JsonPropertyName("error")]
    public string? Error { get; set; }
}

public sealed class StoredStoreSession
{
    [JsonPropertyName("baseOrigin")]
    public string BaseOrigin { get; set; } = "";

    [JsonPropertyName("username")]
    public string Username { get; set; } = "";

    [JsonPropertyName("createdAt")]
    public string? CreatedAt { get; set; }

    [JsonPropertyName("token")]
    public string Token { get; set; } = "";

    [JsonPropertyName("expiresAt")]
    public string? ExpiresAt { get; set; }

    public bool IsExpired(DateTimeOffset? now = null)
    {
        if (string.IsNullOrWhiteSpace(ExpiresAt)) return false;
        if (!DateTimeOffset.TryParse(
                ExpiresAt,
                CultureInfo.InvariantCulture,
                DateTimeStyles.AssumeUniversal | DateTimeStyles.AdjustToUniversal,
                out var exp))
        {
            return false;
        }
        return exp <= (now ?? DateTimeOffset.UtcNow).AddMinutes(1);
    }
}
