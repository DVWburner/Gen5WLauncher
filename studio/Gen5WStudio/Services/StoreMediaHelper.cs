using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text;
using Gen5WStudio.Models;

namespace Gen5WStudio.Services;

public sealed record ImageInspectionResult(
    bool IsValid,
    string ContentType,
    string Format,
    int Width,
    int Height,
    string? Error);

public sealed class VideoInspectionResult
{
    public bool IsValid { get; init; }
    public string? Error { get; init; }
    public string FileName { get; init; } = "";
    public string ContentType { get; init; } = "";
    public long FileSizeBytes { get; init; }
    public int Width { get; init; }
    public int Height { get; init; }
    public int DurationMs { get; init; }
    public string Codec { get; init; } = "";
    public bool HasAudio { get; init; }
    public bool IsGif { get; init; }
    public int GifFrameCount { get; init; }
    public bool WillServerNormalize { get; init; }
    public string StatusNote { get; init; } = "";
    public List<string> NormalizeReasons { get; init; } = new();
}

/// <summary>
/// Pure-C# Theme Store v1.4 media guardrail inspector (zero ffmpeg / external binaries).
/// Inspects PNG/JPEG screenshots, animated GIFs, and ISO BMFF (.mp4/.mov) preview videos,
/// and enforces Cloudflare's 95 MB combined multipart upload budget.
/// </summary>
public static partial class StoreMediaHelper
{
    public const int MaxScreenshotCount = 5;
    public const int MaxScreenshotBytes = 4 * 1024 * 1024;
    public const int TargetCompressedScreenshotBytes = 1500 * 1024;
    public const int MinScreenshotWidth = 120;
    public const int MinScreenshotHeight = 60;
    public const int MaxScreenshotWidth = 1920;
    public const int MaxScreenshotHeight = 1080;

    public const int MaxPreviewVideoBytes = 20 * 1024 * 1024;
    public const int FastPathVideoMaxBytes = 3 * 1024 * 1024;
    public const int FastPathVideoMaxWidth = 960;
    public const int FastPathVideoMaxHeight = 360;
    public const long FastPathVideoMaxBitrateBps = 1_500_000;
    public const int MaxPosterBytes = 2 * 1024 * 1024;

    public const int MinVideoDurationMs = 500;
    public const int MaxVideoDurationMs = 15_500;

    public const long MaxCombinedUploadBytes = 95L * 1024 * 1024;

    private static readonly HashSet<string> AllowedVideoCodecs = new(StringComparer.Ordinal)
    {
        "avc1", "avc3", "hev1", "hvc1"
    };

    public static string FormatSize(long bytes)
    {
        if (bytes < 0) bytes = 0;
        if (bytes < 1024) return $"{bytes} B";
        if (bytes < 1024 * 1024) return $"{bytes / 1024.0:0.#} KB";
        return $"{bytes / (1024.0 * 1024.0):0.##} MB";
    }

    public static string FormatDuration(int durationMs) =>
        durationMs <= 0
            ? "0.0s"
            : (durationMs / 1000.0).ToString("0.0", CultureInfo.InvariantCulture) + "s";

    /// <summary>
    /// Pure-C# PNG (IHDR) &amp; JPEG (SOF0..SOF15) magic-byte and dimension inspector.
    /// Explicitly rejects WebP, GIF, SVG, and executable/archive binaries as screenshots.
    /// </summary>
    public static ImageInspectionResult TryInspectImageBytes(byte[]? bytes)
    {
        if (bytes == null || bytes.Length < 12)
            return new ImageInspectionResult(false, "", "", 0, 0, "Image file is empty or truncated.");

        // Reject executables / archives / scripts immediately
        if (HasSig(bytes, 0x4D, 0x5A) // MZ
            || HasSig(bytes, 0x7F, 0x45, 0x4C, 0x46) // ELF
            || HasSig(bytes, 0x50, 0x4B, 0x03, 0x04) // ZIP/APK
            || HasSig(bytes, 0xCA, 0xFE, 0xBA, 0xBE) // Mach-O / Java class
            || HasSig(bytes, 0x23, 0x21)) // #!
        {
            return new ImageInspectionResult(false, "", "", 0, 0, "Disallowed executable or binary file.");
        }

        // Reject WebP (RIFF....WEBP)
        if (bytes.Length >= 12
            && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
            && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P')
        {
            return new ImageInspectionResult(false, "", "WEBP", 0, 0,
                "WebP images are not accepted as Store screenshots. Please use PNG or JPEG.");
        }

        // Reject GIF
        if (IsGifHeader(bytes))
        {
            return new ImageInspectionResult(false, "", "GIF", 0, 0,
                "GIF files cannot be attached as static screenshots. Attach animated GIFs under Demo Video instead.");
        }

        // Reject SVG / XML / HTML text masquerading as an image
        if (LooksLikeSvgOrText(bytes))
        {
            return new ImageInspectionResult(false, "", "SVG", 0, 0,
                "SVG/XML files are not accepted as Store screenshots. Please use PNG or JPEG.");
        }

        // PNG: 89 50 4E 47 0D 0A 1A 0A + IHDR
        if (HasSig(bytes, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        {
            if (bytes.Length < 24)
                return new ImageInspectionResult(false, "", "PNG", 0, 0, "Truncated PNG header.");
            uint ihdrLen = ReadU32BE(bytes, 8);
            if (ihdrLen != 13 || bytes[12] != 'I' || bytes[13] != 'H' || bytes[14] != 'D' || bytes[15] != 'R')
                return new ImageInspectionResult(false, "", "PNG", 0, 0, "Malformed PNG: missing IHDR chunk.");

            uint w = ReadU32BE(bytes, 16);
            uint h = ReadU32BE(bytes, 20);
            if (w == 0 || h == 0 || w > 32768 || h > 32768)
                return new ImageInspectionResult(false, "", "PNG", 0, 0, $"Invalid PNG dimensions ({w}x{h}).");

            return new ImageInspectionResult(true, "image/png", "PNG", (int)w, (int)h, null);
        }

        // JPEG: FF D8 FF + scan SOF0..SOF15 markers
        if (HasSig(bytes, 0xFF, 0xD8, 0xFF))
        {
            if (TryReadJpegDimensions(bytes, out int w, out int h))
                return new ImageInspectionResult(true, "image/jpeg", "JPEG", w, h, null);

            return new ImageInspectionResult(false, "", "JPEG", 0, 0, "Malformed JPEG: could not read SOF dimensions.");
        }

        return new ImageInspectionResult(false, "", "", 0, 0,
            "Unsupported image format. Only PNG (.png) and JPEG (.jpg/.jpeg) are allowed.");
    }

    public static bool ValidateScreenshotBytes(byte[]? bytes, out ImageInspectionResult info, out string? error)
    {
        info = TryInspectImageBytes(bytes);
        if (!info.IsValid)
        {
            error = info.Error ?? "Invalid screenshot image.";
            return false;
        }
        if (bytes!.Length > MaxScreenshotBytes)
        {
            error = $"Screenshot exceeds 4 MB limit ({FormatSize(bytes.Length)}).";
            return false;
        }
        if (info.Width < MinScreenshotWidth || info.Height < MinScreenshotHeight)
        {
            error = $"Screenshot is too small ({info.Width}x{info.Height}). Minimum size is {MinScreenshotWidth}x{MinScreenshotHeight}.";
            return false;
        }
        if (info.Width > MaxScreenshotWidth || info.Height > MaxScreenshotHeight)
        {
            error = $"Screenshot exceeds {MaxScreenshotWidth}x{MaxScreenshotHeight} maximum ({info.Width}x{info.Height}).";
            return false;
        }
        error = null;
        return true;
    }

    public static bool ValidatePosterBytes(byte[]? bytes, out ImageInspectionResult info, out string? error)
    {
        info = TryInspectImageBytes(bytes);
        if (!info.IsValid)
        {
            error = info.Error ?? "Invalid video poster image.";
            return false;
        }
        if (bytes!.Length > MaxPosterBytes)
        {
            error = $"Video poster exceeds 2 MB limit ({FormatSize(bytes.Length)}).";
            return false;
        }
        error = null;
        return true;
    }

    /// <summary>
    /// Validates a preview video or animated GIF on disk without reading oversized (>20 MB) files into RAM.
    /// </summary>
    public static VideoInspectionResult ValidatePreviewVideoFile(string filePath)
    {
        if (string.IsNullOrWhiteSpace(filePath) || !File.Exists(filePath))
            return InvalidVideo(Path.GetFileName(filePath ?? ""), 0, "Selected video file does not exist.");

        var fi = new FileInfo(filePath);
        string name = fi.Name;
        if (fi.Length < 12)
            return InvalidVideo(name, fi.Length, "Selected video file is empty or too small.");
        if (fi.Length > MaxPreviewVideoBytes)
            return InvalidVideo(name, fi.Length,
                $"Preview video exceeds the 20 MB upload limit ({FormatSize(fi.Length)}).");

        byte[] bytes = File.ReadAllBytes(filePath);
        return InspectPreviewVideoBytes(bytes, name);
    }

    /// <summary>
    /// Pure-C# guardrail inspector for Demo Video (.mp4 / .mov H.264/HEVC or animated .gif).
    /// </summary>
    public static VideoInspectionResult InspectPreviewVideoBytes(byte[]? bytes, string? fileName = null)
    {
        string name = string.IsNullOrWhiteSpace(fileName) ? "demo.mp4" : Path.GetFileName(fileName.Trim());
        if (bytes == null || bytes.Length < 12)
            return InvalidVideo(name, bytes?.Length ?? 0, "Preview video is empty or truncated.");

        if (bytes.Length > MaxPreviewVideoBytes)
            return InvalidVideo(name, bytes.Length,
                $"Preview video exceeds the 20 MB upload limit ({FormatSize(bytes.Length)}).");

        // Block executables / non-video formats with friendly messages
        if (HasSig(bytes, 0x4D, 0x5A)
            || HasSig(bytes, 0x7F, 0x45, 0x4C, 0x46)
            || HasSig(bytes, 0x50, 0x4B, 0x03, 0x04)
            || HasSig(bytes, 0xCA, 0xFE, 0xBA, 0xBE))
        {
            return InvalidVideo(name, bytes.Length, "Disallowed executable or archive file.");
        }

        if (HasSig(bytes, 0x1A, 0x45, 0xDF, 0xA3))
        {
            return InvalidVideo(name, bytes.Length,
                "WebM/MKV videos are not accepted. Please attach an H.264/HEVC .mp4/.mov or animated .gif.");
        }

        if (bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F')
        {
            return InvalidVideo(name, bytes.Length,
                "AVI/RIFF files are not accepted. Please attach an H.264/HEVC .mp4/.mov or animated .gif.");
        }

        if (IsGifHeader(bytes))
            return InspectAnimatedGif(bytes, name);

        return InspectIsoBmffVideo(bytes, name);
    }

    public static StoreUploadVideo CreateUploadVideoFromFile(string filePath)
    {
        var check = ValidatePreviewVideoFile(filePath);
        if (!check.IsValid)
            throw new InvalidOperationException(check.Error ?? "Invalid preview video.");

        byte[] bytes = File.ReadAllBytes(filePath);
        return CreateUploadVideo(bytes, check);
    }

    public static StoreUploadVideo CreateUploadVideo(byte[] bytes, VideoInspectionResult check)
    {
        if (!check.IsValid)
            throw new InvalidOperationException(check.Error ?? "Invalid preview video.");

        return new StoreUploadVideo
        {
            FileName = string.IsNullOrWhiteSpace(check.FileName) ? (check.IsGif ? "demo.gif" : "demo.mp4") : check.FileName,
            ContentType = check.ContentType,
            Bytes = bytes,
            Width = check.Width,
            Height = check.Height,
            DurationMs = check.DurationMs,
            Codec = check.Codec,
            HasAudio = check.HasAudio,
            IsGif = check.IsGif,
            WillServerNormalize = check.WillServerNormalize,
            StatusNote = check.StatusNote
        };
    }

    /// <summary>
    /// Enforces Cloudflare's combined multipart payload budget (&lt; 95 MB across package + thumbnail + extra media).
    /// </summary>
    public static bool ValidateCombinedUploadSize(
        long packageBytes,
        long thumbnailBytes,
        StoreUploadMediaPayload? media,
        out long totalBytes,
        out string? error)
    {
        long pkg = Math.Max(0, packageBytes);
        long thumb = Math.Max(0, thumbnailBytes);
        long extra = media?.TotalMediaBytes ?? 0;
        totalBytes = pkg + thumb + extra;

        if (media?.Screenshots != null && media.Screenshots.Count > MaxScreenshotCount)
        {
            error = $"Too many screenshots attached ({media.Screenshots.Count}). Maximum is {MaxScreenshotCount}.";
            return false;
        }

        if (totalBytes >= MaxCombinedUploadBytes)
        {
            error = $"Combined upload ({FormatSize(totalBytes)}) reaches/exceeds the 95 MB Cloudflare limit. " +
                    "Remove or shorten the demo video / screenshots and try again.";
            return false;
        }

        error = null;
        return true;
    }

    private static VideoInspectionResult InspectAnimatedGif(byte[] bytes, string name)
    {
        if (bytes.Length < 14)
            return InvalidVideo(name, bytes.Length, "Truncated GIF header.");

        int width = ReadU16LE(bytes, 6);
        int height = ReadU16LE(bytes, 8);
        if (width <= 0 || height <= 0)
            return InvalidVideo(name, bytes.Length, $"Invalid GIF dimensions ({width}x{height}).");

        byte packed = bytes[10];
        int pos = 13;
        if ((packed & 0x80) != 0)
        {
            int gctSize = 3 * (1 << ((packed & 0x07) + 1));
            pos += gctSize;
        }

        int frameCount = 0;
        int totalDurationMs = 0;
        int pendingDelayMs = 100;
        bool hasPendingGce = false;

        while (pos < bytes.Length)
        {
            byte intro = bytes[pos++];
            if (intro == 0x3B) // Trailer
                break;

            if (intro == 0x00)
                continue;

            if (intro == 0x21) // Extension
            {
                if (pos >= bytes.Length) break;
                byte label = bytes[pos++];
                if (label == 0xF9) // Graphic Control Extension
                {
                    if (pos >= bytes.Length) break;
                    byte blockSize = bytes[pos++];
                    if (blockSize >= 4 && pos + blockSize <= bytes.Length)
                    {
                        ushort delayCs = ReadU16LE(bytes, pos + 1);
                        pendingDelayMs = delayCs > 0 ? delayCs * 10 : 100;
                        hasPendingGce = true;
                    }
                    pos += blockSize;
                    pos = SkipGifSubBlocks(bytes, pos);
                }
                else
                {
                    pos = SkipGifSubBlocks(bytes, pos);
                }
            }
            else if (intro == 0x2C) // Image Descriptor (frame)
            {
                if (pos + 9 > bytes.Length) break;
                byte imgPacked = bytes[pos + 8];
                pos += 9;
                if ((imgPacked & 0x80) != 0)
                {
                    int lctSize = 3 * (1 << ((imgPacked & 0x07) + 1));
                    pos += lctSize;
                }
                if (pos >= bytes.Length) break;
                pos++; // LZW minimum code size
                pos = SkipGifSubBlocks(bytes, pos);

                frameCount++;
                totalDurationMs += hasPendingGce ? pendingDelayMs : 100;
                hasPendingGce = false;
                pendingDelayMs = 100;
            }
            else
            {
                break;
            }
        }

        if (frameCount < 2)
        {
            return InvalidVideo(name, bytes.Length,
                "Static single-frame GIF is not accepted as a demo video. Please choose an animated GIF (2+ frames) or MP4/MOV video.");
        }

        if (totalDurationMs < MinVideoDurationMs)
        {
            return InvalidVideo(name, bytes.Length,
                $"Animated GIF is too short ({FormatDuration(totalDurationMs)}). Minimum duration is 0.5s.");
        }

        if (totalDurationMs > MaxVideoDurationMs)
        {
            return InvalidVideo(name, bytes.Length,
                $"Animated GIF is too long ({FormatDuration(totalDurationMs)}). Maximum duration is 15s.");
        }

        string status = $"Animated GIF ({FormatDuration(totalDurationMs)}) \u2014 server will convert to KitKat-ready MP4";
        return new VideoInspectionResult
        {
            IsValid = true,
            FileName = name,
            ContentType = "image/gif",
            FileSizeBytes = bytes.Length,
            Width = width,
            Height = height,
            DurationMs = totalDurationMs,
            Codec = "gif",
            HasAudio = false,
            IsGif = true,
            GifFrameCount = frameCount,
            WillServerNormalize = true,
            StatusNote = status,
            NormalizeReasons = new List<string> { "GIF -> silent H.264 MP4" }
        };
    }

    private static int SkipGifSubBlocks(byte[] bytes, int pos)
    {
        while (pos < bytes.Length)
        {
            byte subLen = bytes[pos++];
            if (subLen == 0) break;
            pos += subLen;
        }
        return pos;
    }

    private static VideoInspectionResult InspectIsoBmffVideo(byte[] bytes, string name)
    {
        bool sawFtyp = false;
        bool sawMoov = false;
        string majorBrand = "";
        long moovDurationMs = 0;

        bool hasVideoTrack = false;
        bool hasAudioTrack = false;
        string videoCodec = "";
        int videoWidth = 0;
        int videoHeight = 0;
        long videoMdhdDurationMs = 0;

        int pos = 0;
        int topBoxCount = 0;
        while (pos + 8 <= bytes.Length && topBoxCount < 512)
        {
            if (!TryReadBoxHeader(bytes, pos, bytes.Length, out string boxType, out int payloadStart, out int boxEnd))
                break;

            topBoxCount++;
            if (boxType == "ftyp")
            {
                sawFtyp = true;
                if (payloadStart + 4 <= boxEnd)
                    majorBrand = ReadAscii4(bytes, payloadStart);
            }
            else if (boxType == "moov")
            {
                sawMoov = true;
                ParseMoovBox(
                    bytes, payloadStart, boxEnd,
                    ref moovDurationMs,
                    ref hasVideoTrack, ref hasAudioTrack,
                    ref videoCodec, ref videoWidth, ref videoHeight, ref videoMdhdDurationMs);
            }

            if (boxEnd <= pos) break;
            pos = boxEnd;
        }

        if (!sawFtyp && !sawMoov)
        {
            return InvalidVideo(name, bytes.Length,
                "Unsupported video format. Please attach an H.264/HEVC .mp4/.mov video or an animated .gif.");
        }

        if (!sawMoov)
        {
            return InvalidVideo(name, bytes.Length,
                "Invalid or incomplete MP4/MOV file (missing moov metadata atom).");
        }

        if (!hasVideoTrack)
        {
            return InvalidVideo(name, bytes.Length,
                "No video track found in this MP4/MOV file (audio-only files are not supported).");
        }

        if (string.IsNullOrEmpty(videoCodec) || !AllowedVideoCodecs.Contains(videoCodec))
        {
            string shownCodec = string.IsNullOrEmpty(videoCodec) ? "unknown" : videoCodec;
            return InvalidVideo(name, bytes.Length,
                $"Unsupported video codec '{shownCodec}'. Allowed codecs are H.264 (avc1/avc3) and HEVC (hev1/hvc1), or animated GIF.");
        }

        if (videoWidth <= 0 || videoHeight <= 0)
        {
            return InvalidVideo(name, bytes.Length,
                "Could not read video dimensions from MP4/MOV header.");
        }

        long rawDurationMs = moovDurationMs > 0 ? moovDurationMs : videoMdhdDurationMs;
        if (rawDurationMs <= 0)
        {
            return InvalidVideo(name, bytes.Length,
                "Could not read video duration from MP4/MOV header.");
        }

        int durationMs = (int)Math.Min(int.MaxValue, rawDurationMs);
        if (durationMs < MinVideoDurationMs)
        {
            return InvalidVideo(name, bytes.Length,
                $"Preview video is too short ({FormatDuration(durationMs)}). Minimum duration is 0.5s.");
        }

        if (durationMs > MaxVideoDurationMs)
        {
            return InvalidVideo(name, bytes.Length,
                $"Preview video is too long ({FormatDuration(durationMs)}). Maximum duration is 15s.");
        }

        bool isMov = Path.GetExtension(name).Equals(".mov", StringComparison.OrdinalIgnoreCase)
                     || string.Equals(majorBrand, "qt  ", StringComparison.OrdinalIgnoreCase);

        double durationSec = Math.Max(0.5, durationMs / 1000.0);
        double bitrateBps = (bytes.Length * 8.0) / durationSec;

        var reasons = new List<string>();
        if (isMov) reasons.Add("MOV -> MP4");
        if (hasAudioTrack) reasons.Add("audio will be stripped");
        if (videoCodec is "hev1" or "hvc1") reasons.Add("HEVC -> H.264");
        if (videoWidth > FastPathVideoMaxWidth || videoHeight > FastPathVideoMaxHeight)
            reasons.Add($"{videoWidth}x{videoHeight} -> \u2264{FastPathVideoMaxWidth}x{FastPathVideoMaxHeight}");
        if (bytes.Length > FastPathVideoMaxBytes)
            reasons.Add($"{FormatSize(bytes.Length)} -> \u22643 MB");
        if (bitrateBps > FastPathVideoMaxBitrateBps)
            reasons.Add($"{bitrateBps / 1_000_000.0:0.0} Mbps -> \u22641.5 Mbps");

        bool willNormalize = reasons.Count > 0;
        string statusNote = willNormalize
            ? $"Server will auto-optimize ({string.Join(", ", reasons)})"
            : "Fast upload ready (no re-encode needed)";

        return new VideoInspectionResult
        {
            IsValid = true,
            FileName = name,
            ContentType = isMov ? "video/quicktime" : "video/mp4",
            FileSizeBytes = bytes.Length,
            Width = videoWidth,
            Height = videoHeight,
            DurationMs = durationMs,
            Codec = videoCodec,
            HasAudio = hasAudioTrack,
            IsGif = false,
            WillServerNormalize = willNormalize,
            StatusNote = statusNote,
            NormalizeReasons = reasons
        };
    }

    private static void ParseMoovBox(
        byte[] bytes, int start, int end,
        ref long moovDurationMs,
        ref bool hasVideoTrack, ref bool hasAudioTrack,
        ref string videoCodec, ref int videoWidth, ref int videoHeight, ref long videoMdhdDurationMs)
    {
        int pos = start;
        int guard = 0;
        while (pos + 8 <= end && guard++ < 512)
        {
            if (!TryReadBoxHeader(bytes, pos, end, out string type, out int pStart, out int boxEnd))
                break;

            if (type == "mvhd")
            {
                long dur = ParseMvhdOrMdhdDurationMs(bytes, pStart, boxEnd);
                if (dur > 0) moovDurationMs = dur;
            }
            else if (type == "trak")
            {
                ParseTrakBox(
                    bytes, pStart, boxEnd,
                    out string handlerType, out string codec,
                    out int tkhdW, out int tkhdH,
                    out int stsdW, out int stsdH,
                    out long mdhdDurMs);

                if (handlerType == "soun")
                {
                    hasAudioTrack = true;
                }
                else if (handlerType == "vide")
                {
                    if (!hasVideoTrack)
                    {
                        hasVideoTrack = true;
                        videoCodec = codec;
                        videoWidth = stsdW > 0 ? stsdW : tkhdW;
                        videoHeight = stsdH > 0 ? stsdH : tkhdH;
                        videoMdhdDurationMs = mdhdDurMs;
                    }
                }
            }

            if (boxEnd <= pos) break;
            pos = boxEnd;
        }
    }

    private static void ParseTrakBox(
        byte[] bytes, int start, int end,
        out string handlerType, out string sampleCodec,
        out int tkhdW, out int tkhdH,
        out int stsdW, out int stsdH,
        out long mdhdDurationMs)
    {
        handlerType = "";
        sampleCodec = "";
        tkhdW = 0;
        tkhdH = 0;
        stsdW = 0;
        stsdH = 0;
        mdhdDurationMs = 0;

        int pos = start;
        int guard = 0;
        while (pos + 8 <= end && guard++ < 256)
        {
            if (!TryReadBoxHeader(bytes, pos, end, out string type, out int pStart, out int boxEnd))
                break;

            if (type == "tkhd")
            {
                ParseTkhdDimensions(bytes, pStart, boxEnd, out tkhdW, out tkhdH);
            }
            else if (type == "mdia")
            {
                ParseMdiaBox(bytes, pStart, boxEnd, ref handlerType, ref sampleCodec, ref stsdW, ref stsdH, ref mdhdDurationMs);
            }

            if (boxEnd <= pos) break;
            pos = boxEnd;
        }
    }

    private static void ParseMdiaBox(
        byte[] bytes, int start, int end,
        ref string handlerType, ref string sampleCodec,
        ref int stsdW, ref int stsdH, ref long mdhdDurationMs)
    {
        int pos = start;
        int guard = 0;
        while (pos + 8 <= end && guard++ < 256)
        {
            if (!TryReadBoxHeader(bytes, pos, end, out string type, out int pStart, out int boxEnd))
                break;

            if (type == "mdhd")
            {
                long dur = ParseMvhdOrMdhdDurationMs(bytes, pStart, boxEnd);
                if (dur > 0) mdhdDurationMs = dur;
            }
            else if (type == "hdlr")
            {
                // FullBox: version(1)+flags(3)+pre_defined(4)+handler_type(4)
                if (pStart + 12 <= boxEnd)
                    handlerType = ReadAscii4(bytes, pStart + 8);
            }
            else if (type == "minf")
            {
                ParseMinfBox(bytes, pStart, boxEnd, ref sampleCodec, ref stsdW, ref stsdH);
            }

            if (boxEnd <= pos) break;
            pos = boxEnd;
        }
    }

    private static void ParseMinfBox(
        byte[] bytes, int start, int end,
        ref string sampleCodec, ref int stsdW, ref int stsdH)
    {
        int pos = start;
        int guard = 0;
        while (pos + 8 <= end && guard++ < 256)
        {
            if (!TryReadBoxHeader(bytes, pos, end, out string type, out int pStart, out int boxEnd))
                break;

            if (type == "stbl")
            {
                ParseStblBox(bytes, pStart, boxEnd, ref sampleCodec, ref stsdW, ref stsdH);
            }

            if (boxEnd <= pos) break;
            pos = boxEnd;
        }
    }

    private static void ParseStblBox(
        byte[] bytes, int start, int end,
        ref string sampleCodec, ref int stsdW, ref int stsdH)
    {
        int pos = start;
        int guard = 0;
        while (pos + 8 <= end && guard++ < 256)
        {
            if (!TryReadBoxHeader(bytes, pos, end, out string type, out int pStart, out int boxEnd))
                break;

            if (type == "stsd")
            {
                // FullBox: version(1)+flags(3)+entry_count(4), followed by sample entries
                if (pStart + 16 <= boxEnd)
                {
                    uint entryCount = ReadU32BE(bytes, pStart + 4);
                    if (entryCount >= 1)
                    {
                        int entryPos = pStart + 8;
                        uint entrySize = ReadU32BE(bytes, entryPos);
                        if (entrySize >= 8 && entryPos + 8 <= boxEnd)
                        {
                            sampleCodec = ReadAscii4(bytes, entryPos + 4);
                            // VisualSampleEntry: width at +32, height at +34
                            if (entrySize >= 36 && entryPos + 36 <= boxEnd)
                            {
                                stsdW = ReadU16BE(bytes, entryPos + 32);
                                stsdH = ReadU16BE(bytes, entryPos + 34);
                            }
                        }
                    }
                }
            }

            if (boxEnd <= pos) break;
            pos = boxEnd;
        }
    }

    private static long ParseMvhdOrMdhdDurationMs(byte[] bytes, int payloadStart, int boxEnd)
    {
        if (payloadStart + 4 > boxEnd) return 0;
        byte version = bytes[payloadStart];
        if (version == 0)
        {
            if (payloadStart + 20 > boxEnd) return 0;
            uint timescale = ReadU32BE(bytes, payloadStart + 12);
            uint duration = ReadU32BE(bytes, payloadStart + 16);
            if (timescale == 0 || duration == 0) return 0;
            return (long)Math.Round(duration * 1000.0 / timescale);
        }
        if (version == 1)
        {
            if (payloadStart + 32 > boxEnd) return 0;
            uint timescale = ReadU32BE(bytes, payloadStart + 20);
            ulong duration = ReadU64BE(bytes, payloadStart + 24);
            if (timescale == 0 || duration == 0) return 0;
            return (long)Math.Round(duration * 1000.0 / timescale);
        }
        return 0;
    }

    private static void ParseTkhdDimensions(byte[] bytes, int payloadStart, int boxEnd, out int w, out int h)
    {
        w = 0;
        h = 0;
        if (payloadStart + 4 > boxEnd) return;
        byte version = bytes[payloadStart];
        int wOff = version == 1 ? payloadStart + 88 : payloadStart + 76;
        if (wOff + 8 <= boxEnd)
        {
            w = (int)(ReadU32BE(bytes, wOff) >> 16);
            h = (int)(ReadU32BE(bytes, wOff + 4) >> 16);
        }
    }

    private static bool TryReadBoxHeader(
        byte[] bytes, int pos, int limit,
        out string boxType, out int payloadStart, out int boxEnd)
    {
        boxType = "";
        payloadStart = 0;
        boxEnd = 0;
        if (pos < 0 || pos + 8 > limit) return false;

        uint size32 = ReadU32BE(bytes, pos);
        boxType = ReadAscii4(bytes, pos + 4);
        long size;
        int headerLen;

        if (size32 == 1)
        {
            if (pos + 16 > limit) return false;
            ulong size64 = ReadU64BE(bytes, pos + 8);
            if (size64 < 16 || size64 > (ulong)(limit - pos)) return false;
            size = (long)size64;
            headerLen = 16;
        }
        else if (size32 == 0)
        {
            size = limit - pos;
            headerLen = 8;
        }
        else
        {
            if (size32 < 8) return false;
            size = size32;
            headerLen = 8;
        }

        if (pos + size > limit) return false;
        payloadStart = pos + headerLen;
        boxEnd = (int)(pos + size);
        return true;
    }

    private static bool TryReadJpegDimensions(byte[] bytes, out int width, out int height)
    {
        width = 0;
        height = 0;
        int i = 2;
        while (i + 1 < bytes.Length)
        {
            if (bytes[i] != 0xFF)
            {
                i++;
                continue;
            }
            while (i < bytes.Length && bytes[i] == 0xFF) i++;
            if (i >= bytes.Length) break;

            byte marker = bytes[i++];
            if (marker == 0xD9 || marker == 0xDA) break; // EOI / SOS
            if (marker == 0x00 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD8))
                continue;

            if (i + 2 > bytes.Length) break;
            int segLen = ReadU16BE(bytes, i);
            if (segLen < 2 || i + segLen > bytes.Length) break;

            bool isSof = (marker >= 0xC0 && marker <= 0xCF)
                         && marker != 0xC4 // DHT
                         && marker != 0xC8 // JPG
                         && marker != 0xCC; // DAC
            if (isSof)
            {
                if (segLen < 7 || i + 7 > bytes.Length) return false;
                height = ReadU16BE(bytes, i + 3);
                width = ReadU16BE(bytes, i + 5);
                return width > 0 && height > 0;
            }

            i += segLen;
        }
        return false;
    }

    private static bool IsGifHeader(byte[] bytes) =>
        bytes.Length >= 6
        && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == '8'
        && (bytes[4] == '7' || bytes[4] == '9') && bytes[5] == 'a';

    private static bool LooksLikeSvgOrText(byte[] bytes)
    {
        int checkLen = Math.Min(bytes.Length, 512);
        string head = Encoding.UTF8.GetString(bytes, 0, checkLen).TrimStart('\uFEFF', ' ', '\t', '\r', '\n');
        return head.StartsWith("<svg", StringComparison.OrdinalIgnoreCase)
               || head.StartsWith("<?xml", StringComparison.OrdinalIgnoreCase)
               || head.StartsWith("<!DOCTYPE", StringComparison.OrdinalIgnoreCase)
               || head.StartsWith("<html", StringComparison.OrdinalIgnoreCase);
    }

    private static VideoInspectionResult InvalidVideo(string name, long size, string error) => new()
    {
        IsValid = false,
        Error = error,
        FileName = name,
        FileSizeBytes = size
    };

    private static bool HasSig(byte[] bytes, params byte[] sig)
    {
        if (bytes.Length < sig.Length) return false;
        for (int i = 0; i < sig.Length; i++)
            if (bytes[i] != sig[i]) return false;
        return true;
    }

    private static ushort ReadU16BE(byte[] b, int o) => (ushort)((b[o] << 8) | b[o + 1]);
    private static ushort ReadU16LE(byte[] b, int o) => (ushort)(b[o] | (b[o + 1] << 8));
    private static uint ReadU32BE(byte[] b, int o) =>
        ((uint)b[o] << 24) | ((uint)b[o + 1] << 16) | ((uint)b[o + 2] << 8) | b[o + 3];
    private static ulong ReadU64BE(byte[] b, int o) =>
        ((ulong)ReadU32BE(b, o) << 32) | ReadU32BE(b, o + 4);
    private static string ReadAscii4(byte[] b, int o) =>
        Encoding.ASCII.GetString(b, o, 4);

    /// <summary>
    /// Computes aspect-ratio-preserving target dimensions fitting within 1920x1080.
    /// </summary>
    internal static (int TargetW, int TargetH) ComputeScreenshotFitDimensions(int srcW, int srcH)
    {
        if (srcW <= MaxScreenshotWidth && srcH <= MaxScreenshotHeight)
            return (srcW, srcH);

        double scale = Math.Min(MaxScreenshotWidth / (double)srcW, MaxScreenshotHeight / (double)srcH);
        int dstW = Math.Clamp((int)Math.Round(srcW * scale), 1, MaxScreenshotWidth);
        int dstH = Math.Clamp((int)Math.Round(srcH * scale), 1, MaxScreenshotHeight);
        return (dstW, dstH);
    }

    internal static string ReplaceExtensionWithJpg(string fileName)
    {
        string baseName = Path.GetFileNameWithoutExtension(string.IsNullOrWhiteSpace(fileName) ? "screenshot" : fileName);
        if (string.IsNullOrWhiteSpace(baseName)) baseName = "screenshot";
        return baseName + ".jpg";
    }
}
