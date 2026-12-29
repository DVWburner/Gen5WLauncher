using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using Gen5WStudio.Models;

namespace Gen5WStudio.Services;

/// <summary>
/// Cross-platform Theme Store v1.4 self-test suite executed by both Windows WPF
/// and macOS Avalonia --self-test runs.
/// </summary>
public static class StoreMediaSelfTest
{
    public static void RunAll(
        byte[] validCanvasPng,
        byte[] oversized2560x1440Png,
        byte[] validJpegBytes,
        string builtZipPath,
        ThemeManifestModel builtManifest)
    {
        TestImageInspector(validCanvasPng, validJpegBytes);
        TestScreenshotAutoResize(validCanvasPng, oversized2560x1440Png);
        TestSyntheticVideoAndGifGuardrails();
        TestCloudflare95MbGuard();
        TestSnapshotTrayService(validCanvasPng);
        TestLoopbackStoreV14Contract(validCanvasPng, validJpegBytes, builtZipPath, builtManifest);
    }

    private static void TestImageInspector(byte[] validCanvasPng, byte[] validJpegBytes)
    {
        var pngInfo = StoreMediaHelper.TryInspectImageBytes(validCanvasPng);
        if (!pngInfo.IsValid || pngInfo.ContentType != "image/png" || pngInfo.Width < 320 || pngInfo.Height < 120)
            throw new InvalidOperationException($"PNG inspection failed: valid={pngInfo.IsValid}, {pngInfo.Width}x{pngInfo.Height}, err={pngInfo.Error}");

        var jpgInfo = StoreMediaHelper.TryInspectImageBytes(validJpegBytes);
        if (!jpgInfo.IsValid || jpgInfo.ContentType != "image/jpeg" || jpgInfo.Width <= 0 || jpgInfo.Height <= 0)
            throw new InvalidOperationException($"JPEG inspection failed: valid={jpgInfo.IsValid}, {jpgInfo.Width}x{jpgInfo.Height}, err={jpgInfo.Error}");

        // Blocked formats as screenshots
        byte[] fakeWebp = Encoding.ASCII.GetBytes("RIFF\x24\x00\x00\x00WEBPVP8 \x10\x00\x00\x00");
        if (StoreMediaHelper.TryInspectImageBytes(fakeWebp).IsValid)
            throw new InvalidOperationException("WebP must be rejected as screenshot.");

        byte[] fakeGif = BuildSyntheticGif(320, 180, frameCount: 4, delayCs: 50);
        if (StoreMediaHelper.TryInspectImageBytes(fakeGif).IsValid)
            throw new InvalidOperationException("GIF must be rejected as screenshot.");

        byte[] fakeSvg = Encoding.UTF8.GetBytes("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"200\" height=\"100\"></svg>");
        if (StoreMediaHelper.TryInspectImageBytes(fakeSvg).IsValid)
            throw new InvalidOperationException("SVG must be rejected as screenshot.");

        byte[] fakeExe = new byte[] { 0x4D, 0x5A, 0x90, 0x00, 0x03, 0x00, 0x00, 0x00, 0x04, 0x00, 0x00, 0x00, 0xFF, 0xFF };
        if (StoreMediaHelper.TryInspectImageBytes(fakeExe).IsValid)
            throw new InvalidOperationException("MZ executable must be rejected as screenshot.");
    }

    private static void TestScreenshotAutoResize(byte[] validCanvasPng, byte[] oversized2560x1440Png)
    {
        var compliant = StoreMediaHelper.PrepareScreenshotFromBytes(validCanvasPng, "canvas.png");
        if (compliant.WasResized || compliant.ContentType != "image/png" || compliant.Width < 320)
            throw new InvalidOperationException("Compliant canvas PNG should pass through without resizing.");

        var resized = StoreMediaHelper.PrepareScreenshotFromBytes(oversized2560x1440Png, "huge_4k_shot.png");
        if (!resized.WasResized
            || resized.ContentType != "image/jpeg"
            || !resized.FileName.EndsWith(".jpg", StringComparison.OrdinalIgnoreCase)
            || resized.Width != 1920
            || resized.Height != 1080
            || resized.Bytes.Length > StoreMediaHelper.MaxScreenshotBytes)
        {
            throw new InvalidOperationException(
                $"Oversized screenshot auto-resize failed: resized={resized.WasResized}, ct={resized.ContentType}, {resized.Width}x{resized.Height}, bytes={resized.Bytes.Length}");
        }

        // Verify resized JPEG passes pure-C# validator
        if (!StoreMediaHelper.ValidateScreenshotBytes(resized.Bytes, out var recheck, out string? reErr)
            || recheck.Width != 1920 || recheck.Height != 1080)
        {
            throw new InvalidOperationException("Resized JPEG failed ValidateScreenshotBytes: " + reErr);
        }

        // Too-small PNG (64x32) must fail
        byte[] tinyPngHeader = BuildFakePngHeader(64, 32);
        bool tinyRejected = false;
        try { StoreMediaHelper.PrepareScreenshotFromBytes(tinyPngHeader, "tiny.png"); }
        catch (InvalidOperationException) { tinyRejected = true; }
        if (!tinyRejected)
            throw new InvalidOperationException("Tiny 64x32 screenshot must be rejected (< 120x60).");
    }

    private static void TestSyntheticVideoAndGifGuardrails()
    {
        // 1) Fast-path compliant silent H.264 avc1 960x360 5.0s MP4
        byte[] fastMp4 = BuildSyntheticMp4("isom", "avc1", 960, 360, durationMs: 5000, includeAudio: false, padMdatBytes: 12000);
        var fastRes = StoreMediaHelper.InspectPreviewVideoBytes(fastMp4, "demo_fast.mp4");
        if (!fastRes.IsValid || fastRes.WillServerNormalize || fastRes.HasAudio
            || fastRes.Codec != "avc1" || fastRes.Width != 960 || fastRes.Height != 360 || fastRes.DurationMs != 5000
            || !fastRes.StatusNote.Contains("Fast upload ready", StringComparison.OrdinalIgnoreCase))
        {
            throw new InvalidOperationException($"Fast-path MP4 check failed: valid={fastRes.IsValid}, norm={fastRes.WillServerNormalize}, note='{fastRes.StatusNote}', err='{fastRes.Error}'");
        }

        // 2) avc1 with soun audio track -> valid, WillServerNormalize = true
        byte[] audioMp4 = BuildSyntheticMp4("mp42", "avc1", 960, 360, durationMs: 4500, includeAudio: true);
        var audioRes = StoreMediaHelper.InspectPreviewVideoBytes(audioMp4, "with_audio.mp4");
        if (!audioRes.IsValid || !audioRes.HasAudio || !audioRes.WillServerNormalize)
            throw new InvalidOperationException("MP4 with audio track must be valid and flagged WillServerNormalize.");

        // 3) HEVC hev1 & hvc1 & avc3 -> valid, HEVC flagged WillServerNormalize
        byte[] hevcMp4 = BuildSyntheticMp4("isom", "hev1", 960, 360, durationMs: 6000, includeAudio: false);
        var hevcRes = StoreMediaHelper.InspectPreviewVideoBytes(hevcMp4, "iphone_hevc.mp4");
        if (!hevcRes.IsValid || !hevcRes.WillServerNormalize || hevcRes.Codec != "hev1")
            throw new InvalidOperationException("HEVC hev1 MP4 must be valid and flagged WillServerNormalize.");

        var hvc1Res = StoreMediaHelper.InspectPreviewVideoBytes(
            BuildSyntheticMp4("isom", "hvc1", 960, 360, durationMs: 3000, includeAudio: false), "clip.mp4");
        if (!hvc1Res.IsValid || !hvc1Res.WillServerNormalize)
            throw new InvalidOperationException("HEVC hvc1 MP4 must be valid and flagged WillServerNormalize.");

        var avc3Res = StoreMediaHelper.InspectPreviewVideoBytes(
            BuildSyntheticMp4("isom", "avc3", 960, 360, durationMs: 3000, includeAudio: false), "clip_avc3.mp4");
        if (!avc3Res.IsValid || avc3Res.WillServerNormalize)
            throw new InvalidOperationException("Compliant silent avc3 MP4 must pass fast path.");

        // 4) Oversized 1920x1080 avc1 -> valid, WillServerNormalize = true
        var hdRes = StoreMediaHelper.InspectPreviewVideoBytes(
            BuildSyntheticMp4("isom", "avc1", 1920, 1080, durationMs: 5000, includeAudio: false), "hd.mp4");
        if (!hdRes.IsValid || !hdRes.WillServerNormalize)
            throw new InvalidOperationException("1920x1080 MP4 must be valid and flagged WillServerNormalize.");

        // 5) QuickTime .mov container -> valid, ContentType video/quicktime, WillServerNormalize = true
        var movRes = StoreMediaHelper.InspectPreviewVideoBytes(
            BuildSyntheticMp4("qt  ", "avc1", 960, 360, durationMs: 4000, includeAudio: false), "capture.mov");
        if (!movRes.IsValid || !movRes.WillServerNormalize || movRes.ContentType != "video/quicktime")
            throw new InvalidOperationException("QuickTime .mov must be valid, video/quicktime, and flagged WillServerNormalize.");

        // 6) 15.4s (inside 15.5s grace) -> valid
        var graceRes = StoreMediaHelper.InspectPreviewVideoBytes(
            BuildSyntheticMp4("isom", "avc1", 960, 360, durationMs: 15400, includeAudio: false), "grace.mp4");
        if (!graceRes.IsValid)
            throw new InvalidOperationException("15.4s MP4 within 15.5s grace should be accepted: " + graceRes.Error);

        // 6b) moov-after-mdat (non-faststart phone capture) + high-bitrate (>1.5 Mbps) + >3 MB checks + ValidatePreviewVideoFile on disk
        byte[] moovAfterMdat = BuildSyntheticMp4("isom", "avc1", 960, 360, durationMs: 5000, includeAudio: false, padMdatBytes: 8192, moovAtEnd: true);
        var lateMoovRes = StoreMediaHelper.InspectPreviewVideoBytes(moovAfterMdat, "late_moov.mp4");
        if (!lateMoovRes.IsValid || lateMoovRes.WillServerNormalize || lateMoovRes.Width != 960)
            throw new InvalidOperationException("moov-after-mdat compliant MP4 should pass fast path: " + lateMoovRes.Error);

        byte[] highBitrateMp4 = BuildSyntheticMp4("isom", "avc1", 960, 360, durationMs: 1000, includeAudio: false, padMdatBytes: 300_000); // ~2.4 Mbps
        var highBrRes = StoreMediaHelper.InspectPreviewVideoBytes(highBitrateMp4, "high_br.mp4");
        if (!highBrRes.IsValid || !highBrRes.WillServerNormalize)
            throw new InvalidOperationException(">1.5 Mbps MP4 must be valid and flagged WillServerNormalize.");

        byte[] over3MbMp4 = BuildSyntheticMp4("isom", "avc1", 960, 360, durationMs: 14000, includeAudio: false, padMdatBytes: 3_200_000); // >3 MB
        var over3MbRes = StoreMediaHelper.InspectPreviewVideoBytes(over3MbMp4, "over3mb.mp4");
        if (!over3MbRes.IsValid || !over3MbRes.WillServerNormalize)
            throw new InvalidOperationException(">3 MB MP4 must be valid and flagged WillServerNormalize.");

        string tmpVidPath = Path.Combine(Path.GetTempPath(), $"gen5w_vidcheck_{Guid.NewGuid():N}.mp4");
        try
        {
            File.WriteAllBytes(tmpVidPath, fastMp4);
            var diskCheck = StoreMediaHelper.ValidatePreviewVideoFile(tmpVidPath);
            if (!diskCheck.IsValid || diskCheck.WillServerNormalize || diskCheck.DurationMs != 5000)
                throw new InvalidOperationException("ValidatePreviewVideoFile failed on valid MP4: " + diskCheck.Error);
        }
        finally
        {
            try { if (File.Exists(tmpVidPath)) File.Delete(tmpVidPath); } catch { }
        }

        // 7) Rejected MP4 cases: vp09, av01, too short (0.2s), too long (18s), audio-only, > 20 MB
        if (StoreMediaHelper.InspectPreviewVideoBytes(
                BuildSyntheticMp4("isom", "vp09", 960, 360, durationMs: 4000, includeAudio: false), "vp9.mp4").IsValid)
            throw new InvalidOperationException("vp09 codec must be rejected.");

        if (StoreMediaHelper.InspectPreviewVideoBytes(
                BuildSyntheticMp4("isom", "av01", 960, 360, durationMs: 4000, includeAudio: false), "av1.mp4").IsValid)
            throw new InvalidOperationException("av01 codec must be rejected.");

        if (StoreMediaHelper.InspectPreviewVideoBytes(
                BuildSyntheticMp4("isom", "avc1", 960, 360, durationMs: 200, includeAudio: false), "short.mp4").IsValid)
            throw new InvalidOperationException("< 0.5s MP4 must be rejected.");

        if (StoreMediaHelper.InspectPreviewVideoBytes(
                BuildSyntheticMp4("isom", "avc1", 960, 360, durationMs: 18000, includeAudio: false), "long.mp4").IsValid)
            throw new InvalidOperationException("> 15.5s MP4 must be rejected.");

        if (StoreMediaHelper.InspectPreviewVideoBytes(
                BuildSyntheticMp4("isom", null, 0, 0, durationMs: 4000, includeAudio: true), "audio_only.mp4").IsValid)
            throw new InvalidOperationException("Audio-only MP4 with missing video track must be rejected.");

        byte[] oversizedVideo = new byte[StoreMediaHelper.MaxPreviewVideoBytes + 16];
        if (StoreMediaHelper.InspectPreviewVideoBytes(oversizedVideo, "huge.mp4").IsValid)
            throw new InvalidOperationException("> 20 MB video must be rejected.");

        // 8) Animated GIF tests: valid 6.2s, static 1-frame, too short (0.2s), too long (20s)
        byte[] validGif = BuildSyntheticGif(480, 180, frameCount: 31, delayCs: 20); // 31 * 200ms = 6.2s
        var gifOk = StoreMediaHelper.InspectPreviewVideoBytes(validGif, "demo.gif");
        if (!gifOk.IsValid || !gifOk.IsGif || !gifOk.WillServerNormalize || gifOk.DurationMs != 6200
            || gifOk.ContentType != "image/gif"
            || !gifOk.StatusNote.Contains("Animated GIF (6.2s)", StringComparison.Ordinal))
        {
            throw new InvalidOperationException($"Valid animated GIF check failed: valid={gifOk.IsValid}, dur={gifOk.DurationMs}, note='{gifOk.StatusNote}', err='{gifOk.Error}'");
        }

        if (StoreMediaHelper.InspectPreviewVideoBytes(BuildSyntheticGif(480, 180, frameCount: 1, delayCs: 100), "static.gif").IsValid)
            throw new InvalidOperationException("Single-frame static GIF must be rejected.");

        if (StoreMediaHelper.InspectPreviewVideoBytes(BuildSyntheticGif(480, 180, frameCount: 2, delayCs: 10), "short.gif").IsValid)
            throw new InvalidOperationException("< 0.5s animated GIF must be rejected.");

        if (StoreMediaHelper.InspectPreviewVideoBytes(BuildSyntheticGif(480, 180, frameCount: 20, delayCs: 100), "long.gif").IsValid)
            throw new InvalidOperationException("> 15.5s animated GIF must be rejected.");
    }

    private static void TestCloudflare95MbGuard()
    {
        if (!StoreMediaHelper.ValidateCombinedUploadSize(70L * 1024 * 1024, 512 * 1024, null, out _, out _))
            throw new InvalidOperationException("70.5 MB combined upload should pass 95 MB Cloudflare guard.");

        var media = new StoreUploadMediaPayload
        {
            PreviewVideo = new StoreUploadVideo { Bytes = new byte[15 * 1024 * 1024] }
        };
        if (StoreMediaHelper.ValidateCombinedUploadSize(80L * 1024 * 1024, 512 * 1024, media, out long total, out string? err))
            throw new InvalidOperationException($"Expected >= 95 MB ({total} B) upload to be rejected.");
        if (string.IsNullOrWhiteSpace(err))
            throw new InvalidOperationException("Expected clear error message for 95 MB rejection.");
    }

    private static void TestSnapshotTrayService(byte[] validCanvasPng)
    {
        string? prevOverride = ThemeSnapshotTrayService.RootDirectoryOverride;
        string testRoot = Path.Combine(Path.GetTempPath(), $"gen5w_snaps_test_{Guid.NewGuid():N}");
        string snapRoot = Path.Combine(testRoot, "Snapshots");
        string fakeThemeDir = Path.Combine(testRoot, "workspace_theme_dir");
        Directory.CreateDirectory(snapRoot);
        Directory.CreateDirectory(fakeThemeDir);

        try
        {
            ThemeSnapshotTrayService.RootDirectoryOverride = snapRoot;

            // 1) Save & list chronologically + path/bytes integrity
            string themeA = "wayfinder-pro";
            string themeB = "neon-cluster";

            string labelA1 = ThemeSnapshotTrayService.BuildDefaultSnapshotLabel("Wayfinder", isDayMode: false);
            string labelA2 = ThemeSnapshotTrayService.BuildDefaultSnapshotLabel("Wayfinder", isDayMode: true);
            string labelA3 = ThemeSnapshotTrayService.BuildDefaultSnapshotLabel("EV & Tires", isDayMode: true, charging: true);
            if (labelA1 != "Wayfinder \u00B7 Night"
                || labelA2 != "Wayfinder \u00B7 Day"
                || labelA3 != "EV & Tires \u00B7 Day \u00B7 Charging")
            {
                throw new InvalidOperationException($"Unexpected default snapshot labels: '{labelA1}', '{labelA2}', '{labelA3}'.");
            }

            var s1 = ThemeSnapshotTrayService.SaveSnapshot(themeA, validCanvasPng, labelA1, "Wayfinder", isDayMode: false);
            var s2 = ThemeSnapshotTrayService.SaveSnapshot(themeA, validCanvasPng, labelA2, "Wayfinder", isDayMode: true);
            var s3 = ThemeSnapshotTrayService.SaveSnapshot(themeA, validCanvasPng, labelA3, "EV & Tires", isDayMode: true);

            if (ThemeSnapshotTrayService.CountSnapshots(themeA) != 3)
                throw new InvalidOperationException("Expected 3 snapshots saved for themeA.");

            var listA = ThemeSnapshotTrayService.ListSnapshots(themeA);
            if (listA.Count != 3 || listA[0].Id != s1.Id || listA[1].Id != s2.Id || listA[2].Id != s3.Id)
                throw new InvalidOperationException("Snapshot listing order mismatch (expected chronological).");
            if (listA[1].IsDayMode != true || listA[0].IsDayMode != false
                || listA[0].Width <= 0 || listA[0].Height <= 0
                || listA[0].SizeBytes != validCanvasPng.Length
                || !listA[0].FileName.EndsWith(".png", StringComparison.OrdinalIgnoreCase))
            {
                throw new InvalidOperationException("Saved snapshot metadata fields invalid.");
            }

            string? pathS1 = ThemeSnapshotTrayService.GetSnapshotPath(themeA, s1.Id);
            if (string.IsNullOrWhiteSpace(pathS1) || !File.Exists(pathS1)
                || !Path.GetFullPath(pathS1).StartsWith(Path.GetFullPath(snapRoot), StringComparison.OrdinalIgnoreCase))
            {
                throw new InvalidOperationException("Snapshot file path missing or escaped RootDirectoryOverride.");
            }

            byte[]? readBack = ThemeSnapshotTrayService.ReadSnapshotBytes(themeA, s1.Id);
            if (readBack == null || !readBack.SequenceEqual(validCanvasPng))
                throw new InvalidOperationException("ReadSnapshotBytes did not match original PNG bytes.");

            // 2) Per-theme isolation + path traversal safety
            var sb1 = ThemeSnapshotTrayService.SaveSnapshot(themeB, validCanvasPng, "Main \u00B7 Night", "Main", isDayMode: false);
            if (ThemeSnapshotTrayService.CountSnapshots(themeB) != 1 || ThemeSnapshotTrayService.CountSnapshots(themeA) != 3)
                throw new InvalidOperationException("Per-theme snapshot isolation failed.");

            string traversalDir = ThemeSnapshotTrayService.GetThemeSnapshotsDir("../evil/../../escape");
            if (!Path.GetFullPath(traversalDir).StartsWith(Path.GetFullPath(snapRoot), StringComparison.OrdinalIgnoreCase))
                throw new InvalidOperationException("SafeThemeFolder failed to block path traversal.");

            // 3) Delete middle snapshot
            string? pathS2 = ThemeSnapshotTrayService.GetSnapshotPath(themeA, s2.Id);
            if (!ThemeSnapshotTrayService.DeleteSnapshot(themeA, s2.Id))
                throw new InvalidOperationException("DeleteSnapshot returned false for existing snapshot.");
            if (ThemeSnapshotTrayService.DeleteSnapshot(themeA, s2.Id))
                throw new InvalidOperationException("Second DeleteSnapshot should return false.");
            if (!string.IsNullOrWhiteSpace(pathS2) && File.Exists(pathS2))
                throw new InvalidOperationException("Deleted snapshot PNG still exists on disk.");
            if (ThemeSnapshotTrayService.ReadSnapshotBytes(themeA, s2.Id) != null)
                throw new InvalidOperationException("ReadSnapshotBytes returned data for deleted snapshot.");

            var afterDel = ThemeSnapshotTrayService.ListSnapshots(themeA);
            if (afterDel.Count != 2 || afterDel[0].Id != s1.Id || afterDel[1].Id != s3.Id)
                throw new InvalidOperationException("Remaining snapshots after delete did not preserve order.");

            // 4) Missing-PNG self-heal on ListSnapshots
            File.Delete(pathS1!);
            var healed = ThemeSnapshotTrayService.ListSnapshots(themeA);
            if (healed.Count != 1 || healed[0].Id != s3.Id)
                throw new InvalidOperationException($"Missing-PNG self-heal failed (expected 1 remaining, got {healed.Count}).");
            string indexA = Path.Combine(ThemeSnapshotTrayService.GetThemeSnapshotsDir(themeA), "snapshots.json");
            string indexJson = File.ReadAllText(indexA, Encoding.UTF8);
            if (indexJson.Contains(s1.Id, StringComparison.OrdinalIgnoreCase))
                throw new InvalidOperationException("Self-healed snapshots.json still referenced deleted PNG.");

            // Verify themeB was completely untouched by themeA delete/heal
            if (ThemeSnapshotTrayService.CountSnapshots(themeB) != 1
                || ThemeSnapshotTrayService.ReadSnapshotBytes(themeB, sb1.Id) == null)
            {
                throw new InvalidOperationException("Operations on themeA unexpectedly affected themeB.");
            }

            // 5) 24-snapshot cap eviction (oldest evicted from both index and disk)
            string themeCap = "cap-eviction-theme";
            var savedCapEntries = new List<ThemeSnapshotEntry>();
            for (int i = 1; i <= 27; i++)
                savedCapEntries.Add(ThemeSnapshotTrayService.SaveSnapshot(themeCap, validCanvasPng, $"Snap {i}", $"Page {i}", i % 2 == 0));

            var capList = ThemeSnapshotTrayService.ListSnapshots(themeCap);
            if (capList.Count != ThemeSnapshotTrayService.MaxSnapshotsPerTheme)
                throw new InvalidOperationException($"Expected cap of {ThemeSnapshotTrayService.MaxSnapshotsPerTheme} snapshots, got {capList.Count}.");
            if (capList[0].Label != "Snap 4" || capList[^1].Label != "Snap 27")
                throw new InvalidOperationException($"Cap eviction did not evict oldest entries (first='{capList[0].Label}', last='{capList[^1].Label}').");
            string capDir = ThemeSnapshotTrayService.GetThemeSnapshotsDir(themeCap);
            int pngFilesOnDisk = Directory.GetFiles(capDir, "*.png").Length;
            if (pngFilesOnDisk != ThemeSnapshotTrayService.MaxSnapshotsPerTheme)
                throw new InvalidOperationException($"Expected {ThemeSnapshotTrayService.MaxSnapshotsPerTheme} PNG files on disk after eviction, found {pngFilesOnDisk}.");

            // 6) Clear snapshots
            int cleared = ThemeSnapshotTrayService.ClearSnapshots(themeCap);
            if (cleared != ThemeSnapshotTrayService.MaxSnapshotsPerTheme || ThemeSnapshotTrayService.CountSnapshots(themeCap) != 0)
                throw new InvalidOperationException($"ClearSnapshots failed (cleared={cleared}, remaining={ThemeSnapshotTrayService.CountSnapshots(themeCap)}).");
            if (Directory.Exists(capDir) && Directory.GetFiles(capDir).Length > 0)
                throw new InvalidOperationException("ClearSnapshots left files behind in theme snapshot directory.");

            // 7) Zero files written inside theme workspace dir
            if (Directory.GetFiles(fakeThemeDir, "*", SearchOption.AllDirectories).Length != 0)
                throw new InvalidOperationException("ThemeSnapshotTrayService wrote unexpected files inside theme workspace directory.");

            // 8) Non-PNG bytes rejected
            bool nonPngRejected = false;
            try { ThemeSnapshotTrayService.SaveSnapshot(themeA, Encoding.UTF8.GetBytes("not a png"), "Bad"); }
            catch (InvalidOperationException) { nonPngRejected = true; }
            if (!nonPngRejected)
                throw new InvalidOperationException("SaveSnapshot must reject non-PNG payloads.");
        }
        finally
        {
            ThemeSnapshotTrayService.RootDirectoryOverride = prevOverride;
            try { if (Directory.Exists(testRoot)) Directory.Delete(testRoot, recursive: true); } catch { }
        }
    }

    private static void TestLoopbackStoreV14Contract(
        byte[] validCanvasPng,
        byte[] validJpegBytes,
        string builtZipPath,
        ThemeManifestModel builtManifest)
    {
        byte[] fastMp4 = BuildSyntheticMp4("isom", "avc1", 960, 360, durationMs: 6200, includeAudio: false, padMdatBytes: 4096);

        int freePort;
        using (var probe = new TcpListener(IPAddress.Loopback, 0))
        {
            probe.Start();
            freePort = ((IPEndPoint)probe.LocalEndpoint).Port;
        }
        string baseUrl = $"http://127.0.0.1:{freePort}/";

        using var listener = new HttpListener();
        listener.Prefixes.Add(baseUrl);
        listener.Start();

        bool sawIncludeMediaOnList = false;
        bool sawIncludeMediaOnDetail = false;
        int capturedScreenshotParts = 0;
        bool capturedVideoPart = false;
        bool capturedPosterPart = false;
        bool? capturedKeepExistingMedia = null;
        bool detailWrappedMode = false;

        var serverTask = Task.Run(async () =>
        {
            while (listener.IsListening)
            {
                HttpListenerContext ctx;
                try { ctx = await listener.GetContextAsync().ConfigureAwait(false); }
                catch { break; }

                using var resp = ctx.Response;
                string path = ctx.Request.Url?.AbsolutePath ?? "/";
                string query = ctx.Request.Url?.Query ?? "";
                string method = ctx.Request.HttpMethod;

                static void WriteJson(HttpListenerResponse r, int status, string json)
                {
                    r.StatusCode = status;
                    r.ContentType = "application/json; charset=utf-8";
                    byte[] b = Encoding.UTF8.GetBytes(json);
                    r.ContentLength64 = b.Length;
                    r.OutputStream.Write(b, 0, b.Length);
                }

                if (method == "GET" && path == "/api/v1/themes")
                {
                    sawIncludeMediaOnList = query.Contains("includeMedia=true", StringComparison.OrdinalIgnoreCase);
                    WriteJson(resp, 200, """
                    {
                      "themes": [
                        {
                          "id": "media-rich",
                          "name": "Media Rich Theme",
                          "author": "Tapple",
                          "version": "1.4.0",
                          "revision": 2,
                          "category": "EV & Telemetry",
                          "updatedAt": "2026-12-29T18:00:00Z",
                          "downloadUrl": "/downloads/media-rich.zip",
                          "thumbnailUrl": "/thumbs/media-rich.png",
                          "screenshots": [
                            { "url": "/media/shot1.png", "contentType": "image/png", "width": 1280, "height": 480 },
                            { "url": "/media/shot2.jpg", "contentType": "image/jpeg", "width": 1920, "height": 720 },
                            { "url": "http://evil.example.com/blocked.png", "contentType": "image/png", "width": 640, "height": 360 }
                          ],
                          "previewVideo": {
                            "url": "/media/demo.mp4",
                            "contentType": "video/mp4",
                            "posterUrl": "/media/demo_poster.jpg",
                            "posterContentType": "image/jpeg",
                            "width": 960,
                            "height": 360,
                            "durationMs": 6200,
                            "fileSizeBytes": 1420000
                          }
                        },
                        {
                          "id": "unsafe-vid",
                          "name": "Unsafe Video Theme",
                          "author": "Bob",
                          "version": "1.0.0",
                          "revision": 1,
                          "category": "Minimal",
                          "updatedAt": "2026-12-28T10:00:00Z",
                          "downloadUrl": "/downloads/unsafe.zip",
                          "previewVideo": {
                            "url": "http://insecure.example.com/demo.mp4",
                            "posterUrl": "http://insecure.example.com/poster.jpg",
                            "width": 960,
                            "height": 360,
                            "durationMs": 5000,
                            "fileSizeBytes": 500000
                          }
                        }
                      ]
                    }
                    """);
                }
                else if (method == "GET" && path == "/api/v1/themes/media-rich")
                {
                    sawIncludeMediaOnDetail = query.Contains("includeMedia=true", StringComparison.OrdinalIgnoreCase);
                    const string themeJson = """
                    {
                      "id": "media-rich",
                      "name": "Media Rich Theme",
                      "author": "Tapple",
                      "version": "1.4.0",
                      "revision": 2,
                      "category": "EV & Telemetry",
                      "downloadUrl": "/downloads/media-rich.zip",
                      "thumbnailUrl": "/thumbs/media-rich.png",
                      "screenshots": [
                        { "url": "/media/shot1.png", "contentType": "image/png", "width": 1280, "height": 480 }
                      ],
                      "previewVideo": {
                        "url": "/media/demo.mp4",
                        "contentType": "video/mp4",
                        "posterUrl": "/media/demo_poster.jpg",
                        "width": 960,
                        "height": 360,
                        "durationMs": 6200,
                        "fileSizeBytes": 1420000
                      }
                    }
                    """;
                    WriteJson(resp, 200, detailWrappedMode ? $"{{\"ok\":true,\"theme\":{themeJson}}}" : themeJson);
                }
                else if (method == "GET" && path == "/media/demo.mp4")
                {
                    resp.StatusCode = 200;
                    resp.ContentType = "video/mp4";
                    resp.ContentLength64 = fastMp4.Length;
                    resp.OutputStream.Write(fastMp4, 0, fastMp4.Length);
                }
                else if (method == "POST" && path == "/api/v1/themes")
                {
                    using var ms = new MemoryStream();
                    await ctx.Request.InputStream.CopyToAsync(ms).ConfigureAwait(false);
                    string rawBody = Encoding.Latin1.GetString(ms.ToArray());

                    capturedScreenshotParts = Regex.Matches(rawBody, @"name=""?screenshots""?(?:;|\r|\n)", RegexOptions.IgnoreCase).Count;
                    capturedVideoPart = Regex.IsMatch(rawBody, @"name=""?previewVideo""?(?:;|\r|\n)", RegexOptions.IgnoreCase);
                    capturedPosterPart = Regex.IsMatch(rawBody, @"name=""?previewVideoPoster""?(?:;|\r|\n)", RegexOptions.IgnoreCase);

                    // Extract JSON payload of the "metadata" multipart section
                    capturedKeepExistingMedia = null;
                    var metaMatch = Regex.Match(rawBody, @"name=""?metadata""?[^\r\n]*\r?\n(?:[^\r\n]+\r?\n)*\r?\n(\{[\s\S]*?\})\r?\n--", RegexOptions.IgnoreCase);
                    if (metaMatch.Success)
                    {
                        using var doc = JsonDocument.Parse(metaMatch.Groups[1].Value);
                        if (doc.RootElement.TryGetProperty("keepExistingMedia", out var kem) && kem.ValueKind == JsonValueKind.True)
                            capturedKeepExistingMedia = true;
                        else
                            capturedKeepExistingMedia = false;
                    }

                    WriteJson(resp, 201, """
                    {
                      "ok": true,
                      "message": "Uploaded with media!",
                      "theme": {
                        "id": "store-test",
                        "name": "Store Test Theme",
                        "author": "Tester",
                        "version": "1.0.0",
                        "revision": 3,
                        "screenshots": [
                          { "url": "/media/s1.png", "contentType": "image/png", "width": 960, "height": 360 },
                          { "url": "/media/s2.png", "contentType": "image/png", "width": 960, "height": 360 }
                        ],
                        "previewVideo": {
                          "url": "/media/norm.mp4",
                          "contentType": "video/mp4",
                          "posterUrl": "/media/norm_poster.jpg",
                          "width": 960,
                          "height": 360,
                          "durationMs": 6200,
                          "fileSizeBytes": 980000
                        }
                      }
                    }
                    """);
                }
                else
                {
                    WriteJson(resp, 404, """{"ok":false,"error":"Not found"}""");
                }
            }
        });

        try
        {
            // 1) Catalog read with ?includeMedia=true + unsafe media URL filtering + badge helpers
            var cat = ThemeStoreClient.FetchCatalogAsync(baseUrl, null, null).GetAwaiter().GetResult();
            if (!sawIncludeMediaOnList)
                throw new InvalidOperationException("FetchCatalogAsync did not send ?includeMedia=true.");
            var rich = cat.Themes.First(t => t.Id == "media-rich");
            if (rich.ScreenshotCount != 2
                || !rich.HasScreenshots
                || rich.ExtraPhotosBadgeLabel != "+2 Photos"
                || !rich.HasPreviewVideo
                || rich.VideoBadgeLabel != "\u25B6 Video"
                || rich.Screenshots![0].Url != baseUrl + "media/shot1.png"
                || rich.PreviewVideo!.Url != baseUrl + "media/demo.mp4"
                || rich.PreviewVideo.PosterUrl != baseUrl + "media/demo_poster.jpg"
                || rich.PreviewVideo.DurationMs != 6200)
            {
                throw new InvalidOperationException("v1.4 catalog media parsing or URL resolution failed.");
            }
            var unsafeListing = cat.Themes.First(t => t.Id == "unsafe-vid");
            if (unsafeListing.HasPreviewVideo || unsafeListing.PreviewVideo != null)
                throw new InvalidOperationException("Insecure non-HTTPS previewVideo URL was not stripped.");

            // 2) Single-theme detail endpoint (both root JSON and wrapped { theme } envelope)
            detailWrappedMode = false;
            var detDirect = ThemeStoreClient.FetchThemeDetailAsync(baseUrl, "media-rich").GetAwaiter().GetResult();
            if (!sawIncludeMediaOnDetail || detDirect.ScreenshotCount != 1 || detDirect.PreviewVideo?.Url != baseUrl + "media/demo.mp4")
                throw new InvalidOperationException("FetchThemeDetailAsync (direct JSON) failed.");

            detailWrappedMode = true;
            var detWrapped = ThemeStoreClient.FetchThemeDetailAsync(baseUrl, "media-rich").GetAwaiter().GetResult();
            if (detWrapped.ScreenshotCount != 1 || detWrapped.PreviewVideo?.PosterUrl != baseUrl + "media/demo_poster.jpg")
                throw new InvalidOperationException("FetchThemeDetailAsync (wrapped JSON) failed.");

            // 3) DownloadVideoAsync + maxBytes guard
            byte[] downloadedVid = ThemeStoreClient.DownloadVideoAsync(baseUrl + "media/demo.mp4").GetAwaiter().GetResult();
            if (downloadedVid.Length != fastMp4.Length)
                throw new InvalidOperationException("DownloadVideoAsync returned mismatched byte length.");
            bool vidCapTriggered = false;
            try { ThemeStoreClient.DownloadVideoAsync(baseUrl + "media/demo.mp4", maxBytes: 256).GetAwaiter().GetResult(); }
            catch (InvalidOperationException) { vidCapTriggered = true; }
            if (!vidCapTriggered)
                throw new InvalidOperationException("DownloadVideoAsync failed to enforce maxBytes cap.");

            // 4) Multipart Upload with 2 screenshots + previewVideo + previewVideoPoster + keepExistingMedia: true
            var shot1 = StoreMediaHelper.PrepareScreenshotFromBytes(validCanvasPng, "shot_1.png");
            var shot2 = StoreMediaHelper.PrepareScreenshotFromBytes(validCanvasPng, "shot_2.png");
            var vidInfo = StoreMediaHelper.InspectPreviewVideoBytes(fastMp4, "demo.mp4");
            var uploadVid = StoreMediaHelper.CreateUploadVideo(fastMp4, vidInfo);
            uploadVid.PosterBytes = validJpegBytes;
            uploadVid.PosterFileName = "poster.jpg";
            uploadVid.PosterContentType = "image/jpeg";

            var mediaPayload = new StoreUploadMediaPayload
            {
                KeepExistingMedia = true,
                PreviewVideo = uploadVid,
                Screenshots = { shot1, shot2 }
            };

            var upResp = ThemeStoreClient.UploadThemeAsync(
                baseUrl, builtZipPath, validCanvasPng, builtManifest, "tok_test", mediaPayload).GetAwaiter().GetResult();

            if (!upResp.Ok
                || capturedScreenshotParts != 2
                || !capturedVideoPart
                || !capturedPosterPart
                || capturedKeepExistingMedia != true
                || upResp.Theme?.PreviewVideo?.Url != baseUrl + "media/norm.mp4"
                || upResp.Theme?.Screenshots?.Count != 2)
            {
                throw new InvalidOperationException(
                    $"Multipart v1.4 upload verification failed: shots={capturedScreenshotParts}, vid={capturedVideoPart}, poster={capturedPosterPart}, keep={capturedKeepExistingMedia}");
            }

            // CRITICAL: manifest.json inside ZIP must NEVER contain keepExistingMedia!
            using (var zip = ZipFile.OpenRead(builtZipPath))
            {
                var manifestEntry = zip.GetEntry("manifest.json")
                    ?? throw new InvalidOperationException("Built ZIP missing manifest.json.");
                using var sr = new StreamReader(manifestEntry.Open(), Encoding.UTF8);
                string manifestText = sr.ReadToEnd();
                if (manifestText.Contains("keepExistingMedia", StringComparison.OrdinalIgnoreCase))
                    throw new InvalidOperationException("keepExistingMedia leaked into manifest.json inside theme ZIP!");
            }

            // Verify omitting keepExistingMedia sends no keepExistingMedia=true
            ThemeStoreClient.UploadThemeAsync(
                baseUrl, builtZipPath, validCanvasPng, builtManifest, "tok_test", media: null).GetAwaiter().GetResult();
            if (capturedKeepExistingMedia == true || capturedScreenshotParts != 0 || capturedVideoPart)
                throw new InvalidOperationException("Upload without media unexpectedly sent media parts or keepExistingMedia=true.");

            // Verify >5 screenshots is blocked client-side before sending
            var tooManyShots = new StoreUploadMediaPayload();
            for (int i = 0; i < 6; i++) tooManyShots.Screenshots.Add(shot1);
            bool sixShotsBlocked = false;
            try
            {
                ThemeStoreClient.UploadThemeAsync(
                    baseUrl, builtZipPath, validCanvasPng, builtManifest, "tok_test", tooManyShots).GetAwaiter().GetResult();
            }
            catch (ThemeStoreApiException ex6) when (ex6.StatusCode == HttpStatusCode.BadRequest)
            {
                sixShotsBlocked = true;
            }
            if (!sixShotsBlocked)
                throw new InvalidOperationException("UploadThemeAsync failed to block >5 screenshots.");
        }
        finally
        {
            try { listener.Stop(); } catch { }
            try { serverTask.Wait(2000); } catch { }
        }
    }

    /// <summary>
    /// Non-fatal read-only live production smoke test against https://market.ioniqthemes.com/api/v1/themes?includeMedia=true.
    /// Returns a compact status string; throws only if live JSON is malformed or violates HTTPS safety.
    /// </summary>
    public static string TryRunLiveProductionReadSmokeTest()
    {
        try
        {
            using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(8));
            var cat = ThemeStoreClient.FetchCatalogAsync(ThemeStoreClient.DefaultBaseUrl, null, null, null, cts.Token)
                .GetAwaiter().GetResult();
            if (cat.Themes.Count == 0)
                return "liveStore=EMPTY(0 themes)";

            foreach (var t in cat.Themes)
            {
                if (!string.IsNullOrWhiteSpace(t.ThumbnailUrl) && !t.ThumbnailUrl.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                    throw new InvalidOperationException("Live theme thumbnail URL is not HTTPS: " + t.ThumbnailUrl);
                if (t.Screenshots != null && t.Screenshots.Any(s => !s.Url.StartsWith("https://", StringComparison.OrdinalIgnoreCase)))
                    throw new InvalidOperationException("Live screenshot URL is not HTTPS.");
                if (t.PreviewVideo != null && !t.PreviewVideo.Url.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                    throw new InvalidOperationException("Live previewVideo URL is not HTTPS.");
            }

            var first = cat.Themes[0];
            var detail = ThemeStoreClient.FetchThemeDetailAsync(ThemeStoreClient.DefaultBaseUrl, first.Id, null, cts.Token)
                .GetAwaiter().GetResult();
            if (!string.Equals(detail.Id, first.Id, StringComparison.OrdinalIgnoreCase))
                throw new InvalidOperationException($"Live detail ID mismatch: expected '{first.Id}', got '{detail.Id}'.");

            int withMedia = cat.Themes.Count(t => t.HasExtraMedia);
            return $"liveStore=OK(themes={cat.Themes.Count},cats={cat.Categories.Count},withMedia={withMedia},detail={detail.Id})";
        }
        catch (Exception ex) when (ex is System.Net.Http.HttpRequestException or TaskCanceledException or OperationCanceledException)
        {
            return $"liveStore=OFFLINE({ex.GetType().Name})";
        }
    }

    // --- Synthetic binary builders for deterministic unit tests ---

    private static byte[] BuildFakePngHeader(int width, int height)
    {
        using var ms = new MemoryStream();
        ms.Write(new byte[] { 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A });
        WriteU32BE(ms, 13);
        ms.Write(Encoding.ASCII.GetBytes("IHDR"));
        WriteU32BE(ms, (uint)width);
        WriteU32BE(ms, (uint)height);
        ms.Write(new byte[] { 8, 6, 0, 0, 0, 0, 0, 0, 0 });
        return ms.ToArray();
    }

    public static byte[] BuildSyntheticGif(int width, int height, int frameCount, int delayCs)
    {
        using var ms = new MemoryStream();
        ms.Write(Encoding.ASCII.GetBytes("GIF89a"));
        WriteU16LE(ms, (ushort)width);
        WriteU16LE(ms, (ushort)height);
        ms.WriteByte(0x80); // Global color table flag, 2 colors (6 bytes)
        ms.WriteByte(0x00); // bg index
        ms.WriteByte(0x00); // pixel aspect
        ms.Write(new byte[] { 0, 0, 0, 255, 255, 255 }); // 2-entry GCT

        for (int i = 0; i < frameCount; i++)
        {
            // Graphic Control Extension (0x21 0xF9)
            ms.WriteByte(0x21);
            ms.WriteByte(0xF9);
            ms.WriteByte(0x04);
            ms.WriteByte(0x00);
            WriteU16LE(ms, (ushort)delayCs);
            ms.WriteByte(0x00);
            ms.WriteByte(0x00);

            // Image Descriptor (0x2C)
            ms.WriteByte(0x2C);
            WriteU16LE(ms, 0);
            WriteU16LE(ms, 0);
            WriteU16LE(ms, 1);
            WriteU16LE(ms, 1);
            ms.WriteByte(0x00); // no LCT
            ms.WriteByte(0x02); // LZW min code size
            ms.WriteByte(0x02); // 2 bytes data sub-block
            ms.WriteByte(0x4C);
            ms.WriteByte(0x01);
            ms.WriteByte(0x00); // terminator
        }

        ms.WriteByte(0x3B); // GIF trailer
        return ms.ToArray();
    }

    public static byte[] BuildSyntheticMp4(
        string majorBrand,
        string? videoCodecFourCC,
        int width,
        int height,
        int durationMs,
        bool includeAudio,
        int padMdatBytes = 0,
        bool moovAtEnd = false)
    {
        static byte[] Box(string type, byte[] payload)
        {
            using var b = new MemoryStream();
            WriteU32BE(b, (uint)(8 + payload.Length));
            b.Write(Encoding.ASCII.GetBytes(type));
            b.Write(payload);
            return b.ToArray();
        }

        static byte[] Concat(params byte[][] parts)
        {
            using var b = new MemoryStream();
            foreach (var p in parts) b.Write(p);
            return b.ToArray();
        }

        // ftyp
        byte[] ftypPayload = Concat(
            Encoding.ASCII.GetBytes(majorBrand.PadRight(4)[..4]),
            new byte[] { 0, 0, 2, 0 },
            Encoding.ASCII.GetBytes("isom"),
            Encoding.ASCII.GetBytes("mp41"));
        byte[] ftyp = Box("ftyp", ftypPayload);

        // mvhd (v0, timescale = 1000)
        using var mvhdMs = new MemoryStream();
        mvhdMs.Write(new byte[12]); // ver(1)+flags(3)+create(4)+mod(4)
        WriteU32BE(mvhdMs, 1000);
        WriteU32BE(mvhdMs, (uint)Math.Max(0, durationMs));
        mvhdMs.Write(new byte[80]);
        byte[] mvhd = Box("mvhd", mvhdMs.ToArray());

        var moovChildren = new List<byte[]> { mvhd };

        if (!string.IsNullOrEmpty(videoCodecFourCC))
        {
            // tkhd v0
            using var tkhdMs = new MemoryStream();
            tkhdMs.Write(new byte[76]);
            WriteU32BE(tkhdMs, (uint)width << 16);
            WriteU32BE(tkhdMs, (uint)height << 16);
            byte[] tkhd = Box("tkhd", tkhdMs.ToArray());

            // mdhd v0
            using var mdhdMs = new MemoryStream();
            mdhdMs.Write(new byte[12]);
            WriteU32BE(mdhdMs, 1000);
            WriteU32BE(mdhdMs, (uint)Math.Max(0, durationMs));
            mdhdMs.Write(new byte[4]);
            byte[] mdhd = Box("mdhd", mdhdMs.ToArray());

            // hdlr ("vide")
            byte[] hdlr = Box("hdlr", Concat(new byte[8], Encoding.ASCII.GetBytes("vide"), new byte[12]));

            // stsd with VisualSampleEntry
            using var sampleMs = new MemoryStream();
            WriteU32BE(sampleMs, 86);
            sampleMs.Write(Encoding.ASCII.GetBytes(videoCodecFourCC.PadRight(4)[..4]));
            sampleMs.Write(new byte[24]); // 6 reserved + 2 data_ref_idx + 16 pre_defined/reserved
            WriteU16BE(sampleMs, (ushort)width);
            WriteU16BE(sampleMs, (ushort)height);
            sampleMs.Write(new byte[50]); // remainder of VisualSampleEntry

            using var stsdMs = new MemoryStream();
            stsdMs.Write(new byte[4]); // ver+flags
            WriteU32BE(stsdMs, 1); // entry_count
            stsdMs.Write(sampleMs.ToArray());
            byte[] stsd = Box("stsd", stsdMs.ToArray());

            byte[] stbl = Box("stbl", stsd);
            byte[] minf = Box("minf", stbl);
            byte[] mdia = Box("mdia", Concat(mdhd, hdlr, minf));
            moovChildren.Add(Box("trak", Concat(tkhd, mdia)));
        }

        if (includeAudio)
        {
            byte[] hdlrAud = Box("hdlr", Concat(new byte[8], Encoding.ASCII.GetBytes("soun"), new byte[12]));
            byte[] mdiaAud = Box("mdia", hdlrAud);
            moovChildren.Add(Box("trak", mdiaAud));
        }

        byte[] moov = Box("moov", Concat(moovChildren.ToArray()));
        byte[] mdat = padMdatBytes > 0 ? Box("mdat", new byte[padMdatBytes]) : Array.Empty<byte>();
        return moovAtEnd ? Concat(ftyp, mdat, moov) : Concat(ftyp, moov, mdat);
    }

    private static void WriteU16BE(Stream s, ushort v)
    {
        s.WriteByte((byte)(v >> 8));
        s.WriteByte((byte)(v & 0xFF));
    }

    private static void WriteU16LE(Stream s, ushort v)
    {
        s.WriteByte((byte)(v & 0xFF));
        s.WriteByte((byte)(v >> 8));
    }

    private static void WriteU32BE(Stream s, uint v)
    {
        s.WriteByte((byte)(v >> 24));
        s.WriteByte((byte)((v >> 16) & 0xFF));
        s.WriteByte((byte)((v >> 8) & 0xFF));
        s.WriteByte((byte)(v & 0xFF));
    }
}
