using System;
using System.IO;
using Gen5WStudio.Models;
using SkiaSharp;

namespace Gen5WStudio.Services;

public static partial class StoreMediaHelper
{
    public static StoreUploadScreenshot PrepareScreenshotFromFile(string filePath)
    {
        if (string.IsNullOrWhiteSpace(filePath) || !File.Exists(filePath))
            throw new FileNotFoundException("Screenshot image file not found.", filePath);

        byte[] rawBytes = File.ReadAllBytes(filePath);
        return PrepareScreenshotFromBytes(rawBytes, Path.GetFileName(filePath));
    }

    /// <summary>
    /// Validates a PNG/JPEG screenshot and automatically downscales/compresses oversized images
    /// (&gt; 1920x1080 or &gt; 4 MB) preserving aspect ratio into &lt;= 1920x1080 JPEG (&lt;= 4 MB, aiming &lt;= 1.5 MB) via SkiaSharp.
    /// </summary>
    public static StoreUploadScreenshot PrepareScreenshotFromBytes(byte[] rawBytes, string fileName)
    {
        string safeName = string.IsNullOrWhiteSpace(fileName) ? "screenshot.png" : Path.GetFileName(fileName.Trim());
        var info = TryInspectImageBytes(rawBytes);
        if (!info.IsValid)
            throw new InvalidOperationException(info.Error ?? "Unsupported screenshot image format.");

        if (info.Width < MinScreenshotWidth || info.Height < MinScreenshotHeight)
            throw new InvalidOperationException(
                $"Screenshot '{safeName}' is too small ({info.Width}x{info.Height}). Minimum size is {MinScreenshotWidth}x{MinScreenshotHeight}.");

        if (info.Width <= MaxScreenshotWidth && info.Height <= MaxScreenshotHeight && rawBytes.Length <= MaxScreenshotBytes)
        {
            return new StoreUploadScreenshot
            {
                FileName = safeName,
                ContentType = info.ContentType,
                Bytes = rawBytes,
                Width = info.Width,
                Height = info.Height,
                WasResized = false
            };
        }

        using var src = SKBitmap.Decode(rawBytes)
            ?? throw new InvalidOperationException($"Could not decode screenshot image '{safeName}'.");

        var (dstW, dstH) = ComputeScreenshotFitDimensions(src.Width, src.Height);
        if (dstW < MinScreenshotWidth || dstH < MinScreenshotHeight)
        {
            throw new InvalidOperationException(
                $"Screenshot '{safeName}' aspect ratio ({src.Width}x{src.Height}) scales below minimum {MinScreenshotWidth}x{MinScreenshotHeight}.");
        }

        SKBitmap? resized = null;
        try
        {
            SKBitmap target = src;
            if (dstW != src.Width || dstH != src.Height)
            {
                resized = src.Resize(new SKImageInfo(dstW, dstH), SKFilterQuality.High)
                    ?? throw new InvalidOperationException("SkiaSharp failed resizing oversized screenshot.");
                target = resized;
            }

            byte[]? encoded = null;
            using var img = SKImage.FromBitmap(target);
            int[] qualities = { 88, 80, 72, 62, 50 };
            foreach (int q in qualities)
            {
                using var data = img.Encode(SKEncodedImageFormat.Jpeg, q);
                encoded = data.ToArray();
                if (encoded.Length <= TargetCompressedScreenshotBytes)
                    break;
            }

            if (encoded == null)
                throw new InvalidOperationException("Failed to optimize oversized screenshot.");
            if (!ValidateScreenshotBytes(encoded, out var finalInfo, out string? err))
                throw new InvalidOperationException(err ?? "Failed to optimize oversized screenshot.");

            return new StoreUploadScreenshot
            {
                FileName = ReplaceExtensionWithJpg(safeName),
                ContentType = "image/jpeg",
                Bytes = encoded,
                Width = finalInfo.Width,
                Height = finalInfo.Height,
                WasResized = true,
                ResizeNote = $"Auto-resized {info.Width}x{info.Height} ({FormatSize(rawBytes.Length)}) \u2192 {finalInfo.Width}x{finalInfo.Height} JPEG ({FormatSize(encoded.Length)})"
            };
        }
        finally
        {
            resized?.Dispose();
        }
    }
}
