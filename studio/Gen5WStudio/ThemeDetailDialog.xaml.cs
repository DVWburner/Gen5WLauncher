using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using Gen5WStudio.Models;
using Gen5WStudio.Services;

namespace Gen5WStudio;

public partial class ThemeDetailDialog : Window
{
    private readonly StoreThemeListing _listing;
    private readonly byte[]? _cachedThumbnailBytes;
    private readonly Func<StoreThemeListing, Button, Task<bool>> _onInstallAsync;
    private readonly Func<StoreThemeListing, Button, Task> _onSaveZipAsync;
    private readonly Func<StoreThemeListing, Button, Task<bool>>? _onDeleteAsync;
    private readonly Dictionary<string, byte[]> _imageCache = new(StringComparer.OrdinalIgnoreCase);
    private readonly List<(string Key, Button TabButton)> _galleryTabs = new();
    private readonly CancellationTokenSource _lifetimeCts = new();

    private string _activeStageKey = "cover";
    private string? _downloadedTempVideoPath;
    private bool _videoDownloading;
    private bool _videoPlaying;
    private bool _coverLoaded;

    public bool InstalledFromDetail { get; private set; }
    public bool DeletedFromDetail { get; private set; }

    public ThemeDetailDialog(
        StoreThemeListing listing,
        byte[]? cachedThumbnailBytes,
        Func<StoreThemeListing, Button, Task<bool>> onInstallAsync,
        Func<StoreThemeListing, Button, Task> onSaveZipAsync,
        Func<StoreThemeListing, Button, Task<bool>>? onDeleteAsync = null)
    {
        InitializeComponent();

        _listing = listing;
        _cachedThumbnailBytes = cachedThumbnailBytes;
        _onInstallAsync = onInstallAsync;
        _onSaveZipAsync = onSaveZipAsync;
        _onDeleteAsync = onDeleteAsync;

        if (_cachedThumbnailBytes is { Length: > 0 } && !string.IsNullOrWhiteSpace(_listing.ThumbnailUrl))
            _imageCache[_listing.ThumbnailUrl] = _cachedThumbnailBytes;

        BindDetails();
        BuildGalleryStrip();

        if (_cachedThumbnailBytes != null && _cachedThumbnailBytes.Length > 0)
            DisplayStageImage(_cachedThumbnailBytes, "Cover Preview");
        else if (string.IsNullOrWhiteSpace(_listing.ThumbnailUrl))
            PreviewPlaceholderText.Text = "No preview screenshot provided for this theme.";

        Loaded += async (_, _) => await EnsureCoverLoadedAsync();
        Closed += (_, _) => CleanupVideoResources();
    }

    private void BindDetails()
    {
        string displayName = string.IsNullOrWhiteSpace(_listing.Name) ? _listing.Id : _listing.Name;
        string category = string.IsNullOrWhiteSpace(_listing.Category) ? "Other" : _listing.Category.Trim();
        string author = string.IsNullOrWhiteSpace(_listing.Author) ? "Unknown" : _listing.Author.Trim();
        int rev = Math.Max(1, _listing.Revision);

        Title = $"{displayName} — Theme Preview";
        TitleText.Text = displayName;
        SubtitleAuthorText.Text = $"by {author}";
        CategoryBadgeText.Text = category;
        VersionBadgeText.Text = $"v{_listing.Version} · rev {rev}";
        OwnerBadgeBorder.Visibility = _listing.IsOwnedByCurrentUser ? Visibility.Visible : Visibility.Collapsed;

        CategoryDetailText.Text = category;
        AuthorDetailText.Text = author;
        IdDetailText.Text = string.IsNullOrWhiteSpace(_listing.Id) ? "—" : _listing.Id;
        VersionDetailText.Text = $"v{_listing.Version} (revision {rev})";
        CompatDetailText.Text = $"{_listing.FriendlyCompatLabel} (Format v{Math.Max(1, _listing.FormatVersion)})";
        SystemBarDetailText.Text = _listing.ShowSystemBar switch
        {
            true => "90px System Bar",
            false => "Fullscreen (No Bar)",
            null => "Not specified"
        };

        string updated = FormatFullTimestamp(_listing.UpdatedAt);
        string created = FormatFullTimestamp(_listing.CreatedAt);
        DatesDetailText.Text = !string.IsNullOrEmpty(created) && created != updated
            ? $"Updated: {updated}\nCreated: {created}"
            : (!string.IsNullOrEmpty(updated) ? updated : _listing.FriendlyDateLabel);

        string sizeLabel = string.IsNullOrWhiteSpace(_listing.FriendlySizeLabel) ? "Unknown size" : _listing.FriendlySizeLabel;
        string dlLabel = _listing.Downloads.HasValue ? $"{_listing.Downloads.Value} download(s)" : "Downloads N/A";
        SizeDownloadsDetailText.Text = $"{sizeLabel} · {dlLabel}";

        if (!string.IsNullOrWhiteSpace(_listing.Sha256))
        {
            string sha = _listing.Sha256.Trim();
            Sha256DetailText.Text = sha.Length > 18 ? sha[..18] + "…" : sha;
            Sha256DetailText.ToolTip = sha;
        }
        else
        {
            Sha256DetailText.Text = "Not provided";
        }

        if (_listing.Tags != null && _listing.Tags.Count > 0)
        {
            TagsHost.Children.Clear();
            foreach (var tag in _listing.Tags)
            {
                if (string.IsNullOrWhiteSpace(tag)) continue;
                var chip = new Border
                {
                    Background = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF1E293B")),
                    BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF334155")),
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(4),
                    Padding = new Thickness(8, 3, 8, 3),
                    Margin = new Thickness(0, 0, 6, 6)
                };
                chip.Child = new TextBlock
                {
                    Text = "#" + tag.Trim(),
                    Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF93C5FD")),
                    FontSize = 11
                };
                TagsHost.Children.Add(chip);
            }
            TagsSection.Visibility = TagsHost.Children.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        }

        DescriptionText.Text = string.IsNullOrWhiteSpace(_listing.Description)
            ? "No description provided."
            : _listing.Description.Trim();

        bool canDownload = !string.IsNullOrWhiteSpace(_listing.DownloadUrl);
        InstallBtn.IsEnabled = canDownload;
        SaveZipBtn.IsEnabled = canDownload;
        DeleteBtn.Visibility = (_listing.IsOwnedByCurrentUser && _onDeleteAsync != null)
            ? Visibility.Visible
            : Visibility.Collapsed;
    }

    private void BuildGalleryStrip()
    {
        GalleryTabsHost.Children.Clear();
        _galleryTabs.Clear();

        if (!_listing.HasExtraMedia)
        {
            GalleryStripBorder.Visibility = Visibility.Collapsed;
            return;
        }

        GalleryStripBorder.Visibility = Visibility.Visible;

        AddGalleryTab("cover", "Cover", false, () => _ = SelectCoverStageAsync());

        if (_listing.Screenshots != null)
        {
            int idx = 0;
            foreach (var shot in _listing.Screenshots)
            {
                if (string.IsNullOrWhiteSpace(shot?.Url)) continue;
                idx++;
                int shotNum = idx;
                var capturedShot = shot;
                string key = $"shot_{shotNum}";
                AddGalleryTab(key, $"Shot {shotNum}", false, () => _ = SelectScreenshotStageAsync(key, shotNum, capturedShot));
            }
        }

        if (_listing.HasPreviewVideo && _listing.PreviewVideo != null)
        {
            var vid = _listing.PreviewVideo;
            string label = !string.IsNullOrWhiteSpace(vid.FriendlyDurationLabel)
                ? $"\u25B6 Demo Video ({vid.FriendlyDurationLabel})"
                : "\u25B6 Demo Video";
            AddGalleryTab("video", label, isVideo: true, () => _ = SelectVideoStageAsync(vid));
        }

        HighlightActiveTab("cover");
    }

    private void AddGalleryTab(string key, string label, bool isVideo, Action onClick)
    {
        var btn = new Button
        {
            Content = label,
            Padding = new Thickness(11, 5, 11, 5),
            Margin = new Thickness(0, 0, 6, 0),
            FontSize = 11.5,
            Background = new SolidColorBrush((Color)ColorConverter.ConvertFromString(isVideo ? "#FF1E1B4B" : "#FF1E293B")),
            BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString(isVideo ? "#FF6366F1" : "#FF334155"))
        };
        btn.Click += (_, _) => onClick();
        _galleryTabs.Add((key, btn));
        GalleryTabsHost.Children.Add(btn);
    }

    private void HighlightActiveTab(string key)
    {
        foreach (var (tabKey, btn) in _galleryTabs)
        {
            bool active = string.Equals(tabKey, key, StringComparison.Ordinal);
            bool isVideo = tabKey == "video";
            if (active)
            {
                btn.Background = new SolidColorBrush((Color)ColorConverter.ConvertFromString(isVideo ? "#FF4338CA" : "#FF0E4A6F"));
                btn.BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString(isVideo ? "#FFA5B4FC" : "#FF38BDF8"));
            }
            else
            {
                btn.Background = new SolidColorBrush((Color)ColorConverter.ConvertFromString(isVideo ? "#FF1E1B4B" : "#FF1E293B"));
                btn.BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString(isVideo ? "#FF6366F1" : "#FF334155"));
            }
        }
    }

    private void PauseAndHideVideo()
    {
        try
        {
            if (_videoPlaying)
                DemoVideoElement.Pause();
        }
        catch { }
        _videoPlaying = false;
        DemoVideoElement.Visibility = Visibility.Collapsed;
        VideoControlsBar.Visibility = Visibility.Collapsed;
        PreviewImage.Visibility = Visibility.Visible;
    }

    private async Task SelectCoverStageAsync()
    {
        _activeStageKey = "cover";
        HighlightActiveTab("cover");
        PauseAndHideVideo();

        if (!string.IsNullOrWhiteSpace(_listing.ThumbnailUrl)
            && _imageCache.TryGetValue(_listing.ThumbnailUrl, out byte[]? bytes))
        {
            DisplayStageImage(bytes, "Cover Preview");
            return;
        }

        if (_cachedThumbnailBytes is { Length: > 0 })
        {
            DisplayStageImage(_cachedThumbnailBytes, "Cover Preview");
            return;
        }

        await EnsureCoverLoadedAsync();
    }

    private async Task SelectScreenshotStageAsync(string key, int shotNum, StoreScreenshotItem shot)
    {
        _activeStageKey = key;
        HighlightActiveTab(key);
        PauseAndHideVideo();

        string caption = $"Screenshot {shotNum}";
        if (_imageCache.TryGetValue(shot.Url, out byte[]? cached))
        {
            DisplayStageImage(cached, caption);
            return;
        }

        PreviewImage.Source = null;
        PreviewPlaceholderText.Text = $"Loading screenshot {shotNum}...";
        PreviewPlaceholderText.Visibility = Visibility.Visible;
        PreviewHintText.Text = caption;
        PreviewDimText.Text = shot.Width > 0 && shot.Height > 0 ? $"{shot.Width} × {shot.Height} px" : "";

        try
        {
            byte[] bytes = await ThemeStoreClient.DownloadThumbnailAsync(shot.Url, _lifetimeCts.Token);
            _imageCache[shot.Url] = bytes;
            if (!IsLoaded || _activeStageKey != key) return;
            await Dispatcher.InvokeAsync(() => DisplayStageImage(bytes, caption));
        }
        catch (OperationCanceledException) { }
        catch
        {
            if (IsLoaded && _activeStageKey == key)
                await Dispatcher.InvokeAsync(() => PreviewPlaceholderText.Text = $"Could not load screenshot {shotNum}.");
        }
    }

    private async Task SelectVideoStageAsync(StorePreviewVideoInfo video)
    {
        _activeStageKey = "video";
        HighlightActiveTab("video");

        VideoControlsBar.Visibility = Visibility.Visible;
        PreviewHintText.Text = "Demo Video Preview (Muted Loop)";
        PreviewDimText.Text = video.FriendlySummaryLabel;

        // Immediately show poster (or cached cover) while video downloads
        PreviewImage.Visibility = Visibility.Visible;
        DemoVideoElement.Visibility = Visibility.Collapsed;
        await ShowVideoPosterAsync(video);

        if (_activeStageKey != "video" || !IsLoaded) return;

        // If already downloaded for this dialog, play immediately
        if (!string.IsNullOrWhiteSpace(_downloadedTempVideoPath) && File.Exists(_downloadedTempVideoPath))
        {
            StartVideoPlayback(_downloadedTempVideoPath, video);
            return;
        }

        if (_videoDownloading) return;
        _videoDownloading = true;
        VideoPlayPauseBtn.IsEnabled = false;
        VideoStatusText.Text = $"Downloading demo video ({(string.IsNullOrWhiteSpace(video.FriendlySizeLabel) ? "MP4" : video.FriendlySizeLabel)})...";

        try
        {
            byte[] mp4Bytes = await ThemeStoreClient.DownloadVideoAsync(video.Url, ct: _lifetimeCts.Token);
            if (_lifetimeCts.IsCancellationRequested || !IsLoaded) return;

            string tempPath = Path.Combine(Path.GetTempPath(), $"gen5w_demo_{Guid.NewGuid():N}.mp4");
            await File.WriteAllBytesAsync(tempPath, mp4Bytes, _lifetimeCts.Token);
            _downloadedTempVideoPath = tempPath;

            if (_lifetimeCts.IsCancellationRequested || !IsLoaded)
            {
                TryDeleteFile(tempPath);
                _downloadedTempVideoPath = null;
                return;
            }
            if (_activeStageKey != "video") return;

            await Dispatcher.InvokeAsync(() => StartVideoPlayback(tempPath, video));
        }
        catch (OperationCanceledException) { }
        catch (Exception ex)
        {
            if (IsLoaded && _activeStageKey == "video")
            {
                await Dispatcher.InvokeAsync(() =>
                {
                    VideoStatusText.Text = "Could not download demo video: " + ex.Message;
                    VideoPlayPauseBtn.IsEnabled = false;
                });
            }
        }
        finally
        {
            _videoDownloading = false;
        }
    }

    private async Task ShowVideoPosterAsync(StorePreviewVideoInfo video)
    {
        string? posterUrl = video.PosterUrl;
        if (!string.IsNullOrWhiteSpace(posterUrl))
        {
            if (_imageCache.TryGetValue(posterUrl, out byte[]? cachedPoster))
            {
                DisplayStageImage(cachedPoster, "Demo Video Poster");
                return;
            }

            // Show cached cover momentarily while poster fetches
            if (_cachedThumbnailBytes is { Length: > 0 })
                DisplayStageImage(_cachedThumbnailBytes, "Demo Video Preview");

            try
            {
                byte[] posterBytes = await ThemeStoreClient.DownloadThumbnailAsync(posterUrl, _lifetimeCts.Token);
                _imageCache[posterUrl] = posterBytes;
                if (IsLoaded && _activeStageKey == "video" && DemoVideoElement.Visibility != Visibility.Visible)
                    await Dispatcher.InvokeAsync(() => DisplayStageImage(posterBytes, "Demo Video Poster"));
                return;
            }
            catch { }
        }

        if (_cachedThumbnailBytes is { Length: > 0 })
            DisplayStageImage(_cachedThumbnailBytes, "Demo Video Preview");
    }

    private void StartVideoPlayback(string localMp4Path, StorePreviewVideoInfo video)
    {
        try
        {
            DemoVideoElement.Source = new Uri(localMp4Path, UriKind.Absolute);
            DemoVideoElement.IsMuted = true;
            DemoVideoElement.Position = TimeSpan.Zero;
            DemoVideoElement.Visibility = Visibility.Visible;
            PreviewPlaceholderText.Visibility = Visibility.Collapsed;
            PreviewImage.Visibility = Visibility.Collapsed;
            DemoVideoElement.Play();

            _videoPlaying = true;
            VideoPlayPauseBtn.IsEnabled = true;
            VideoPlayPauseBtn.Content = "\u23F8 Pause";
            string meta = string.IsNullOrWhiteSpace(video.FriendlySummaryLabel) ? "MP4" : video.FriendlySummaryLabel;
            VideoStatusText.Text = $"{meta} · Playing muted loop";
        }
        catch (Exception ex)
        {
            DemoVideoElement.Visibility = Visibility.Collapsed;
            PreviewImage.Visibility = Visibility.Visible;
            VideoStatusText.Text = "Video playback error: " + ex.Message;
            VideoPlayPauseBtn.IsEnabled = false;
        }
    }

    private void OnDemoVideoOpened(object sender, RoutedEventArgs e)
    {
        if (_activeStageKey == "video" && _videoPlaying)
        {
            PreviewImage.Visibility = Visibility.Collapsed;
            PreviewPlaceholderText.Visibility = Visibility.Collapsed;
        }
    }

    private void OnDemoVideoEnded(object sender, RoutedEventArgs e)
    {
        if (_activeStageKey == "video" && _videoPlaying)
        {
            try
            {
                DemoVideoElement.Position = TimeSpan.Zero;
                DemoVideoElement.Play();
            }
            catch { }
        }
    }

    private void OnDemoVideoFailed(object? sender, ExceptionRoutedEventArgs e)
    {
        _videoPlaying = false;
        DemoVideoElement.Visibility = Visibility.Collapsed;
        PreviewImage.Visibility = Visibility.Visible;
        VideoPlayPauseBtn.Content = "\u25B6 Play";
        VideoStatusText.Text = "Unable to decode video on this PC: " + (e.ErrorException?.Message ?? "codec unavailable");
    }

    private void OnVideoPlayPauseClick(object sender, RoutedEventArgs e)
    {
        if (string.IsNullOrWhiteSpace(_downloadedTempVideoPath) || !File.Exists(_downloadedTempVideoPath))
            return;

        if (_videoPlaying)
        {
            try { DemoVideoElement.Pause(); } catch { }
            _videoPlaying = false;
            VideoPlayPauseBtn.Content = "\u25B6 Play";
            string meta = _listing.PreviewVideo?.FriendlySummaryLabel ?? "MP4";
            VideoStatusText.Text = $"{meta} · Paused";
        }
        else
        {
            try
            {
                DemoVideoElement.Visibility = Visibility.Visible;
                PreviewImage.Visibility = Visibility.Collapsed;
                DemoVideoElement.Play();
                _videoPlaying = true;
                VideoPlayPauseBtn.Content = "\u23F8 Pause";
                string meta = _listing.PreviewVideo?.FriendlySummaryLabel ?? "MP4";
                VideoStatusText.Text = $"{meta} · Playing muted loop";
            }
            catch { }
        }
    }

    private void CleanupVideoResources()
    {
        try { _lifetimeCts.Cancel(); } catch { }
        try
        {
            DemoVideoElement.Stop();
            DemoVideoElement.Close();
            DemoVideoElement.Source = null;
        }
        catch { }
        _videoPlaying = false;

        if (!string.IsNullOrWhiteSpace(_downloadedTempVideoPath))
        {
            TryDeleteFile(_downloadedTempVideoPath);
            _downloadedTempVideoPath = null;
        }
        try { _lifetimeCts.Dispose(); } catch { }
    }

    private static void TryDeleteFile(string path)
    {
        try
        {
            if (File.Exists(path)) File.Delete(path);
        }
        catch { }
    }

    private static string FormatFullTimestamp(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return "";
        if (DateTimeOffset.TryParse(raw, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out var dt))
            return dt.ToLocalTime().ToString("yyyy-MM-dd HH:mm");
        return raw.Trim();
    }

    private void DisplayStageImage(byte[] bytes, string hintText)
    {
        try
        {
            using var ms = new MemoryStream(bytes);
            var bmp = new BitmapImage();
            bmp.BeginInit();
            bmp.CacheOption = BitmapCacheOption.OnLoad;
            bmp.StreamSource = ms;
            bmp.EndInit();
            bmp.Freeze();

            PreviewImage.Source = bmp;
            PreviewPlaceholderText.Visibility = Visibility.Collapsed;
            PreviewHintText.Text = hintText;
            PreviewDimText.Text = $"{bmp.PixelWidth} × {bmp.PixelHeight} px";
            if (_activeStageKey == "cover") _coverLoaded = true;
        }
        catch
        {
            PreviewPlaceholderText.Text = "Preview image could not be decoded.";
            PreviewPlaceholderText.Visibility = Visibility.Visible;
        }
    }

    private async Task EnsureCoverLoadedAsync()
    {
        if (_coverLoaded || string.IsNullOrWhiteSpace(_listing.ThumbnailUrl)) return;
        try
        {
            byte[] bytes = await ThemeStoreClient.DownloadThumbnailAsync(_listing.ThumbnailUrl, _lifetimeCts.Token);
            _imageCache[_listing.ThumbnailUrl] = bytes;
            if (!IsLoaded || _activeStageKey != "cover") return;
            await Dispatcher.InvokeAsync(() => DisplayStageImage(bytes, "Cover Preview"));
        }
        catch (OperationCanceledException) { }
        catch
        {
            if (IsLoaded && _activeStageKey == "cover")
                await Dispatcher.InvokeAsync(() => PreviewPlaceholderText.Text = "Could not load preview screenshot.");
        }
    }

    private async void OnInstallClick(object sender, RoutedEventArgs e)
    {
        bool installed = await _onInstallAsync(_listing, InstallBtn);
        if (installed)
        {
            InstalledFromDetail = true;
            DialogResult = true;
            Close();
        }
    }

    private async void OnSaveZipClick(object sender, RoutedEventArgs e)
    {
        await _onSaveZipAsync(_listing, SaveZipBtn);
    }

    private async void OnDeleteClick(object sender, RoutedEventArgs e)
    {
        if (_onDeleteAsync == null) return;
        bool deleted = await _onDeleteAsync(_listing, DeleteBtn);
        if (deleted)
        {
            DeletedFromDetail = true;
            Close();
        }
    }
}
