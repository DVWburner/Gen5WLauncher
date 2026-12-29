using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Gen5WStudio.Models;
using Gen5WStudio.Services;

namespace Gen5WStudio;

public sealed class ThemeDetailDialog : Window
{
    private readonly StoreThemeListing listing;
    private readonly byte[]? cachedThumbnailBytes;
    private readonly Dictionary<string, byte[]> imageCache = new(StringComparer.OrdinalIgnoreCase);
    private readonly List<(string Key, Button TabButton)> galleryTabs = new();
    private readonly CancellationTokenSource lifetimeCts = new();

    private readonly Image previewImg = new() { Stretch = Stretch.Uniform };
    private readonly TextBlock placeholder = new()
    {
        Foreground = UiHelpers.TextMuted,
        HorizontalAlignment = HorizontalAlignment.Center,
        VerticalAlignment = VerticalAlignment.Center
    };
    private readonly TextBlock previewHintText = new() { Text = "Cover Preview", Foreground = UiHelpers.TextMuted, FontSize = 11 };
    private readonly TextBlock previewDimText = new() { Foreground = UiHelpers.TextMuted, FontSize = 11 };
    private readonly Border videoActionBar;
    private readonly Button openDemoVideoBtn;
    private readonly TextBlock videoStatusText = new() { Foreground = new SolidColorBrush(Color.Parse("#FFC7D2FE")), FontSize = 11.5, VerticalAlignment = VerticalAlignment.Center };

    private string activeStageKey = "cover";
    private string? cachedTempVideoPath;
    private bool coverLoaded;

    public bool InstalledFromDetail { get; private set; }
    public bool DeletedFromDetail { get; private set; }

    public ThemeDetailDialog(
        StoreThemeListing listing,
        byte[]? cachedThumbnailBytes,
        Func<StoreThemeListing, Button, Task<bool>> onInstallAsync,
        Func<StoreThemeListing, Button, Task> onSaveZipAsync,
        Func<StoreThemeListing, Button, Task<bool>>? onDeleteAsync = null)
    {
        this.listing = listing;
        this.cachedThumbnailBytes = cachedThumbnailBytes;

        if (cachedThumbnailBytes is { Length: > 0 } && !string.IsNullOrWhiteSpace(listing.ThumbnailUrl))
            imageCache[listing.ThumbnailUrl] = cachedThumbnailBytes;

        string displayName = string.IsNullOrWhiteSpace(listing.Name) ? listing.Id : listing.Name;
        Title = $"{displayName} \u2014 Theme Preview";
        Width = 880;
        Height = 700;
        MinWidth = 760;
        MinHeight = 580;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;

        placeholder.Text = string.IsNullOrWhiteSpace(listing.ThumbnailUrl) ? "No preview screenshot provided." : "Loading preview...";

        openDemoVideoBtn = UiHelpers.StyledButton("\u25B6 Open Demo Video", "#FF4338CA", "#FF818CF8",
            "Download and open the server-optimized MP4 demo video in your default video player");
        openDemoVideoBtn.Click += async (_, _) => await OnOpenDemoVideoClickAsync();

        var videoBarDock = new DockPanel();
        DockPanel.SetDock(openDemoVideoBtn, Dock.Left);
        openDemoVideoBtn.Margin = new Thickness(0, 0, 10, 0);
        videoBarDock.Children.Add(openDemoVideoBtn);
        videoBarDock.Children.Add(videoStatusText);
        videoActionBar = new Border
        {
            Background = new SolidColorBrush(Color.Parse("#FF0F172A")),
            BorderBrush = new SolidColorBrush(Color.Parse("#FF312E81")),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(6),
            Padding = new Thickness(8, 5),
            Margin = new Thickness(0, 8, 0, 0),
            IsVisible = false,
            Child = videoBarDock
        };

        var captionRow = new DockPanel { Margin = new Thickness(2, 6, 2, 0) };
        DockPanel.SetDock(previewDimText, Dock.Right);
        captionRow.Children.Add(previewDimText);
        captionRow.Children.Add(previewHintText);

        var galleryStripHost = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6 };
        var galleryStripBorder = new Border
        {
            Background = new SolidColorBrush(Color.Parse("#FF0F172A")),
            BorderBrush = UiHelpers.BorderSubtle,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(6),
            Padding = new Thickness(6),
            Margin = new Thickness(0, 8, 0, 0),
            IsVisible = listing.HasExtraMedia,
            Child = new ScrollViewer
            {
                HorizontalScrollBarVisibility = Avalonia.Controls.Primitives.ScrollBarVisibility.Auto,
                VerticalScrollBarVisibility = Avalonia.Controls.Primitives.ScrollBarVisibility.Disabled,
                Content = galleryStripHost
            }
        };

        if (listing.HasExtraMedia)
        {
            AddGalleryTab(galleryStripHost, "cover", "Cover", false, () => _ = SelectCoverStageAsync());
            if (listing.Screenshots != null)
            {
                int idx = 0;
                foreach (var shot in listing.Screenshots)
                {
                    if (string.IsNullOrWhiteSpace(shot?.Url)) continue;
                    idx++;
                    int shotNum = idx;
                    var captured = shot;
                    string key = $"shot_{shotNum}";
                    AddGalleryTab(galleryStripHost, key, $"Shot {shotNum}", false, () => _ = SelectScreenshotStageAsync(key, shotNum, captured));
                }
            }
            if (listing.HasPreviewVideo && listing.PreviewVideo != null)
            {
                var vid = listing.PreviewVideo;
                string label = !string.IsNullOrWhiteSpace(vid.FriendlyDurationLabel)
                    ? $"\u25B6 Demo Video ({vid.FriendlyDurationLabel})"
                    : "\u25B6 Demo Video";
                AddGalleryTab(galleryStripHost, "video", label, true, () => _ = SelectVideoStageAsync(vid));
            }
            HighlightActiveTab("cover");
        }

        if (cachedThumbnailBytes is { Length: > 0 })
            DisplayStageImage(cachedThumbnailBytes, "Cover Preview");

        var stageCard = new Border
        {
            Background = new SolidColorBrush(Color.Parse("#FF060B12")),
            BorderBrush = UiHelpers.BorderSubtle,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(8),
            Padding = new Thickness(10),
            Child = new StackPanel
            {
                Children =
                {
                    new Grid { Height = 290, ClipToBounds = true, Children = { previewImg, placeholder } },
                    videoActionBar,
                    captionRow,
                    galleryStripBorder
                }
            }
        };

        var installBtn = UiHelpers.StyledButton("Install & Open in Studio", "#FF065F46", "#FF10B981");
        installBtn.Click += async (_, _) =>
        {
            if (await onInstallAsync(listing, installBtn)) { InstalledFromDetail = true; Close(); }
        };

        var saveZipBtn = UiHelpers.StyledButton("Save .zip...", "#FF1E3A8A", "#FF3B82F6");
        saveZipBtn.Click += async (_, _) => await onSaveZipAsync(listing, saveZipBtn);

        var closeBtn = UiHelpers.StyledButton("Close");
        closeBtn.Click += (_, _) => Close();

        var actions = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Spacing = 8 };
        if (onDeleteAsync != null && listing.IsOwnedByCurrentUser)
        {
            var delBtn = UiHelpers.StyledButton("Delete from Store", "#FF5F1D1D", "#FFEF4444");
            delBtn.Click += async (_, _) =>
            {
                if (await onDeleteAsync(listing, delBtn)) { DeletedFromDetail = true; Close(); }
            };
            actions.Children.Add(delBtn);
        }
        actions.Children.Add(saveZipBtn);
        actions.Children.Add(installBtn);
        actions.Children.Add(closeBtn);

        string tags = (listing.Tags is { Count: > 0 }) ? (" \u2022 Tags: " + string.Join(", ", listing.Tags)) : "";
        var bodyStack = new StackPanel
        {
            Spacing = 10,
            Children =
            {
                new TextBlock { Text = displayName, FontSize = 18, FontWeight = FontWeight.Bold, Foreground = UiHelpers.TextPrimary },
                new TextBlock { Text = $"by {listing.Author} \u2022 {listing.Category} \u2022 v{listing.Version} (rev {Math.Max(1, listing.Revision)}) \u2022 {listing.FriendlySizeLabel}", Foreground = UiHelpers.TextMuted, FontSize = 12 },
                stageCard,
                new TextBlock { Text = string.IsNullOrWhiteSpace(listing.Description) ? "No description provided." : listing.Description, TextWrapping = TextWrapping.Wrap, Foreground = UiHelpers.TextPrimary },
                new TextBlock { Text = $"Compatibility: {listing.FriendlyCompatLabel} \u2022 Format v{Math.Max(1, listing.FormatVersion)}{tags}", Foreground = UiHelpers.TextMuted, FontSize = 11.5, TextWrapping = TextWrapping.Wrap }
            }
        };

        var root = new Grid { Margin = new Thickness(18), RowDefinitions = new RowDefinitions("*,Auto") };
        root.Children.Add(new ScrollViewer { Content = bodyStack });
        actions.Margin = new Thickness(0, 10, 0, 0);
        Grid.SetRow(actions, 1);
        root.Children.Add(actions);
        Content = root;

        Opened += async (_, _) => await EnsureCoverLoadedAsync();
        Closed += (_, _) =>
        {
            try { lifetimeCts.Cancel(); } catch { }
            try { lifetimeCts.Dispose(); } catch { }
        };
    }

    private void AddGalleryTab(StackPanel host, string key, string label, bool isVideo, Action onClick)
    {
        var btn = UiHelpers.StyledButton(
            label,
            isVideo ? "#FF1E1B4B" : "#FF1E293B",
            isVideo ? "#FF6366F1" : "#FF334155");
        btn.FontSize = 11.5;
        btn.Click += (_, _) => onClick();
        galleryTabs.Add((key, btn));
        host.Children.Add(btn);
    }

    private void HighlightActiveTab(string key)
    {
        foreach (var (tabKey, btn) in galleryTabs)
        {
            bool active = string.Equals(tabKey, key, StringComparison.Ordinal);
            bool isVideo = tabKey == "video";
            btn.Background = new SolidColorBrush(Color.Parse(active
                ? (isVideo ? "#FF4338CA" : "#FF0E4A6F")
                : (isVideo ? "#FF1E1B4B" : "#FF1E293B")));
            btn.BorderBrush = new SolidColorBrush(Color.Parse(active
                ? (isVideo ? "#FFA5B4FC" : "#FF38BDF8")
                : (isVideo ? "#FF6366F1" : "#FF334155")));
        }
    }

    private void DisplayStageImage(byte[] bytes, string hint)
    {
        try
        {
            using var ms = new MemoryStream(bytes);
            var bmp = new Bitmap(ms);
            previewImg.Source = bmp;
            placeholder.IsVisible = false;
            previewHintText.Text = hint;
            previewDimText.Text = $"{bmp.PixelSize.Width} × {bmp.PixelSize.Height} px";
            if (activeStageKey == "cover") coverLoaded = true;
        }
        catch
        {
            placeholder.Text = "Could not decode preview image.";
            placeholder.IsVisible = true;
        }
    }

    private async Task EnsureCoverLoadedAsync()
    {
        if (coverLoaded || string.IsNullOrWhiteSpace(listing.ThumbnailUrl)) return;
        try
        {
            byte[] bytes = await ThemeStoreClient.DownloadThumbnailAsync(listing.ThumbnailUrl, lifetimeCts.Token);
            imageCache[listing.ThumbnailUrl] = bytes;
            if (activeStageKey == "cover")
                DisplayStageImage(bytes, "Cover Preview");
        }
        catch (OperationCanceledException) { }
        catch
        {
            if (activeStageKey == "cover")
                placeholder.Text = "Could not load thumbnail.";
        }
    }

    private async Task SelectCoverStageAsync()
    {
        activeStageKey = "cover";
        HighlightActiveTab("cover");
        videoActionBar.IsVisible = false;

        if (!string.IsNullOrWhiteSpace(listing.ThumbnailUrl) && imageCache.TryGetValue(listing.ThumbnailUrl, out var cached))
        {
            DisplayStageImage(cached, "Cover Preview");
            return;
        }
        if (cachedThumbnailBytes is { Length: > 0 })
        {
            DisplayStageImage(cachedThumbnailBytes, "Cover Preview");
            return;
        }
        await EnsureCoverLoadedAsync();
    }

    private async Task SelectScreenshotStageAsync(string key, int shotNum, StoreScreenshotItem shot)
    {
        activeStageKey = key;
        HighlightActiveTab(key);
        videoActionBar.IsVisible = false;

        string caption = $"Screenshot {shotNum}";
        if (imageCache.TryGetValue(shot.Url, out var cached))
        {
            DisplayStageImage(cached, caption);
            return;
        }

        previewImg.Source = null;
        placeholder.Text = $"Loading screenshot {shotNum}...";
        placeholder.IsVisible = true;
        previewHintText.Text = caption;
        previewDimText.Text = shot.Width > 0 && shot.Height > 0 ? $"{shot.Width} × {shot.Height} px" : "";

        try
        {
            byte[] bytes = await ThemeStoreClient.DownloadThumbnailAsync(shot.Url, lifetimeCts.Token);
            imageCache[shot.Url] = bytes;
            if (activeStageKey == key)
                DisplayStageImage(bytes, caption);
        }
        catch (OperationCanceledException) { }
        catch
        {
            if (activeStageKey == key)
                placeholder.Text = $"Could not load screenshot {shotNum}.";
        }
    }

    private async Task SelectVideoStageAsync(StorePreviewVideoInfo video)
    {
        activeStageKey = "video";
        HighlightActiveTab("video");
        videoActionBar.IsVisible = true;
        previewHintText.Text = "Demo Video Preview";
        previewDimText.Text = video.FriendlySummaryLabel;
        string meta = string.IsNullOrWhiteSpace(video.FriendlySummaryLabel) ? "MP4 Demo Video" : video.FriendlySummaryLabel;
        videoStatusText.Text = $"{meta} · Click 'Open Demo Video' to play in default player";

        if (!string.IsNullOrWhiteSpace(video.PosterUrl))
        {
            if (imageCache.TryGetValue(video.PosterUrl, out var cachedPoster))
            {
                DisplayStageImage(cachedPoster, "Demo Video Poster");
                return;
            }
            if (cachedThumbnailBytes is { Length: > 0 })
                DisplayStageImage(cachedThumbnailBytes, "Demo Video Preview");
            try
            {
                byte[] posterBytes = await ThemeStoreClient.DownloadThumbnailAsync(video.PosterUrl, lifetimeCts.Token);
                imageCache[video.PosterUrl] = posterBytes;
                if (activeStageKey == "video")
                    DisplayStageImage(posterBytes, "Demo Video Poster");
                return;
            }
            catch { }
        }

        if (cachedThumbnailBytes is { Length: > 0 })
            DisplayStageImage(cachedThumbnailBytes, "Demo Video Preview");
    }

    private async Task OnOpenDemoVideoClickAsync()
    {
        var video = listing.PreviewVideo;
        if (video == null || string.IsNullOrWhiteSpace(video.Url)) return;

        openDemoVideoBtn.IsEnabled = false;
        try
        {
            if (string.IsNullOrWhiteSpace(cachedTempVideoPath) || !File.Exists(cachedTempVideoPath))
            {
                videoStatusText.Text = $"Downloading demo video ({(string.IsNullOrWhiteSpace(video.FriendlySizeLabel) ? "MP4" : video.FriendlySizeLabel)})...";
                byte[] mp4Bytes = await ThemeStoreClient.DownloadVideoAsync(video.Url, ct: lifetimeCts.Token);

                string cacheDir = Path.Combine(Path.GetTempPath(), "Gen5WStudioDemoCache");
                Directory.CreateDirectory(cacheDir);
                PruneOldDemoCacheFiles(cacheDir);

                string safeId = PackWorkspaceService.SanitizeId(string.IsNullOrWhiteSpace(listing.Id) ? "theme" : listing.Id);
                string localPath = Path.Combine(cacheDir, $"gen5w_demo_{safeId}_{Guid.NewGuid():N}.mp4");
                await File.WriteAllBytesAsync(localPath, mp4Bytes, lifetimeCts.Token);
                cachedTempVideoPath = localPath;
            }

            LaunchExternalMediaPlayer(cachedTempVideoPath);
            string meta = string.IsNullOrWhiteSpace(video.FriendlySummaryLabel) ? "MP4" : video.FriendlySummaryLabel;
            videoStatusText.Text = $"{meta} · Opened in default video player";
        }
        catch (OperationCanceledException) { }
        catch (Exception ex)
        {
            videoStatusText.Text = "Could not open demo video: " + ex.Message;
            await UiHelpers.ShowMessageAsync(this, "Could not download or open demo video:\n\n" + ex.Message, "Demo Video Error");
        }
        finally
        {
            openDemoVideoBtn.IsEnabled = true;
        }
    }

    private static void LaunchExternalMediaPlayer(string filePath)
    {
        if (OperatingSystem.IsMacOS())
        {
            var psi = new ProcessStartInfo("open") { UseShellExecute = false };
            psi.ArgumentList.Add(filePath);
            Process.Start(psi);
        }
        else if (OperatingSystem.IsWindows())
        {
            Process.Start(new ProcessStartInfo(filePath) { UseShellExecute = true });
        }
        else
        {
            var psi = new ProcessStartInfo("xdg-open") { UseShellExecute = false };
            psi.ArgumentList.Add(filePath);
            Process.Start(psi);
        }
    }

    private static void PruneOldDemoCacheFiles(string cacheDir)
    {
        try
        {
            var cutoff = DateTime.UtcNow.AddHours(-2);
            foreach (string f in Directory.GetFiles(cacheDir, "gen5w_demo_*.mp4"))
            {
                if (File.GetLastWriteTimeUtc(f) < cutoff)
                {
                    try { File.Delete(f); } catch { }
                }
            }
        }
        catch { }
    }
}
