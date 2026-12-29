using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Text;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using Gen5WStudio.Models;
using Gen5WStudio.Services;
using Microsoft.Win32;

namespace Gen5WStudio;

public partial class UploadThemeDialog : Window
{
    private readonly ThemePackModel _pack;
    private readonly string _snapshotThemeId;
    private readonly string _workspaceDir;
    private readonly Func<byte[]> _recaptureThumbnail;
    private readonly Func<byte[]> _snapCanvasScreenshot;
    private readonly Func<ThemePackModel, bool>? _saveWorkspaceBeforePackage;
    private readonly List<StoreUploadScreenshot> _extraScreenshots = new();
    private readonly Dictionary<string, BitmapSource> _snapshotThumbCache = new(StringComparer.OrdinalIgnoreCase);
    private List<ThemeSnapshotEntry> _savedSnapshots = new();
    private string? _coverSnapshotId;
    private StoreUploadVideo? _previewVideo;
    private byte[] _thumbnailPng;
    private ThemeSecurityAuditResult? _lastAudit;
    private StoredStoreSession? _activeSession;
    private string? _loadedOrigin;
    private bool _exceedsUploadLimit;

    public bool MetadataModified { get; private set; }
    internal int SavedSnapshotCount => _savedSnapshots.Count;
    internal int SelectedScreenshotCount => _extraScreenshots.Count;
    internal string UploadButtonLabel => UploadStoreBtn.Content?.ToString() ?? "";
    internal bool IsUnselectAllVisible => UnselectAllSnapshotsBtn.Visibility == Visibility.Visible && UnselectAllSnapshotsBtn.IsEnabled;
    internal bool IsSelectAllVisible => SelectAllSnapshotsBtn.Visibility == Visibility.Visible && SelectAllSnapshotsBtn.IsEnabled;

    public UploadThemeDialog(
        ThemePackModel currentPack,
        string themeWorkspaceDir,
        byte[] initialThumbnailPng,
        Func<byte[]> recaptureThumbnail,
        Func<ThemePackModel, bool>? saveWorkspaceBeforePackage = null,
        string? storeBaseUrl = null,
        Func<byte[]>? snapCanvasScreenshot = null)
    {
        InitializeComponent();

        _pack = currentPack;
        _snapshotThemeId = PackWorkspaceService.SanitizeId(currentPack.Id);
        _workspaceDir = themeWorkspaceDir;
        _recaptureThumbnail = recaptureThumbnail;
        _snapCanvasScreenshot = snapCanvasScreenshot ?? recaptureThumbnail;
        _saveWorkspaceBeforePackage = saveWorkspaceBeforePackage;
        _thumbnailPng = initialThumbnailPng ?? Array.Empty<byte>();

        CategoryCombo.ItemsSource = ThemeStoreClient.LastServerCategories ?? PresetCatalog.ThemeCategories;
        StoreUrlBox.Text = string.IsNullOrWhiteSpace(storeBaseUrl) ? ThemeStoreClient.DefaultBaseUrl : storeBaseUrl.Trim();

        PopulateFields();
        DisplayThumbnail(_thumbnailPng);
        ReloadSavedSnapshotsFromTray();
        if (_savedSnapshots.Count > 0)
            SelectAllSavedSnapshotsUpToLimit();
        else
            RefreshMediaGalleryUi();
        RunAudit();
        LoadLocalSessionOnly();

        Loaded += async (_, _) => await Task.WhenAll(ValidateLoadedSessionAsync(), RefreshServerCategoriesAsync());
    }

    private void PopulateFields()
    {
        NameBox.Text = _pack.Name ?? "Custom Theme";
        IdBox.Text = PackWorkspaceService.SanitizeId(_pack.Id);
        AuthorBox.Text = string.IsNullOrWhiteSpace(_pack.Author) ? "Gen5WStudio" : _pack.Author;
        VersionBox.Text = string.IsNullOrWhiteSpace(_pack.Version) ? "1.0.0" : _pack.Version;
        int rev = Math.Max(1, _pack.Revision);
        RevisionBox.Text = rev.ToString();

        // Checked by default only when updating an existing revision (> 1); unchecked for brand-new themes.
        KeepExistingMediaCheck.IsChecked = rev > 1;

        string cat = string.IsNullOrWhiteSpace(_pack.Category) ? "EV & Telemetry" : _pack.Category.Trim();
        ApplyCategoriesList(ThemeStoreClient.LastServerCategories ?? PresetCatalog.ThemeCategories, cat);

        string minVer = string.IsNullOrWhiteSpace(_pack.MinAppVersion)
            ? PresetCatalog.DefaultMinAppVersion
            : _pack.MinAppVersion.Trim();
        MinAppVersionBox.Text = minVer;

        CompatVersionsBox.Text = (_pack.CompatibleVersions != null && _pack.CompatibleVersions.Count > 0)
            ? string.Join(", ", _pack.CompatibleVersions)
            : $"{minVer}+";

        DescriptionBox.Text = _pack.Description ?? "";
        string nowIso = DateTime.UtcNow.ToString("yyyy-MM-ddTHH:mm:ssZ");
        DatePreviewBox.Text = string.IsNullOrWhiteSpace(_pack.UpdatedAt) ? nowIso + " (stamped on export)" : _pack.UpdatedAt;
    }

    private bool ApplyFieldsToPack()
    {
        string name = (NameBox.Text ?? "").Trim();
        string author = (AuthorBox.Text ?? "").Trim();
        string version = (VersionBox.Text ?? "").Trim();
        if (string.IsNullOrWhiteSpace(name) || string.IsNullOrWhiteSpace(author) || string.IsNullOrWhiteSpace(version))
        {
            MessageBox.Show(this, "Theme Name, Author, and Version are required.", "Missing Metadata",
                MessageBoxButton.OK, MessageBoxImage.Warning);
            return false;
        }

        if (!int.TryParse((RevisionBox.Text ?? "").Trim(), out int rev) || rev < 1)
        {
            MessageBox.Show(this, "Revision must be a positive whole number (1 or higher).", "Invalid Revision",
                MessageBoxButton.OK, MessageBoxImage.Warning);
            return false;
        }

        string cleanId = PackWorkspaceService.SanitizeId(IdBox.Text);
        IdBox.Text = cleanId;

        string minVer = string.IsNullOrWhiteSpace(MinAppVersionBox.Text)
            ? PresetCatalog.DefaultMinAppVersion
            : MinAppVersionBox.Text.Trim();

        var compatList = (CompatVersionsBox.Text ?? "")
            .Split(new[] { ',', ';' }, StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
            .Where(s => !string.IsNullOrWhiteSpace(s))
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .ToList();
        if (compatList.Count == 0)
            compatList.Add($"{minVer}+");

        _pack.Id = cleanId;
        _pack.Name = name;
        _pack.Author = author;
        _pack.Version = version;
        _pack.Revision = rev;
        _pack.Category = CategoryCombo.SelectedItem?.ToString() ?? "EV & Telemetry";
        _pack.MinAppVersion = minVer;
        _pack.CompatibleVersions = compatList;
        _pack.Description = (DescriptionBox.Text ?? "").Trim();
        ThemePackageService.StampPackDatesForRelease(_pack);
        DatePreviewBox.Text = _pack.UpdatedAt ?? "";
        MetadataModified = true;

        _saveWorkspaceBeforePackage?.Invoke(_pack);
        return true;
    }

    private void DisplayThumbnail(byte[] pngBytes)
    {
        if (pngBytes == null || pngBytes.Length == 0)
        {
            ThumbnailPreviewImage.Source = null;
            ThumbnailInfoText.Text = "No thumbnail captured.";
            UpdateUploadSizeMeter();
            return;
        }

        try
        {
            using var ms = new MemoryStream(pngBytes);
            var bmp = new BitmapImage();
            bmp.BeginInit();
            bmp.CacheOption = BitmapCacheOption.OnLoad;
            bmp.StreamSource = ms;
            bmp.EndInit();
            bmp.Freeze();
            ThumbnailPreviewImage.Source = bmp;
            ThumbnailInfoText.Text = $"{bmp.PixelWidth} x {bmp.PixelHeight} PNG ({pngBytes.Length / 1024.0:0.#} KB)";
        }
        catch (Exception ex)
        {
            ThumbnailPreviewImage.Source = null;
            ThumbnailInfoText.Text = "Failed to decode thumbnail: " + ex.Message;
        }
        UpdateUploadSizeMeter();
    }

    private void ApplyCategoriesList(IEnumerable<string> categories, string? preferred = null)
    {
        string? wanted = preferred ?? CategoryCombo.SelectedItem?.ToString() ?? _pack.Category;
        var list = categories
            .Where(c => !string.IsNullOrWhiteSpace(c))
            .Select(c => c.Trim())
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .ToList();
        if (list.Count == 0)
            list.AddRange(PresetCatalog.ThemeCategories);

        CategoryCombo.ItemsSource = list;
        CategoryCombo.SelectedItem = list.FirstOrDefault(
            c => !string.IsNullOrWhiteSpace(wanted) && c.Equals(wanted.Trim(), StringComparison.OrdinalIgnoreCase))
            ?? list[0];
    }

    private async Task RefreshServerCategoriesAsync()
    {
        string url = StoreUrlBox.Text;
        try
        {
            var serverCats = await ThemeStoreClient.FetchCategoriesAsync(url);
            if (serverCats.Count > 0)
            {
                await Dispatcher.InvokeAsync(() =>
                {
                    ApplyCategoriesList(serverCats);
                    StatusText.Text = $"Synced {serverCats.Count} category option(s) from Theme Store.";
                });
            }
        }
        catch
        {
            // Keep existing / cached categories when offline
        }
    }

    private void ReloadSavedSnapshotsFromTray()
    {
        _savedSnapshots = ThemeSnapshotTrayService.ListSnapshots(_snapshotThemeId);
        var validIds = new HashSet<string>(_savedSnapshots.Select(s => s.Id), StringComparer.OrdinalIgnoreCase);
        foreach (string staleKey in _snapshotThumbCache.Keys.Where(k => !validIds.Contains(k)).ToList())
            _snapshotThumbCache.Remove(staleKey);
        _extraScreenshots.RemoveAll(s => !string.IsNullOrWhiteSpace(s.SourceSnapshotId) && !validIds.Contains(s.SourceSnapshotId));
    }

    private BitmapSource? GetOrLoadSnapshotThumb(ThemeSnapshotEntry snap)
    {
        if (_snapshotThumbCache.TryGetValue(snap.Id, out var cached))
            return cached;

        byte[]? bytes = ThemeSnapshotTrayService.ReadSnapshotBytes(_snapshotThemeId, snap.Id);
        if (bytes == null || bytes.Length == 0) return null;
        try
        {
            using var ms = new MemoryStream(bytes);
            var bmp = new BitmapImage();
            bmp.BeginInit();
            bmp.CacheOption = BitmapCacheOption.OnLoad;
            bmp.DecodePixelWidth = 220;
            bmp.StreamSource = ms;
            bmp.EndInit();
            bmp.Freeze();
            _snapshotThumbCache[snap.Id] = bmp;
            return bmp;
        }
        catch
        {
            return null;
        }
    }

    private int FindSelectedIndexForSnapshot(string snapshotId) =>
        _extraScreenshots.FindIndex(s => string.Equals(s.SourceSnapshotId, snapshotId, StringComparison.OrdinalIgnoreCase));

    internal bool ToggleSnapshotSelection(ThemeSnapshotEntry snap, bool include)
    {
        int existingIdx = FindSelectedIndexForSnapshot(snap.Id);
        if (!include)
        {
            if (existingIdx >= 0)
            {
                _extraScreenshots.RemoveAt(existingIdx);
                RefreshMediaGalleryUi();
                StatusText.Text = $"Excluded snapshot '{snap.Label}' from Store gallery ({_extraScreenshots.Count}/{StoreMediaHelper.MaxScreenshotCount}).";
                return true;
            }
            return false;
        }

        if (existingIdx >= 0) return true;
        if (_extraScreenshots.Count >= StoreMediaHelper.MaxScreenshotCount)
        {
            StatusText.Text = $"Maximum {StoreMediaHelper.MaxScreenshotCount} extra screenshots reached — uncheck or remove one first.";
            return false;
        }

        byte[]? bytes = ThemeSnapshotTrayService.ReadSnapshotBytes(_snapshotThemeId, snap.Id);
        if (bytes == null || bytes.Length == 0)
        {
            ReloadSavedSnapshotsFromTray();
            RefreshMediaGalleryUi();
            StatusText.Text = $"Snapshot '{snap.Label}' was no longer on disk and was removed from the tray.";
            return false;
        }

        try
        {
            var shot = StoreMediaHelper.PrepareScreenshotFromBytes(bytes, snap.FileName);
            shot.SourceSnapshotId = snap.Id;
            shot.DisplayLabel = snap.Label;
            _extraScreenshots.Add(shot);
            RefreshMediaGalleryUi();
            StatusText.Text = $"Included '{snap.Label}' as screenshot #{_extraScreenshots.Count} ({_extraScreenshots.Count}/{StoreMediaHelper.MaxScreenshotCount}).";
            return true;
        }
        catch (Exception ex)
        {
            RefreshSavedSnapshotsTrayUi();
            MessageBox.Show(this, $"Could not attach snapshot '{snap.Label}':\n\n{ex.Message}",
                "Snapshot Error", MessageBoxButton.OK, MessageBoxImage.Warning);
            return false;
        }
    }

    internal bool PromoteSnapshotToCover(ThemeSnapshotEntry snap)
    {
        byte[]? bytes = ThemeSnapshotTrayService.ReadSnapshotBytes(_snapshotThemeId, snap.Id);
        if (bytes == null || bytes.Length == 0)
        {
            ReloadSavedSnapshotsFromTray();
            RefreshMediaGalleryUi();
            StatusText.Text = $"Snapshot '{snap.Label}' was no longer on disk.";
            return false;
        }

        _thumbnailPng = bytes;
        _coverSnapshotId = snap.Id;
        DisplayThumbnail(_thumbnailPng);
        RefreshSavedSnapshotsTrayUi();
        StatusText.Text = $"Promoted snapshot '{snap.Label}' as the primary Store cover thumbnail.";
        return true;
    }

    internal int SelectAllSavedSnapshotsUpToLimit()
    {
        int added = 0;
        foreach (var snap in _savedSnapshots)
        {
            if (_extraScreenshots.Count >= StoreMediaHelper.MaxScreenshotCount) break;
            if (FindSelectedIndexForSnapshot(snap.Id) >= 0) continue;

            byte[]? bytes = ThemeSnapshotTrayService.ReadSnapshotBytes(_snapshotThemeId, snap.Id);
            if (bytes == null || bytes.Length == 0) continue;
            try
            {
                var shot = StoreMediaHelper.PrepareScreenshotFromBytes(bytes, snap.FileName);
                shot.SourceSnapshotId = snap.Id;
                shot.DisplayLabel = snap.Label;
                _extraScreenshots.Add(shot);
                added++;
            }
            catch { }
        }

        ReloadSavedSnapshotsFromTray();
        RefreshMediaGalleryUi();
        if (added > 0)
            StatusText.Text = $"Selected {added} saved snapshot(s) for Store gallery ({_extraScreenshots.Count}/{StoreMediaHelper.MaxScreenshotCount}).";
        return added;
    }

    internal int UnselectAllSavedSnapshots()
    {
        int removed = _extraScreenshots.RemoveAll(s => !string.IsNullOrWhiteSpace(s.SourceSnapshotId));
        if (removed > 0)
        {
            RefreshMediaGalleryUi();
            StatusText.Text = $"Unselected {removed} saved snapshot(s) from Store gallery (files kept in tray).";
        }
        return removed;
    }

    internal void SetPreviewVideoForTest(StoreUploadVideo? video)
    {
        _previewVideo = video;
        RefreshMediaGalleryUi();
    }

    private void OnSelectAllSnapshotsClick(object sender, RoutedEventArgs e)
    {
        SelectAllSavedSnapshotsUpToLimit();
    }

    private void OnUnselectAllSnapshotsClick(object sender, RoutedEventArgs e)
    {
        UnselectAllSavedSnapshots();
    }

    private void OnClearSnapshotsClick(object sender, RoutedEventArgs e)
    {
        if (_savedSnapshots.Count == 0) return;
        if (MessageBox.Show(this,
                $"Delete all {_savedSnapshots.Count} saved editor snapshot(s) for this theme?\n\n(Any image files you added manually with 'Add Image File...' will remain attached.)",
                "Clear Snapshot Tray",
                MessageBoxButton.YesNo,
                MessageBoxImage.Question) != MessageBoxResult.Yes)
        {
            return;
        }

        int removed = ThemeSnapshotTrayService.ClearSnapshots(_snapshotThemeId);
        _snapshotThumbCache.Clear();
        _coverSnapshotId = null;
        _extraScreenshots.RemoveAll(s => !string.IsNullOrWhiteSpace(s.SourceSnapshotId));
        ReloadSavedSnapshotsFromTray();
        RefreshMediaGalleryUi();
        StatusText.Text = $"Cleared {removed} saved snapshot(s) for this theme.";
    }

    private void RefreshSavedSnapshotsTrayUi()
    {
        int count = _savedSnapshots.Count;
        SavedSnapshotsHeaderText.Text = $"Saved Editor Snapshots ({count})";
        SavedSnapshotsHeaderText.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString(
            count > 0 ? "#FF38BDF8" : "#FF94A3B8"));

        bool hasAny = count > 0;
        bool hasSelectedTray = hasAny && _extraScreenshots.Any(s => !string.IsNullOrWhiteSpace(s.SourceSnapshotId));
        bool hasUnselected = hasAny && _savedSnapshots.Any(s => FindSelectedIndexForSnapshot(s.Id) < 0);
        bool canSelectMore = hasUnselected && _extraScreenshots.Count < StoreMediaHelper.MaxScreenshotCount;

        ClearSnapshotsBtn.Visibility = hasAny ? Visibility.Visible : Visibility.Collapsed;
        SelectAllSnapshotsBtn.Visibility = (hasAny && (canSelectMore || !hasSelectedTray)) ? Visibility.Visible : Visibility.Collapsed;
        SelectAllSnapshotsBtn.IsEnabled = canSelectMore;
        UnselectAllSnapshotsBtn.Visibility = hasSelectedTray ? Visibility.Visible : Visibility.Collapsed;
        UnselectAllSnapshotsBtn.IsEnabled = hasSelectedTray;

        SavedSnapshotsHintText.Text = hasAny
            ? $"First {StoreMediaHelper.MaxScreenshotCount} snapshots are auto-selected for upload \u2014 uncheck any you want to skip, or click Cover to promote one as thumbnail.png."
            : "No saved snapshots yet \u2014 use \U0001F4F7 Snap on the editor toolbar to capture Day/Night views & pages as you design.";
        SavedSnapshotsHintText.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString(
            hasAny ? "#FFCBD5E1" : "#FF64748B"));

        SavedSnapshotsWrap.Children.Clear();
        SavedSnapshotsScroll.Visibility = hasAny ? Visibility.Visible : Visibility.Collapsed;
        if (!hasAny) return;

        bool atCap = _extraScreenshots.Count >= StoreMediaHelper.MaxScreenshotCount;
        foreach (var snap in _savedSnapshots)
        {
            var capturedSnap = snap;
            int selectedIdx = FindSelectedIndexForSnapshot(snap.Id);
            bool isIncluded = selectedIdx >= 0;
            bool isCover = string.Equals(_coverSnapshotId, snap.Id, StringComparison.OrdinalIgnoreCase);

            var card = new Border
            {
                Width = 148,
                Margin = new Thickness(0, 0, 6, 6),
                Padding = new Thickness(5),
                Background = new SolidColorBrush((Color)ColorConverter.ConvertFromString(isIncluded ? "#FF0F293A" : "#FF1E293B")),
                BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString(
                    isIncluded ? "#FF10B981" : (isCover ? "#FF38BDF8" : "#FF334155"))),
                BorderThickness = new Thickness(isIncluded || isCover ? 1.5 : 1),
                CornerRadius = new CornerRadius(6),
                ToolTip = $"{snap.Label}\n{snap.DimensionsLabel} \u00B7 {snap.FriendlySizeLabel}\nSaved: {snap.CreatedUtc}"
            };

            var stack = new StackPanel();
            var thumbGrid = new Grid { Height = 51, Background = Brushes.Black, ClipToBounds = true };
            var img = new Image { Stretch = Stretch.Uniform, Source = GetOrLoadSnapshotThumb(snap) };
            thumbGrid.Children.Add(img);

            if (isIncluded)
            {
                var orderBadge = new Border
                {
                    Background = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#DD065F46")),
                    BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF10B981")),
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(3),
                    Padding = new Thickness(4, 1, 4, 1),
                    HorizontalAlignment = HorizontalAlignment.Left,
                    VerticalAlignment = VerticalAlignment.Top,
                    Margin = new Thickness(2)
                };
                orderBadge.Child = new TextBlock
                {
                    Text = $"#{selectedIdx + 1}",
                    Foreground = Brushes.White,
                    FontSize = 9.5,
                    FontWeight = FontWeights.Bold
                };
                thumbGrid.Children.Add(orderBadge);
            }

            if (isCover)
            {
                var coverBadge = new Border
                {
                    Background = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#DD0369A1")),
                    CornerRadius = new CornerRadius(3),
                    Padding = new Thickness(4, 1, 4, 1),
                    HorizontalAlignment = HorizontalAlignment.Right,
                    VerticalAlignment = VerticalAlignment.Top,
                    Margin = new Thickness(2)
                };
                coverBadge.Child = new TextBlock
                {
                    Text = "COVER",
                    Foreground = Brushes.White,
                    FontSize = 8.5,
                    FontWeight = FontWeights.Bold
                };
                thumbGrid.Children.Add(coverBadge);
            }

            stack.Children.Add(thumbGrid);
            stack.Children.Add(new TextBlock
            {
                Text = snap.Label,
                Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FFF1F5F9")),
                FontSize = 10,
                FontWeight = FontWeights.SemiBold,
                Margin = new Thickness(0, 4, 0, 0),
                TextTrimming = TextTrimming.CharacterEllipsis
            });
            stack.Children.Add(new TextBlock
            {
                Text = $"{snap.DimensionsLabel} \u00B7 {snap.FriendlySizeLabel}",
                Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF94A3B8")),
                FontSize = 9,
                TextTrimming = TextTrimming.CharacterEllipsis
            });

            var actions = new DockPanel { Margin = new Thickness(0, 4, 0, 0), LastChildFill = true };

            var delBtn = new Button
            {
                Content = "\U0001F5D1",
                Padding = new Thickness(5, 1.5, 5, 1.5),
                FontSize = 10,
                Margin = new Thickness(3, 0, 0, 0),
                Background = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF451A1A")),
                BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF991B1B")),
                ToolTip = $"Delete '{snap.Label}' from snapshot tray"
            };
            delBtn.Click += (_, _) =>
            {
                ThemeSnapshotTrayService.DeleteSnapshot(_snapshotThemeId, capturedSnap.Id);
                _snapshotThumbCache.Remove(capturedSnap.Id);
                if (string.Equals(_coverSnapshotId, capturedSnap.Id, StringComparison.OrdinalIgnoreCase))
                    _coverSnapshotId = null;
                _extraScreenshots.RemoveAll(s => string.Equals(s.SourceSnapshotId, capturedSnap.Id, StringComparison.OrdinalIgnoreCase));
                ReloadSavedSnapshotsFromTray();
                RefreshMediaGalleryUi();
                StatusText.Text = $"Deleted snapshot '{capturedSnap.Label}' from tray.";
            };
            DockPanel.SetDock(delBtn, Dock.Right);
            actions.Children.Add(delBtn);

            var coverBtn = new Button
            {
                Content = isCover ? "Cover \u2713" : "Cover",
                Padding = new Thickness(5, 1.5, 5, 1.5),
                FontSize = 9.5,
                Margin = new Thickness(3, 0, 0, 0),
                Background = new SolidColorBrush((Color)ColorConverter.ConvertFromString(isCover ? "#FF065F46" : "#FF1E3A5F")),
                BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString(isCover ? "#FF10B981" : "#FF38BDF8")),
                ToolTip = "Use this snapshot as the primary Store cover thumbnail (thumbnail.png)"
            };
            coverBtn.Click += (_, _) => PromoteSnapshotToCover(capturedSnap);
            DockPanel.SetDock(coverBtn, Dock.Right);
            actions.Children.Add(coverBtn);

            var includeChk = new CheckBox
            {
                Content = isIncluded ? "Added" : "Add",
                IsChecked = isIncluded,
                IsEnabled = isIncluded || !atCap,
                Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString(isIncluded ? "#FF34D399" : "#FFCBD5E1")),
                FontSize = 10,
                VerticalAlignment = VerticalAlignment.Center,
                ToolTip = (!isIncluded && atCap)
                    ? $"Maximum {StoreMediaHelper.MaxScreenshotCount} extra screenshots reached \u2014 uncheck or remove one first."
                    : (isIncluded ? "Uncheck to remove from Store upload" : "Check to include in Store gallery")
            };
            includeChk.Checked += (_, _) => ToggleSnapshotSelection(capturedSnap, true);
            includeChk.Unchecked += (_, _) => ToggleSnapshotSelection(capturedSnap, false);
            actions.Children.Add(includeChk);

            stack.Children.Add(actions);
            card.Child = stack;
            SavedSnapshotsWrap.Children.Add(card);
        }
    }

    private void RefreshMediaGalleryUi()
    {
        RefreshSavedSnapshotsTrayUi();

        ScreenshotsCountText.Text = $"Selected Store Screenshots ({_extraScreenshots.Count} / {StoreMediaHelper.MaxScreenshotCount})";
        bool canAddShot = _extraScreenshots.Count < StoreMediaHelper.MaxScreenshotCount;
        SnapCanvasBtn.IsEnabled = canAddShot;
        AddScreenshotBtn.IsEnabled = canAddShot;

        ScreenshotsStrip.Children.Clear();
        ScreenshotsEmptyHint.Visibility = _extraScreenshots.Count == 0 ? Visibility.Visible : Visibility.Collapsed;

        for (int i = 0; i < _extraScreenshots.Count; i++)
        {
            int idx = i;
            var shot = _extraScreenshots[i];
            string displayTitle = !string.IsNullOrWhiteSpace(shot.DisplayLabel) ? shot.DisplayLabel! : shot.FileName;

            var card = new Border
            {
                Width = 114,
                Margin = new Thickness(0, 0, 6, 6),
                Padding = new Thickness(4),
                Background = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF1E293B")),
                BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF334155")),
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(5),
                ToolTip = shot.WasResized && !string.IsNullOrWhiteSpace(shot.ResizeNote)
                    ? $"{displayTitle}\n{shot.ResizeNote}"
                    : $"{displayTitle} ({shot.Width}\u00D7{shot.Height}, {StoreMediaHelper.FormatSize(shot.Bytes.Length)})"
            };

            var stack = new StackPanel();
            var thumbGrid = new Grid { Height = 44, Background = Brushes.Black, ClipToBounds = true };

            var img = new Image { Stretch = Stretch.Uniform };
            try
            {
                using var ms = new MemoryStream(shot.Bytes);
                var bmp = new BitmapImage();
                bmp.BeginInit();
                bmp.CacheOption = BitmapCacheOption.OnLoad;
                bmp.DecodePixelWidth = 180;
                bmp.StreamSource = ms;
                bmp.EndInit();
                bmp.Freeze();
                img.Source = bmp;
            }
            catch { }
            thumbGrid.Children.Add(img);

            var numBadge = new Border
            {
                Background = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#CC0F172A")),
                CornerRadius = new CornerRadius(3),
                Padding = new Thickness(4, 1, 4, 1),
                HorizontalAlignment = HorizontalAlignment.Left,
                VerticalAlignment = VerticalAlignment.Top,
                Margin = new Thickness(2)
            };
            numBadge.Child = new TextBlock
            {
                Text = $"#{idx + 1}",
                Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF38BDF8")),
                FontSize = 9.5,
                FontWeight = FontWeights.Bold
            };
            thumbGrid.Children.Add(numBadge);

            var removeBtn = new Button
            {
                Content = "\u00D7",
                Width = 18,
                Height = 18,
                Padding = new Thickness(0),
                FontSize = 11,
                FontWeight = FontWeights.Bold,
                HorizontalAlignment = HorizontalAlignment.Right,
                VerticalAlignment = VerticalAlignment.Top,
                Margin = new Thickness(2),
                Background = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#CC7F1D1D")),
                BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FFEF4444")),
                ToolTip = $"Remove screenshot #{idx + 1}"
            };
            removeBtn.Click += (_, _) =>
            {
                if (idx >= 0 && idx < _extraScreenshots.Count)
                {
                    _extraScreenshots.RemoveAt(idx);
                    RefreshMediaGalleryUi();
                    StatusText.Text = $"Removed screenshot #{idx + 1}.";
                }
            };
            thumbGrid.Children.Add(removeBtn);

            stack.Children.Add(thumbGrid);
            stack.Children.Add(new TextBlock
            {
                Text = displayTitle,
                Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FFE2E8F0")),
                FontSize = 9.5,
                FontWeight = FontWeights.SemiBold,
                Margin = new Thickness(0, 3, 0, 0),
                TextTrimming = TextTrimming.CharacterEllipsis
            });
            stack.Children.Add(new TextBlock
            {
                Text = $"{shot.Width}\u00D7{shot.Height} \u00B7 {StoreMediaHelper.FormatSize(shot.Bytes.Length)}" + (shot.WasResized ? " (resized)" : ""),
                Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString(shot.WasResized ? "#FF38BDF8" : "#FF94A3B8")),
                FontSize = 8.5,
                TextTrimming = TextTrimming.CharacterEllipsis
            });

            if (_extraScreenshots.Count > 1)
            {
                var moveRow = new Grid { Margin = new Thickness(0, 3, 0, 0) };
                moveRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                moveRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(4) });
                moveRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

                var leftBtn = new Button
                {
                    Content = "\u25C0",
                    Padding = new Thickness(0, 1, 0, 1),
                    FontSize = 9,
                    IsEnabled = idx > 0,
                    ToolTip = "Move earlier in Store gallery order"
                };
                leftBtn.Click += (_, _) =>
                {
                    if (idx > 0 && idx < _extraScreenshots.Count)
                    {
                        (_extraScreenshots[idx - 1], _extraScreenshots[idx]) = (_extraScreenshots[idx], _extraScreenshots[idx - 1]);
                        RefreshMediaGalleryUi();
                    }
                };
                Grid.SetColumn(leftBtn, 0);
                moveRow.Children.Add(leftBtn);

                var rightBtn = new Button
                {
                    Content = "\u25B6",
                    Padding = new Thickness(0, 1, 0, 1),
                    FontSize = 9,
                    IsEnabled = idx < _extraScreenshots.Count - 1,
                    ToolTip = "Move later in Store gallery order"
                };
                rightBtn.Click += (_, _) =>
                {
                    if (idx >= 0 && idx < _extraScreenshots.Count - 1)
                    {
                        (_extraScreenshots[idx], _extraScreenshots[idx + 1]) = (_extraScreenshots[idx + 1], _extraScreenshots[idx]);
                        RefreshMediaGalleryUi();
                    }
                };
                Grid.SetColumn(rightBtn, 2);
                moveRow.Children.Add(rightBtn);
                stack.Children.Add(moveRow);
            }

            card.Child = stack;
            ScreenshotsStrip.Children.Add(card);
        }

        // Demo video UI
        if (_previewVideo == null)
        {
            VideoCountText.Text = "Demo Video (0 / 1)";
            RemoveVideoBtn.Visibility = Visibility.Collapsed;
            AttachVideoBtn.Content = "Attach Video / GIF...";
            VideoInfoBorder.BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF1E293B"));
            VideoSummaryText.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF64748B"));
            VideoSummaryText.Text = "No demo video attached (.mp4/.mov H.264/HEVC or animated .gif, 0.5–15s, ≤20 MB — server strips audio & optimizes to KitKat MP4).";
            VideoStatusNoteText.Visibility = Visibility.Collapsed;
        }
        else
        {
            VideoCountText.Text = "Demo Video (1 / 1)";
            RemoveVideoBtn.Visibility = Visibility.Visible;
            AttachVideoBtn.Content = "Replace Video / GIF...";
            VideoInfoBorder.BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString(
                _previewVideo.WillServerNormalize ? "#FF38BDF8" : "#FF10B981"));
            VideoSummaryText.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FFE2E8F0"));
            string codecInfo = _previewVideo.IsGif
                ? "Animated GIF"
                : $"{_previewVideo.Codec.ToUpperInvariant()}" + (_previewVideo.HasAudio ? " + audio" : " (silent)");
            VideoSummaryText.Text =
                $"{_previewVideo.FileName} — {_previewVideo.Width}×{_previewVideo.Height} · {StoreMediaHelper.FormatDuration(_previewVideo.DurationMs)} · {StoreMediaHelper.FormatSize(_previewVideo.Bytes.Length)} · {codecInfo}";
            VideoStatusNoteText.Text = _previewVideo.StatusNote;
            VideoStatusNoteText.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString(
                _previewVideo.WillServerNormalize ? "#FF7DD3FC" : "#FF34D399"));
            VideoStatusNoteText.Visibility = Visibility.Visible;
        }

        UploadStoreBtn.Content = BuildUploadButtonLabel();
        UpdateUploadSizeMeter();
    }

    private string BuildUploadButtonLabel()
    {
        int shotCount = _extraScreenshots.Count;
        bool hasVideo = _previewVideo != null;
        if (shotCount == 0 && !hasVideo)
            return "Upload to Theme Store";

        var mediaParts = new List<string>(2);
        if (shotCount > 0)
            mediaParts.Add(shotCount == 1 ? "1 shot" : $"{shotCount} shots");
        if (hasVideo)
            mediaParts.Add("1 video");

        return $"Upload to Theme Store (+{string.Join(", ", mediaParts)})";
    }

    private StoreUploadMediaPayload? BuildMediaPayloadOrNull()
    {
        bool keep = KeepExistingMediaCheck.IsChecked == true;
        if (_extraScreenshots.Count == 0 && _previewVideo == null && !keep)
            return null;

        var payload = new StoreUploadMediaPayload
        {
            KeepExistingMedia = keep,
            PreviewVideo = _previewVideo
        };
        payload.Screenshots.AddRange(_extraScreenshots);
        return payload;
    }

    private void UpdateUploadSizeMeter()
    {
        // Estimate package size from referenced workspace assets + thumbnail overhead
        long estPkgBytes = (_lastAudit?.TotalBytes ?? 0) + _thumbnailPng.Length + 8192;
        long thumbBytes = _thumbnailPng?.Length ?? 0;
        long shotsBytes = _extraScreenshots.Sum(s => (long)s.Bytes.Length);
        long videoBytes = _previewVideo?.Bytes.Length ?? 0;
        long totalEst = estPkgBytes + thumbBytes + shotsBytes + videoBytes;

        double mb = totalEst / (1024.0 * 1024.0);
        double maxMb = StoreMediaHelper.MaxCombinedUploadBytes / (1024.0 * 1024.0);
        _exceedsUploadLimit = totalEst >= StoreMediaHelper.MaxCombinedUploadBytes;

        UploadMeterBar.Maximum = maxMb;
        UploadMeterBar.Value = Math.Min(maxMb, mb);
        UploadMeterTotalText.Text = $"{mb:0.0} / {maxMb:0.0} MB";

        if (_exceedsUploadLimit)
        {
            UploadMeterBorder.BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FFEF4444"));
            UploadMeterBar.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FFEF4444"));
            UploadMeterTotalText.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FFFCA5A5"));
            UploadMeterBreakdownText.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FFFCA5A5"));
            UploadMeterBreakdownText.Text =
                $"BLOCKED: Estimated upload ({StoreMediaHelper.FormatSize(totalEst)}) exceeds the 95 MB Cloudflare limit! Remove or trim extra media before uploading.";
        }
        else if (mb >= maxMb * 0.80)
        {
            UploadMeterBorder.BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FFF59E0B"));
            UploadMeterBar.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FFF59E0B"));
            UploadMeterTotalText.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FFFCD34D"));
            UploadMeterBreakdownText.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FFCBD5E1"));
            UploadMeterBreakdownText.Text = BuildBreakdownLine(estPkgBytes, thumbBytes, shotsBytes, videoBytes);
        }
        else
        {
            UploadMeterBorder.BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF1E293B"));
            UploadMeterBar.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF10B981"));
            UploadMeterTotalText.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF38BDF8"));
            UploadMeterBreakdownText.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF94A3B8"));
            UploadMeterBreakdownText.Text = BuildBreakdownLine(estPkgBytes, thumbBytes, shotsBytes, videoBytes);
        }

        if (_lastAudit != null)
            UploadStoreBtn.IsEnabled = _lastAudit.IsSafe && !_exceedsUploadLimit;
    }

    private string BuildBreakdownLine(long estPkg, long thumb, long shots, long video)
    {
        var parts = new List<string>
        {
            $"Pkg ~{StoreMediaHelper.FormatSize(estPkg)}",
            $"Cover {StoreMediaHelper.FormatSize(thumb)}"
        };
        if (_extraScreenshots.Count > 0)
            parts.Add($"{_extraScreenshots.Count} shot(s) {StoreMediaHelper.FormatSize(shots)}");
        if (_previewVideo != null)
            parts.Add($"Video {StoreMediaHelper.FormatSize(video)}");
        return string.Join(" + ", parts);
    }

    private void OnSnapCanvasScreenshotClick(object sender, RoutedEventArgs e)
    {
        if (_extraScreenshots.Count >= StoreMediaHelper.MaxScreenshotCount) return;
        try
        {
            byte[] png = _snapCanvasScreenshot();
            var shot = StoreMediaHelper.PrepareScreenshotFromBytes(png, $"canvas_shot_{_extraScreenshots.Count + 1}.png");
            shot.DisplayLabel = $"Canvas Snap #{_extraScreenshots.Count + 1}";
            _extraScreenshots.Add(shot);
            RefreshMediaGalleryUi();
            StatusText.Text = $"Captured canvas screenshot #{_extraScreenshots.Count} ({shot.Width}×{shot.Height}, {StoreMediaHelper.FormatSize(shot.Bytes.Length)}).";
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, "Could not snap canvas screenshot:\n\n" + ex.Message, "Canvas Snapshot Error",
                MessageBoxButton.OK, MessageBoxImage.Warning);
        }
    }

    private void OnAddScreenshotFileClick(object sender, RoutedEventArgs e)
    {
        int remaining = StoreMediaHelper.MaxScreenshotCount - _extraScreenshots.Count;
        if (remaining <= 0) return;

        var dlg = new OpenFileDialog
        {
            Title = "Select Extra Store Screenshot(s) (.png / .jpg)",
            Filter = "PNG & JPEG Images (*.png;*.jpg;*.jpeg)|*.png;*.jpg;*.jpeg",
            Multiselect = true
        };
        if (dlg.ShowDialog(this) != true) return;

        int added = 0;
        var notes = new List<string>();
        var errors = new List<string>();
        foreach (string file in dlg.FileNames)
        {
            if (_extraScreenshots.Count >= StoreMediaHelper.MaxScreenshotCount)
            {
                errors.Add($"Skipped '{Path.GetFileName(file)}' (maximum {StoreMediaHelper.MaxScreenshotCount} screenshots reached).");
                continue;
            }
            try
            {
                var shot = StoreMediaHelper.PrepareScreenshotFromFile(file);
                _extraScreenshots.Add(shot);
                added++;
                if (shot.WasResized && !string.IsNullOrWhiteSpace(shot.ResizeNote))
                    notes.Add(shot.ResizeNote);
            }
            catch (Exception ex)
            {
                errors.Add($"{Path.GetFileName(file)}: {ex.Message}");
            }
        }

        RefreshMediaGalleryUi();
        if (added > 0)
        {
            StatusText.Text = notes.Count > 0
                ? $"Added {added} screenshot(s) — {notes[0]}"
                : $"Added {added} extra screenshot(s) ({_extraScreenshots.Count}/{StoreMediaHelper.MaxScreenshotCount}).";
        }

        if (errors.Count > 0)
        {
            MessageBox.Show(this,
                "Some images could not be attached:\n\n- " + string.Join("\n- ", errors),
                "Screenshot Validation", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
    }

    private void OnAttachVideoClick(object sender, RoutedEventArgs e)
    {
        var dlg = new OpenFileDialog
        {
            Title = "Select Theme Demo Video or Animated GIF",
            Filter = "Demo Videos & Animated GIFs (*.mp4;*.mov;*.gif)|*.mp4;*.mov;*.gif"
        };
        if (dlg.ShowDialog(this) != true) return;

        try
        {
            var check = StoreMediaHelper.ValidatePreviewVideoFile(dlg.FileName);
            if (!check.IsValid)
            {
                MessageBox.Show(this,
                    check.Error ?? "This video cannot be attached.",
                    "Demo Video Not Accepted", MessageBoxButton.OK, MessageBoxImage.Warning);
                return;
            }

            _previewVideo = StoreMediaHelper.CreateUploadVideoFromFile(dlg.FileName);
            RefreshMediaGalleryUi();
            StatusText.Text = $"Attached demo video '{_previewVideo.FileName}' — {_previewVideo.StatusNote}";
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, "Could not inspect demo video:\n\n" + ex.Message,
                "Demo Video Error", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
    }

    private void OnRemoveVideoClick(object sender, RoutedEventArgs e)
    {
        _previewVideo = null;
        RefreshMediaGalleryUi();
        StatusText.Text = "Removed demo video attachment.";
    }

    private void RunAudit()
    {
        var clone = _pack.DeepClone();
        _lastAudit = ThemePackageService.AuditWorkspaceTheme(clone, _workspaceDir);

        var sb = new StringBuilder();
        if (_lastAudit.Errors.Count > 0)
        {
            sb.AppendLine("ERRORS (blocking):");
            foreach (var e in _lastAudit.Errors) sb.AppendLine("  [x] " + e);
            sb.AppendLine();
        }
        if (_lastAudit.RejectedFiles.Count > 0)
        {
            sb.AppendLine("REJECTED FILES (unsafe/disallowed):");
            foreach (var r in _lastAudit.RejectedFiles) sb.AppendLine("  [!] " + r);
            sb.AppendLine();
        }
        if (_lastAudit.Warnings.Count > 0)
        {
            sb.AppendLine("WARNINGS:");
            foreach (var w in _lastAudit.Warnings) sb.AppendLine("  [*] " + w);
            sb.AppendLine();
        }

        sb.AppendLine($"PACKAGED REFERENCED ASSETS ({_lastAudit.IncludedFiles.Count} files, {_lastAudit.TotalBytes / 1024.0:0.#} KB):");
        foreach (var f in _lastAudit.IncludedFiles.Take(40))
            sb.AppendLine($"  + {f.Path} ({f.Size / 1024.0:0.#} KB)");
        if (_lastAudit.IncludedFiles.Count > 40)
            sb.AppendLine($"  ... and {_lastAudit.IncludedFiles.Count - 40} more files.");

        if (_lastAudit.ExcludedUnusedFiles.Count > 0)
        {
            sb.AppendLine();
            sb.AppendLine($"SKIPPED UNUSED WORKSPACE FILES ({_lastAudit.ExcludedUnusedFiles.Count} files, {_lastAudit.ExcludedUnusedBytes / 1024.0:0.#} KB — NOT packaged in .zip):");
            foreach (var u in _lastAudit.ExcludedUnusedFiles.Take(20))
                sb.AppendLine($"  - {u}");
            if (_lastAudit.ExcludedUnusedFiles.Count > 20)
                sb.AppendLine($"  ... and {_lastAudit.ExcludedUnusedFiles.Count - 20} more unused files.");
        }

        var builtInIcons = new HashSet<string>(PresetCatalog.BuiltInIcons, StringComparer.OrdinalIgnoreCase);
        bool hasCleanableCustomUnused = _lastAudit.ExcludedUnusedFiles.Any(p => !builtInIcons.Contains(p));
        CleanUnusedBtn.Visibility = hasCleanableCustomUnused ? Visibility.Visible : Visibility.Collapsed;

        AuditDetailsBox.Text = sb.ToString();

        if (_lastAudit.IsSafe)
        {
            AuditBadgeBorder.Background = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF064E3B"));
            AuditBadgeBorder.BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF10B981"));
            AuditSummaryText.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FFD1FAE5"));
            string skippedTag = _lastAudit.ExcludedUnusedFiles.Count > 0
                ? $" ({_lastAudit.ExcludedUnusedFiles.Count} unused workspace file(s) automatically excluded)"
                : "";
            AuditSummaryText.Text = $"SAFE: Single theme verified ({_lastAudit.IncludedFiles.Count} referenced assets + layout.json + thumbnail.png + manifest.json){skippedTag}.";
            SaveZipBtn.IsEnabled = true;
            UploadStoreBtn.IsEnabled = !_exceedsUploadLimit;
        }
        else
        {
            AuditBadgeBorder.Background = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF7F1D1D"));
            AuditBadgeBorder.BorderBrush = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FFEF4444"));
            AuditSummaryText.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FFFECACA"));
            AuditSummaryText.Text = $"BLOCKED: {_lastAudit.Errors.Count} error(s), {_lastAudit.RejectedFiles.Count} disallowed file(s). Only verified safe assets may be packaged.";
            SaveZipBtn.IsEnabled = false;
            UploadStoreBtn.IsEnabled = false;
        }

        UpdateUploadSizeMeter();
    }

    private void OnCleanUnusedClick(object sender, RoutedEventArgs e)
    {
        if (MessageBox.Show(
                this,
                "Delete unused custom wallpapers, converted video frame folders, fonts, and custom icons from your local workspace folder?\n\n" +
                "(Note: Unused files are already excluded automatically when saving a .zip or exporting to USB.)",
                "Clean Unused Workspace Files",
                MessageBoxButton.YesNo,
                MessageBoxImage.Question) != MessageBoxResult.Yes)
        {
            return;
        }

        var (deleted, freedBytes) = PackWorkspaceService.CleanUnusedWorkspaceAssets(_pack, _workspaceDir);
        RunAudit();
        StatusText.Text = deleted > 0
            ? $"Cleaned {deleted} unused workspace file(s) ({freedBytes / 1024.0:0.#} KB freed)."
            : "No unused custom workspace files to delete.";
    }

    private void OnBumpRevisionClick(object sender, RoutedEventArgs e)
    {
        if (int.TryParse((RevisionBox.Text ?? "").Trim(), out int rev) && rev >= 1)
            RevisionBox.Text = (rev + 1).ToString();
        else
            RevisionBox.Text = "2";
    }

    private void OnRecaptureThumbnailClick(object sender, RoutedEventArgs e)
    {
        try
        {
            _thumbnailPng = _recaptureThumbnail();
            _coverSnapshotId = null;
            DisplayThumbnail(_thumbnailPng);
            RefreshSavedSnapshotsTrayUi();
            StatusText.Text = "Re-captured live 960x360 cover thumbnail from canvas.";
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, "Failed to recapture thumbnail:\n" + ex.Message, "Capture Error",
                MessageBoxButton.OK, MessageBoxImage.Error);
        }
    }

    private void OnRescanClick(object sender, RoutedEventArgs e) => RunAudit();

    private void OnSaveZipClick(object sender, RoutedEventArgs e)
    {
        if (!ApplyFieldsToPack()) return;
        RunAudit();
        if (_lastAudit == null || !_lastAudit.IsSafe) return;

        var dlg = new SaveFileDialog
        {
            Title = "Save Safe Single-Theme Package (.zip)",
            Filter = "Gen5W Theme Package (*.zip)|*.zip",
            FileName = $"{_pack.Id}_v{_pack.Version}_r{_pack.Revision}.zip"
        };
        if (dlg.ShowDialog(this) != true) return;

        try
        {
            var pkg = ThemePackageService.BuildSingleThemeZip(
                _pack,
                _workspaceDir,
                _thumbnailPng,
                dlg.FileName);

            StatusText.Text = $"Saved single-theme ZIP ({pkg.Manifest.Theme.FileCount} files, SHA-256: {pkg.PackageSha256[..12]}...).";
            MessageBox.Show(this,
                $"Single-theme package created safely!\n\n" +
                $"Theme: {_pack.Name} v{_pack.Version} (rev {_pack.Revision})\n" +
                $"Files: {pkg.Manifest.Theme.FileCount} (layout.json, manifest.json, thumbnail.png + assets)\n" +
                $"SHA-256: {pkg.PackageSha256}\n\nSaved to:\n{pkg.ZipPath}",
                "Theme Packaged", MessageBoxButton.OK, MessageBoxImage.Information);
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, "Failed to build safe theme ZIP:\n\n" + ex.Message, "Package Error",
                MessageBoxButton.OK, MessageBoxImage.Error);
        }
    }

    private void LoadLocalSessionOnly(string? customExpiredNotice = null)
    {
        string? origin = null;
        try { origin = StoreAuthStorage.NormalizeOrigin(StoreUrlBox.Text); } catch { }
        _loadedOrigin = origin;

        var saved = StoreAuthStorage.LoadSession(StoreUrlBox.Text);
        if (saved != null && saved.IsExpired())
        {
            StoreAuthStorage.ClearSession(StoreUrlBox.Text);
            _activeSession = null;
            UpdateAccountBar("Saved session expired — please sign in again to upload.");
            return;
        }

        _activeSession = saved;
        UpdateAccountBar(customExpiredNotice);
    }

    private async Task ValidateLoadedSessionAsync()
    {
        var session = _activeSession;
        string url = StoreUrlBox.Text;
        if (session == null) return;

        try
        {
            var me = await ThemeStoreClient.ValidateSessionAsync(url, session.Token);
            if (_activeSession != session) return;
            if (me.Account != null && !string.IsNullOrWhiteSpace(me.Account.Username))
            {
                session.Username = me.Account.Username;
                session.CreatedAt = me.Account.CreatedAt;
                StoreAuthStorage.SaveSession(url, session);
                UpdateAccountBar();
            }
        }
        catch (ThemeStoreApiException apiEx) when (apiEx.StatusCode == HttpStatusCode.Unauthorized)
        {
            StoreAuthStorage.ClearSession(url);
            if (_activeSession == session)
            {
                _activeSession = null;
                UpdateAccountBar("Your saved session expired — please sign in again to upload.");
            }
        }
        catch
        {
            // Keep cached session untouched when offline or server is unreachable
        }
    }

    private void UpdateAccountBar(string? signedOutOverride = null)
    {
        if (_activeSession != null && !_activeSession.IsExpired())
        {
            AccountStatusText.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#FF34D399"));
            AccountStatusText.Text = $"Signed in as @{_activeSession.Username} (private account; public Author is shown on Store)";
            AccountSignInBtn.Content = "Switch Account";
            AccountSignOutBtn.Visibility = Visibility.Visible;
        }
        else
        {
            AccountStatusText.Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString(
                string.IsNullOrWhiteSpace(signedOutOverride) ? "#FFCBD5E1" : "#FFFBBF24"));
            AccountStatusText.Text = string.IsNullOrWhiteSpace(signedOutOverride)
                ? "Not signed in — sign in or create an account to upload (local .zip export works anytime)."
                : signedOutOverride;
            AccountSignInBtn.Content = "Sign In / Register...";
            AccountSignOutBtn.Visibility = Visibility.Collapsed;
        }
    }

    private bool PromptSignInIfNeeded(string? banner = null)
    {
        if (_activeSession != null && !_activeSession.IsExpired() && string.IsNullOrWhiteSpace(banner))
            return true;

        var authDlg = new StoreAuthDialog(StoreUrlBox.Text, bannerMessage: banner) { Owner = this };
        if (authDlg.ShowDialog() == true && authDlg.AuthenticatedSession != null)
        {
            _activeSession = authDlg.AuthenticatedSession;
            UpdateAccountBar();
            StatusText.Text = $"Signed in as @{_activeSession.Username}.";
            return true;
        }
        return false;
    }

    private void OnAccountSignInClick(object sender, RoutedEventArgs e)
    {
        var authDlg = new StoreAuthDialog(StoreUrlBox.Text) { Owner = this };
        if (authDlg.ShowDialog() == true && authDlg.AuthenticatedSession != null)
        {
            _activeSession = authDlg.AuthenticatedSession;
            UpdateAccountBar();
            StatusText.Text = $"Signed in as @{_activeSession.Username}.";
        }
    }

    private void OnAccountSignOutClick(object sender, RoutedEventArgs e)
    {
        StoreAuthStorage.ClearSession(StoreUrlBox.Text);
        _activeSession = null;
        UpdateAccountBar();
        StatusText.Text = "Signed out from Theme Store.";
    }

    private async void OnStoreUrlLostFocus(object sender, RoutedEventArgs e)
    {
        string? newOrigin = null;
        try { newOrigin = StoreAuthStorage.NormalizeOrigin(StoreUrlBox.Text); } catch { }
        if (!string.Equals(newOrigin, _loadedOrigin, StringComparison.OrdinalIgnoreCase))
        {
            LoadLocalSessionOnly();
            await Task.WhenAll(ValidateLoadedSessionAsync(), RefreshServerCategoriesAsync());
        }
    }

    private async void OnUploadClick(object sender, RoutedEventArgs e)
    {
        if (!ApplyFieldsToPack()) return;
        RunAudit();
        if (_lastAudit == null || !_lastAudit.IsSafe) return;

        if (_exceedsUploadLimit)
        {
            MessageBox.Show(this,
                "Combined upload size exceeds the 95 MB Cloudflare limit. Please remove or shorten the demo video or extra screenshots.",
                "Upload Too Large", MessageBoxButton.OK, MessageBoxImage.Warning);
            return;
        }

        if (!PromptSignInIfNeeded())
        {
            StatusText.Text = "Upload cancelled — sign in is required to upload to Theme Store.";
            return;
        }

        string tempZip = Path.Combine(
            Path.GetTempPath(),
            $"gen5w_upload_{_pack.Id}_{Guid.NewGuid():N}.zip");

        UploadStoreBtn.IsEnabled = false;
        SaveZipBtn.IsEnabled = false;
        StatusText.Text = _previewVideo?.WillServerNormalize == true
            ? "Building verified ZIP & uploading (server will auto-optimize demo video)..."
            : "Building verified single-theme ZIP & uploading to Theme Store...";

        BuiltThemePackageResult? pkg = null;
        try
        {
            pkg = ThemePackageService.BuildSingleThemeZip(
                _pack,
                _workspaceDir,
                _thumbnailPng,
                tempZip);

            var mediaPayload = BuildMediaPayloadOrNull();
            long actualZipBytes = new FileInfo(pkg.ZipPath).Length;
            if (!StoreMediaHelper.ValidateCombinedUploadSize(actualZipBytes, _thumbnailPng.Length, mediaPayload, out _, out string? limitErr))
            {
                MessageBox.Show(this, limitErr, "Upload Too Large (>95 MB)", MessageBoxButton.OK, MessageBoxImage.Warning);
                StatusText.Text = "Blocked: combined upload exceeded 95 MB Cloudflare cap.";
                return;
            }

            var resp = await ThemeStoreClient.UploadThemeAsync(
                StoreUrlBox.Text,
                pkg.ZipPath,
                _thumbnailPng,
                pkg.Manifest,
                _activeSession!.Token,
                mediaPayload);

            var mediaSummary = new StringBuilder();
            if (resp.Theme?.Screenshots is { Count: > 0 } uploadedShots)
                mediaSummary.AppendLine($"Store Screenshots: {uploadedShots.Count} photo(s)");
            if (resp.Theme?.PreviewVideo is { } pv)
                mediaSummary.AppendLine($"Demo Video (server-ready): {pv.FriendlySummaryLabel}");

            StatusText.Text = resp.Message ?? "Uploaded single theme to Theme Store!";
            MessageBox.Show(this,
                $"Theme uploaded to Theme Store!\n\n" +
                $"Theme: {pkg.Manifest.Theme.Name} v{pkg.Manifest.Theme.Version} (r{pkg.Manifest.Theme.Revision})\n" +
                $"Category: {pkg.Manifest.Theme.Category}\n" +
                $"SHA-256: {pkg.PackageSha256}\n" +
                (mediaSummary.Length > 0 ? mediaSummary.ToString() : "") +
                $"\n{resp.Message}",
                "Upload Complete", MessageBoxButton.OK, MessageBoxImage.Information);
        }
        catch (ThemeStoreApiException apiEx)
        {
            string headline;
            if (apiEx.StatusCode == HttpStatusCode.Unauthorized)
            {
                StoreAuthStorage.ClearSession(StoreUrlBox.Text);
                _activeSession = null;
                UpdateAccountBar("Session expired — please sign in again.");
                StatusText.Text = "Authentication required — session cleared.";
                var relogin = MessageBox.Show(this,
                    $"Session rejected by server:\n{apiEx.FormatFriendlyMessage()}\n\nWould you like to sign in again now?",
                    "Sign In Required", MessageBoxButton.YesNo, MessageBoxImage.Warning);
                if (relogin == MessageBoxResult.Yes)
                    PromptSignInIfNeeded("Your previous session expired. Sign in to upload.");
                return;
            }
            else if (apiEx.StatusCode == HttpStatusCode.Forbidden)
            {
                headline = $"Theme ID '{_pack.Id}' already belongs to another creator account.\n" +
                           $"Change the Theme ID slug (or sign in with the owning account) and try again.\n\nServer details: {apiEx.FormatFriendlyMessage()}";
            }
            else if (apiEx.StatusCode == HttpStatusCode.Conflict)
            {
                headline = $"{apiEx.FormatFriendlyMessage()}\n\nTip: If updating your theme, click '+1' on Revision or bump Version. If the ID is unavailable, choose a different Theme ID.";
            }
            else
            {
                headline = apiEx.FormatFriendlyMessage();
            }

            StatusText.Text = "Upload rejected — you can adjust metadata or save the verified .zip locally.";
            OfferSaveLocalZipAfterFailure(headline, pkg);
        }
        catch (Exception ex)
        {
            StatusText.Text = "Upload failed — you can still save the verified .zip locally.";
            OfferSaveLocalZipAfterFailure($"Could not upload to '{StoreUrlBox.Text}':\n{ex.Message}", pkg);
        }
        finally
        {
            if (File.Exists(tempZip))
            {
                try { File.Delete(tempZip); } catch { }
            }
            UploadStoreBtn.IsEnabled = _lastAudit?.IsSafe == true && !_exceedsUploadLimit;
            SaveZipBtn.IsEnabled = _lastAudit?.IsSafe == true;
        }
    }

    private void OfferSaveLocalZipAfterFailure(string detail, BuiltThemePackageResult? pkg)
    {
        var choice = MessageBox.Show(this,
            detail + "\n\n" +
            (pkg != null
                ? "Would you like to save the already-built safe .zip file locally?"
                : "Please verify your Store endpoint URL and settings."),
            "Theme Store Upload Failed",
            pkg != null ? MessageBoxButton.YesNo : MessageBoxButton.OK,
            MessageBoxImage.Warning);

        if (choice == MessageBoxResult.Yes && pkg != null && File.Exists(pkg.ZipPath))
        {
            var sfd = new SaveFileDialog
            {
                Title = "Save Built Theme Package (.zip)",
                Filter = "Gen5W Theme Package (*.zip)|*.zip",
                FileName = $"{_pack.Id}_v{_pack.Version}_r{_pack.Revision}.zip"
            };
            if (sfd.ShowDialog(this) == true)
            {
                File.Copy(pkg.ZipPath, sfd.FileName, overwrite: true);
                StatusText.Text = "Saved safe .zip locally: " + Path.GetFileName(sfd.FileName);
            }
        }
    }

    private void OnCloseClick(object sender, RoutedEventArgs e)
    {
        DialogResult = MetadataModified;
        Close();
    }
}
