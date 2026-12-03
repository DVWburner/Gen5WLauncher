using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Text.Json;
using System.Threading.Tasks;
using SkiaSharp;

namespace Gen5WStudio.Services;

public sealed record ConversionResult(string RelativeRef, int FrameCount, int Fps, int Width, int Height, long TotalBytes, string Method);

/// <summary>
/// Cross-platform media converter (macOS + Windows) preparing external SVGs, static wallpapers, GIFs,
/// and video files (.mp4/.mov/.m4v/.avi/.webm) into KitKat-compatible ThemePack v2 assets via SkiaSharp & ffmpeg.
/// </summary>
public sealed class MediaConverterService
{
    public static string ImportSvg(string srcFilePath, string workspaceDir)
    {
        byte[] raw = File.ReadAllBytes(srcFilePath);
        byte[] clean = ThemePackageService.PrepareAssetBytesForPackage("icons/import.svg", raw);
        if (!ThemePackageService.ValidateFileContentSafety("icons/import.svg", clean, out string svgErr))
            throw new InvalidOperationException("Selected file is not a valid safe SVG document: " + svgErr);

        string iconsDir = Path.Combine(workspaceDir, "icons");
        Directory.CreateDirectory(iconsDir);
        string safeName = PackWorkspaceService.SanitizeId(Path.GetFileNameWithoutExtension(srcFilePath)) + ".svg";
        File.WriteAllBytes(Path.Combine(iconsDir, safeName), clean);
        return "icons/" + safeName;
    }

    public static string ImportStaticBitmap(string srcFilePath, string workspaceDir, int targetW, int targetH, int jpegQuality = 88)
    {
        string mediaDir = Path.Combine(workspaceDir, "media");
        Directory.CreateDirectory(mediaDir);
        using var bmp = SKBitmap.Decode(srcFilePath)
            ?? throw new InvalidOperationException("Could not decode image file: " + Path.GetFileName(srcFilePath));

        string safeBase = PackWorkspaceService.SanitizeId(Path.GetFileNameWithoutExtension(srcFilePath));
        string outFile = Path.Combine(mediaDir, safeBase + ".jpg");
        CropAndEncodeJpeg(bmp, targetW, targetH, jpegQuality, outFile);
        return "media/" + safeBase + ".jpg";
    }

    public static string ImportElementImage(string srcFilePath, string workspaceDir, int maxDim = 960)
    {
        string imgDir = Path.Combine(workspaceDir, "img");
        Directory.CreateDirectory(imgDir);
        string ext = Path.GetExtension(srcFilePath).ToLowerInvariant();
        string safeBase = PackWorkspaceService.SanitizeId(Path.GetFileNameWithoutExtension(srcFilePath));

        using var src = SKBitmap.Decode(srcFilePath)
            ?? throw new InvalidOperationException("Could not decode image file: " + Path.GetFileName(srcFilePath));

        SKBitmap toEncode = src;
        SKBitmap? scaled = null;
        try
        {
            if (src.Width > maxDim || src.Height > maxDim)
            {
                double scale = Math.Min(maxDim / (double)src.Width, maxDim / (double)src.Height);
                int nw = Math.Max(1, (int)Math.Round(src.Width * scale));
                int nh = Math.Max(1, (int)Math.Round(src.Height * scale));
                scaled = src.Resize(new SKImageInfo(nw, nh), SKFilterQuality.High);
                if (scaled != null) toEncode = scaled;
            }

            bool keepPng = ext is ".png" or ".webp" or ".gif" or ".bmp";
            string outExt = keepPng ? ".png" : ".jpg";
            string outPath = Path.Combine(imgDir, safeBase + outExt);
            using var img = SKImage.FromBitmap(toEncode);
            using var data = img.Encode(keepPng ? SKEncodedImageFormat.Png : SKEncodedImageFormat.Jpeg, 90);
            using var fs = File.Create(outPath);
            data.SaveTo(fs);
            return "img/" + safeBase + outExt;
        }
        finally
        {
            scaled?.Dispose();
        }
    }

    public static string ImportFont(string srcFilePath, string workspaceDir)
    {
        string ext = Path.GetExtension(srcFilePath).ToLowerInvariant();
        if (ext is not (".ttf" or ".otf"))
            throw new InvalidOperationException("Please select a .ttf or .otf font file.");
        byte[] fontBytes = File.ReadAllBytes(srcFilePath);
        using (var tf = SKTypeface.FromFile(srcFilePath))
        {
            if (tf == null) throw new InvalidOperationException("Invalid font file.");
        }
        string fontsDir = Path.Combine(workspaceDir, "fonts");
        Directory.CreateDirectory(fontsDir);
        string safeName = PackWorkspaceService.SanitizeId(Path.GetFileNameWithoutExtension(srcFilePath)) + ext;
        File.WriteAllBytes(Path.Combine(fontsDir, safeName), fontBytes);
        return "fonts/" + safeName;
    }

    public static Task<ConversionResult> ConvertAnimatedMediaToFramesAsync(
        string srcPath,
        string workspaceDir,
        string slotName,
        int targetW,
        int targetH,
        int targetFps,
        int maxSeconds,
        int jpegQuality,
        IProgress<string>? progress = null)
    {
        return Task.Run(() =>
        {
            string ext = Path.GetExtension(srcPath).ToLowerInvariant();
            string safeSlot = PackWorkspaceService.SanitizeId(slotName);
            string relDir = "anim/" + safeSlot;
            string outDir = Path.Combine(workspaceDir, "anim", safeSlot);
            if (Directory.Exists(outDir)) Directory.Delete(outDir, recursive: true);
            Directory.CreateDirectory(outDir);

            if (ext == ".gif")
            {
                progress?.Report("Decoding GIF frames...");
                return ConvertGifViaSkia(srcPath, outDir, relDir, targetW, targetH, targetFps, maxSeconds, jpegQuality);
            }

            if (TryFindFfmpeg(out string ffmpegExe))
            {
                progress?.Report("Converting video with ffmpeg...");
                return ConvertVideoViaFfmpeg(ffmpegExe, srcPath, outDir, relDir, targetW, targetH, targetFps, maxSeconds, jpegQuality);
            }

            throw new InvalidOperationException(
                "To convert .mp4/.mov/.webm video on macOS, please install ffmpeg (e.g. 'brew install ffmpeg') or use an animated .gif.");
        });
    }

    private static ConversionResult ConvertGifViaSkia(
        string gifPath, string outDir, string relDir,
        int targetW, int targetH, int targetFps, int maxSeconds, int jpegQuality)
    {
        using var stream = File.OpenRead(gifPath);
        using var codec = SKCodec.Create(stream)
            ?? throw new InvalidOperationException("Could not decode GIF file.");

        int totalSrcFrames = Math.Max(1, codec.FrameCount);
        int maxFrames = Math.Clamp(targetFps * maxSeconds, 8, 120);
        int srcDurationMs = 0;
        for (int i = 0; i < totalSrcFrames; i++)
        {
            int d = codec.FrameInfo != null && i < codec.FrameInfo.Length ? codec.FrameInfo[i].Duration : 60;
            srcDurationMs += d > 0 ? d : 60;
        }
        int effectiveFps = Math.Clamp((int)Math.Round(totalSrcFrames * 1000.0 / Math.Max(100, srcDurationMs)), 6, Math.Min(24, targetFps));
        int step = Math.Max(1, (int)Math.Ceiling(totalSrcFrames / (double)maxFrames));

        var info = new SKImageInfo(codec.Info.Width, codec.Info.Height, SKColorType.Bgra8888, SKAlphaType.Premul);
        using var canvasBmp = new SKBitmap(info);
        var frames = new List<string>();
        long totalBytes = 0;

        for (int i = 0; i < totalSrcFrames && frames.Count < maxFrames; i += step)
        {
            var opts = new SKCodecOptions(i);
            var res = codec.GetPixels(info, canvasBmp.GetPixels(), opts);
            if (res is SKCodecResult.Success or SKCodecResult.IncompleteInput)
            {
                string fname = $"f_{frames.Count + 1:0000}.jpg";
                string outFile = Path.Combine(outDir, fname);
                CropAndEncodeJpeg(canvasBmp, targetW, targetH, jpegQuality, outFile);
                totalBytes += new FileInfo(outFile).Length;
                frames.Add(fname);
            }
        }

        if (frames.Count == 0)
            throw new InvalidOperationException("GIF did not contain any decodable frames.");

        WriteFramesManifest(outDir, effectiveFps, frames);
        return new ConversionResult(relDir, frames.Count, effectiveFps, targetW, targetH, totalBytes, "SkiaSharp-GIF");
    }

    private static ConversionResult ConvertVideoViaFfmpeg(
        string ffmpegExe, string srcPath, string outDir, string relDir,
        int targetW, int targetH, int targetFps, int maxSeconds, int jpegQuality)
    {
        int clampedFps = Math.Clamp(targetFps, 6, 20);
        int clampedSec = Math.Clamp(maxSeconds, 2, 10);
        int q = Math.Clamp((int)Math.Round((100 - jpegQuality) / 3.0) + 2, 2, 12);

        string outPattern = Path.Combine(outDir, "f_%04d.jpg");
        string vf = $"fps={clampedFps},scale={targetW}:{targetH}:force_original_aspect_ratio=increase,crop={targetW}:{targetH}";
        var psi = new ProcessStartInfo(ffmpegExe)
        {
            UseShellExecute = false,
            RedirectStandardError = true,
            RedirectStandardOutput = true,
            CreateNoWindow = true
        };
        psi.ArgumentList.Add("-y");
        psi.ArgumentList.Add("-i");
        psi.ArgumentList.Add(srcPath);
        psi.ArgumentList.Add("-t");
        psi.ArgumentList.Add(clampedSec.ToString());
        psi.ArgumentList.Add("-vf");
        psi.ArgumentList.Add(vf);
        psi.ArgumentList.Add("-q:v");
        psi.ArgumentList.Add(q.ToString());
        psi.ArgumentList.Add(outPattern);

        using var proc = Process.Start(psi) ?? throw new InvalidOperationException("Failed starting ffmpeg.");
        string stderr = proc.StandardError.ReadToEnd();
        proc.WaitForExit(120000);
        if (proc.ExitCode != 0)
            throw new InvalidOperationException("ffmpeg failed: " + stderr);

        var frames = new List<string>();
        long totalBytes = 0;
        foreach (string f in Directory.GetFiles(outDir, "f_*.jpg"))
        {
            frames.Add(Path.GetFileName(f));
            totalBytes += new FileInfo(f).Length;
        }
        frames.Sort(StringComparer.OrdinalIgnoreCase);
        if (frames.Count == 0) throw new InvalidOperationException("ffmpeg produced 0 frames.");

        WriteFramesManifest(outDir, clampedFps, frames);
        return new ConversionResult(relDir, frames.Count, clampedFps, targetW, targetH, totalBytes, "ffmpeg");
    }

    private static void WriteFramesManifest(string outDir, int fps, List<string> frames)
    {
        string json = JsonSerializer.Serialize(new { fps, frames }, new JsonSerializerOptions { WriteIndented = true }) + "\n";
        File.WriteAllText(Path.Combine(outDir, "frames.json"), json, new UTF8Encoding(false));
    }

    private static void CropAndEncodeJpeg(SKBitmap src, int outW, int outH, int quality, string outPath)
    {
        var info = new SKImageInfo(outW, outH, SKColorType.Bgra8888, SKAlphaType.Premul);
        using var surface = SKSurface.Create(info);
        var canvas = surface.Canvas;
        canvas.Clear(SKColors.Black);

        double srcAspect = src.Width / (double)Math.Max(1, src.Height);
        double dstAspect = outW / (double)Math.Max(1, outH);
        float drawW, drawH;
        if (srcAspect > dstAspect)
        {
            drawH = outH;
            drawW = (float)(outH * srcAspect);
        }
        else
        {
            drawW = outW;
            drawH = (float)(outW / Math.Max(0.01, srcAspect));
        }
        float x = (outW - drawW) * 0.5f;
        float y = (outH - drawH) * 0.5f;

        using var paint = new SKPaint { FilterQuality = SKFilterQuality.High, IsAntialias = true };
        canvas.DrawBitmap(src, new SKRect(x, y, x + drawW, y + drawH), paint);

        using var img = surface.Snapshot();
        using var data = img.Encode(SKEncodedImageFormat.Jpeg, Math.Clamp(quality, 40, 95));
        using var fs = File.Create(outPath);
        data.SaveTo(fs);
    }

    private static bool TryFindFfmpeg(out string exePath)
    {
        foreach (string cand in new[]
        {
            "/opt/homebrew/bin/ffmpeg",
            "/usr/local/bin/ffmpeg",
            "/usr/bin/ffmpeg",
            "ffmpeg"
        })
        {
            try
            {
                if (Path.IsPathRooted(cand) && !File.Exists(cand)) continue;
                var psi = new ProcessStartInfo(cand, "-version")
                {
                    UseShellExecute = false,
                    RedirectStandardOutput = true,
                    RedirectStandardError = true,
                    CreateNoWindow = true
                };
                using var p = Process.Start(psi);
                p?.WaitForExit(3000);
                if (p != null && p.ExitCode == 0)
                {
                    exePath = cand;
                    return true;
                }
            }
            catch { }
        }
        exePath = "";
        return false;
    }
}
