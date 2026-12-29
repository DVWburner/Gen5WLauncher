using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using System.Threading.Tasks;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Gen5WStudio.Models;
using Gen5WStudio.Services;

namespace Gen5WStudio;

public sealed class UploadThemeDialog : Window
{
    private readonly ThemePackModel pack;
    private readonly string snapshotThemeId;
    private readonly string workspaceDir;
    private readonly Func<byte[]> captureThumbFn;
    private readonly Func<byte[]> snapCanvasFn;
    private readonly Func<ThemePackModel, bool> savePackFn;
    private readonly List<StoreUploadScreenshot> extraScreenshots = new();
    private readonly Dictionary<string, Bitmap> snapshotThumbCache = new(StringComparer.OrdinalIgnoreCase);
    private List<ThemeSnapshotEntry> savedSnapshots = new();
    private string? coverSnapshotId;
    private StoreUploadVideo? previewVideo;
    private byte[] thumbBytes;
    private ThemeSecurityAuditResult? lastAudit;
    private StoredStoreSession? currentSession;
    private bool exceedsUploadLimit;

    private readonly TextBox nameBox = new();
    private readonly TextBox idBox = new();
    private readonly TextBox authorBox = new();
    private readonly ComboBox categoryCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly TextBox versionBox = new();
    private readonly TextBox revisionBox = new();
    private readonly TextBox minVerBox = new();
    private readonly TextBox tagsBox = new();
    private readonly TextBox descBox = new() { AcceptsReturn = true, Height = 64, TextWrapping = TextWrapping.Wrap };
    private readonly Image thumbPreview = new() { Stretch = Stretch.Uniform, Height = 135 };
    private readonly TextBlock thumbInfoText = new() { Foreground = UiHelpers.TextMuted, FontSize = 11 };
    private readonly TextBlock auditText = new() { TextWrapping = TextWrapping.Wrap, FontSize = 11.5 };
    private readonly TextBlock accountText = new() { FontSize = 12, VerticalAlignment = VerticalAlignment.Center };
    private readonly TextBlock statusText = new() { Foreground = UiHelpers.TextMuted, FontSize = 11.5, VerticalAlignment = VerticalAlignment.Center, TextTrimming = TextTrimming.CharacterEllipsis, Margin = new Thickness(0, 0, 12, 0) };

    private readonly TextBlock savedSnapshotsHeaderText = new() { FontWeight = FontWeight.SemiBold, FontSize = 11.5, Foreground = UiHelpers.AccentBrush, VerticalAlignment = VerticalAlignment.Center };
    private readonly TextBlock savedSnapshotsHintText = new() { Foreground = UiHelpers.TextMuted, FontSize = 10.5, TextWrapping = TextWrapping.Wrap };
    private readonly WrapPanel savedSnapshotsWrap = new() { Orientation = Orientation.Horizontal };
    private readonly ScrollViewer savedSnapshotsScroll;
    private readonly Button selectAllSnapshotsBtn;
    private readonly Button unselectAllSnapshotsBtn;
    private readonly Button clearSnapshotsBtn;

    private readonly TextBlock screenshotsCountText = new() { FontWeight = FontWeight.SemiBold, FontSize = 11.5, Foreground = UiHelpers.TextPrimary, VerticalAlignment = VerticalAlignment.Center };
    private readonly TextBlock screenshotsEmptyHint = new() { Text = "No extra screenshots selected (optional — check saved snapshots above, Snap Current, or Add Image File up to 5 total).", Foreground = UiHelpers.TextMuted, FontSize = 11, TextWrapping = TextWrapping.Wrap };
    private readonly WrapPanel screenshotsStrip = new() { Orientation = Orientation.Horizontal };
    private readonly Button snapCanvasBtn;
    private readonly Button addScreenshotBtn;

    private readonly TextBlock videoCountText = new() { FontWeight = FontWeight.SemiBold, FontSize = 11.5, Foreground = UiHelpers.TextPrimary, VerticalAlignment = VerticalAlignment.Center };
    private readonly Border videoInfoBorder;
    private readonly TextBlock videoSummaryText = new() { FontSize = 11, TextWrapping = TextWrapping.Wrap };
    private readonly TextBlock videoStatusNoteText = new() { FontSize = 11, FontWeight = FontWeight.SemiBold, TextWrapping = TextWrapping.Wrap, IsVisible = false };
    private readonly Button attachVideoBtn;
    private readonly Button removeVideoBtn;

    private readonly CheckBox keepExistingMediaCheck;
    private readonly Border uploadMeterBorder;
    private readonly TextBlock uploadMeterTotalText = new() { FontSize = 11, FontWeight = FontWeight.Bold };
    private readonly ProgressBar uploadMeterBar = new() { Minimum = 0, Maximum = 95, Value = 0, Height = 7 };
    private readonly TextBlock uploadMeterBreakdownText = new() { FontSize = 10.5, TextWrapping = TextWrapping.Wrap };

    private readonly Button cleanUnusedBtn;
    private readonly Button uploadBtn;
    private readonly Button saveZipBtn;
    private readonly Button signInBtn;

    public bool MetadataModified { get; private set; }
    internal int SavedSnapshotCount => savedSnapshots.Count;
    internal int SelectedScreenshotCount => extraScreenshots.Count;
    internal string UploadButtonLabel => uploadBtn.Content?.ToString() ?? "";
    internal bool IsUnselectAllVisible => unselectAllSnapshotsBtn.IsVisible && unselectAllSnapshotsBtn.IsEnabled;
    internal bool IsSelectAllVisible => selectAllSnapshotsBtn.IsVisible && selectAllSnapshotsBtn.IsEnabled;

    public UploadThemeDialog(
        ThemePackModel pack,
        string workspaceDir,
        byte[] initialThumbnailPng,
        Func<byte[]> captureThumbFn,
        Func<ThemePackModel, bool> savePackFn,
        Func<byte[]>? snapCanvasFn = null)
    {
        this.pack = pack;
        this.snapshotThemeId = PackWorkspaceService.SanitizeId(pack.Id);
        this.workspaceDir = workspaceDir;
        this.thumbBytes = initialThumbnailPng ?? Array.Empty<byte>();
        this.captureThumbFn = captureThumbFn;
        this.snapCanvasFn = snapCanvasFn ?? captureThumbFn;
        this.savePackFn = savePackFn;

        Title = "Package & Upload Single Theme to Theme Store";
        Width = 1020;
        Height = 790;
        MinWidth = 860;
        MinHeight = 640;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;

        Closed += (_, _) =>
        {
            foreach (var bmp in snapshotThumbCache.Values)
            {
                try { bmp.Dispose(); } catch { }
            }
            snapshotThumbCache.Clear();
        };

        nameBox.Text = pack.Name;
        idBox.Text = pack.Id;
        authorBox.Text = pack.Author;
        versionBox.Text = pack.Version;
        int rev = Math.Max(1, pack.Revision);
        revisionBox.Text = rev.ToString();
        minVerBox.Text = string.IsNullOrWhiteSpace(pack.MinAppVersion) ? PresetCatalog.DefaultMinAppVersion : pack.MinAppVersion;
        descBox.Text = pack.Description ?? "";
        var cats = ThemeStoreClient.LastServerCategories ?? PresetCatalog.ThemeCategories;
        foreach (string c in cats) categoryCombo.Items.Add(c);
        categoryCombo.SelectedItem = cats.FirstOrDefault(c => c.Equals(pack.Category, StringComparison.OrdinalIgnoreCase)) ?? cats.FirstOrDefault();

        var bumpRevBtn = UiHelpers.StyledButton("+1", tooltip: "Bump revision number");
        bumpRevBtn.Click += (_, _) =>
        {
            revisionBox.Text = (int.TryParse(revisionBox.Text, out int r) && r >= 1 ? r + 1 : 2).ToString();
        };

        var recaptureBtn = UiHelpers.StyledButton("Re-capture Cover");
        recaptureBtn.Click += (_, _) =>
        {
            thumbBytes = captureThumbFn();
            coverSnapshotId = null;
            UpdateThumbPreview();
            RefreshSavedSnapshotsTrayUi();
            statusText.Text = "Re-captured live 960×360 cover thumbnail.";
        };

        selectAllSnapshotsBtn = UiHelpers.StyledButton("Select All (up to 5)", "#FF0E4A6F", "#FF38BDF8",
            "Include up to 5 saved snapshots in your Store gallery with one click");
        selectAllSnapshotsBtn.FontSize = 10.5;
        selectAllSnapshotsBtn.Padding = new Thickness(8, 3);
        selectAllSnapshotsBtn.IsVisible = false;
        selectAllSnapshotsBtn.Click += (_, _) => SelectAllSavedSnapshotsUpToLimit();

        unselectAllSnapshotsBtn = UiHelpers.StyledButton("Unselect All", "#FF334155", "#FF64748B",
            "Deselect all saved snapshots from this upload without deleting them from disk");
        unselectAllSnapshotsBtn.FontSize = 10.5;
        unselectAllSnapshotsBtn.Padding = new Thickness(8, 3);
        unselectAllSnapshotsBtn.IsVisible = false;
        unselectAllSnapshotsBtn.Click += (_, _) => UnselectAllSavedSnapshots();

        clearSnapshotsBtn = UiHelpers.StyledButton("Clear Tray", "#FF7F1D1D", "#FFEF4444",
            "Delete all saved editor snapshots for this theme");
        clearSnapshotsBtn.FontSize = 10.5;
        clearSnapshotsBtn.Padding = new Thickness(8, 3);
        clearSnapshotsBtn.IsVisible = false;
        clearSnapshotsBtn.Click += async (_, _) => await OnClearSnapshotsAsync();

        savedSnapshotsScroll = new ScrollViewer
        {
            MaxHeight = 225,
            IsVisible = false,
            Content = savedSnapshotsWrap
        };

        snapCanvasBtn = UiHelpers.StyledButton("Snap Current", "#FF0E4A6F", "#FF38BDF8",
            "Capture the current Studio canvas at 1280×480 PNG directly into the selected Store screenshots list");
        snapCanvasBtn.Click += async (_, _) => await OnSnapCanvasScreenshotAsync();

        addScreenshotBtn = UiHelpers.StyledButton("Add Image File...", null, null,
            "Attach .png or .jpg screenshots such as in-car dash photos (oversized images are auto-resized to ≤1920×1080 JPEG)");
        addScreenshotBtn.Click += async (_, _) => await OnAddScreenshotFilesAsync();

        attachVideoBtn = UiHelpers.StyledButton("Attach Video / GIF...", "#FF312E81", "#FF818CF8",
            "Attach .mp4/.mov (H.264/HEVC) or animated .gif (0.5–15s, ≤20 MB)");
        attachVideoBtn.Click += async (_, _) => await OnAttachVideoAsync();

        removeVideoBtn = UiHelpers.StyledButton("Remove", "#FF7F1D1D", "#FFEF4444");
        removeVideoBtn.IsVisible = false;
        removeVideoBtn.Click += (_, _) =>
        {
            previewVideo = null;
            RefreshMediaGalleryUi();
            statusText.Text = "Removed demo video attachment.";
        };

        keepExistingMediaCheck = new CheckBox
        {
            Content = "Keep existing store screenshots & video on revision update",
            IsChecked = rev > 1,
            Foreground = UiHelpers.TextPrimary,
            FontSize = 11.5,
            Margin = new Thickness(0, 8, 0, 0)
        };
        ToolTip.SetTip(keepExistingMediaCheck,
            "When updating an existing revision: keeps existing screenshots if none attached above, and keeps existing demo video if no new video is attached. Uncheck to clear existing Store media.");

        videoInfoBorder = new Border
        {
            Background = UiHelpers.AppBg,
            BorderBrush = UiHelpers.BorderSubtle,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(6),
            Padding = new Thickness(8),
            Child = new StackPanel { Spacing = 3, Children = { videoSummaryText, videoStatusNoteText } }
        };

        var meterHeader = new DockPanel();
        DockPanel.SetDock(uploadMeterTotalText, Dock.Right);
        meterHeader.Children.Add(uploadMeterTotalText);
        meterHeader.Children.Add(new TextBlock
        {
            Text = "COMBINED UPLOAD BUDGET (95 MB CLOUDFLARE LIMIT)",
            Foreground = UiHelpers.TextMuted,
            FontSize = 10,
            FontWeight = FontWeight.Bold,
            VerticalAlignment = VerticalAlignment.Center
        });
        uploadMeterBorder = new Border
        {
            Background = UiHelpers.AppBg,
            BorderBrush = UiHelpers.BorderSubtle,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(6),
            Padding = new Thickness(8),
            Margin = new Thickness(0, 8, 0, 0),
            Child = new StackPanel { Spacing = 4, Children = { meterHeader, uploadMeterBar, uploadMeterBreakdownText } }
        };

        cleanUnusedBtn = UiHelpers.StyledButton("Clean Unused", "#FF78350F", "#FFF59E0B");
        cleanUnusedBtn.Click += async (_, _) => await OnCleanUnusedAsync();

        signInBtn = UiHelpers.StyledButton("Sign In...", "#FF1E3A8A", "#FF3B82F6");
        signInBtn.Click += async (_, _) => await OnSignInAsync();

        saveZipBtn = UiHelpers.StyledButton("Save Safe .zip...", "#FF0F766E", "#FF14B8A6");
        saveZipBtn.Click += async (_, _) => await OnSaveSafeZipAsync();

        uploadBtn = UiHelpers.StyledButton("Upload to Theme Store", "#FF065F46", "#FF10B981");
        uploadBtn.Click += async (_, _) => await OnUploadAsync();

        var closeBtn = UiHelpers.StyledButton("Close");
        closeBtn.Click += (_, _) => Close();

        var revDock = new DockPanel();
        DockPanel.SetDock(bumpRevBtn, Dock.Right);
        revDock.Children.Add(bumpRevBtn);
        revDock.Children.Add(revisionBox);

        var trayHeader = new DockPanel();
        var trayBtns = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4, Children = { selectAllSnapshotsBtn, unselectAllSnapshotsBtn, clearSnapshotsBtn } };
        DockPanel.SetDock(trayBtns, Dock.Right);
        trayHeader.Children.Add(trayBtns);
        trayHeader.Children.Add(savedSnapshotsHeaderText);

        var trayBorder = new Border
        {
            Background = UiHelpers.AppBg,
            BorderBrush = new SolidColorBrush(Color.Parse("#FF1E3A5F")),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(6),
            Padding = new Thickness(8),
            Margin = new Thickness(0, 2, 0, 6),
            Child = new StackPanel { Spacing = 4, Children = { trayHeader, savedSnapshotsHintText, savedSnapshotsScroll } }
        };

        var shotHeader = new DockPanel();
        var shotBtns = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4, Children = { snapCanvasBtn, addScreenshotBtn } };
        DockPanel.SetDock(shotBtns, Dock.Right);
        shotHeader.Children.Add(shotBtns);
        shotHeader.Children.Add(screenshotsCountText);

        var shotHostBorder = new Border
        {
            Background = UiHelpers.AppBg,
            BorderBrush = UiHelpers.BorderSubtle,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(6),
            Padding = new Thickness(8),
            MinHeight = 46,
            Child = new StackPanel { Children = { screenshotsEmptyHint, screenshotsStrip } }
        };

        var vidHeader = new DockPanel { Margin = new Thickness(0, 8, 0, 0) };
        var vidBtns = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4, Children = { attachVideoBtn, removeVideoBtn } };
        DockPanel.SetDock(vidBtns, Dock.Right);
        vidHeader.Children.Add(vidBtns);
        vidHeader.Children.Add(videoCountText);

        var mediaSection = new Border
        {
            Background = UiHelpers.CardBg,
            BorderBrush = UiHelpers.BorderSubtle,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(8),
            Padding = new Thickness(10),
            Margin = new Thickness(0, 10, 0, 0),
            Child = new StackPanel
            {
                Spacing = 5,
                Children =
                {
                    new TextBlock { Text = "STORE GALLERY & DEMO VIDEO (OPTIONAL)", FontWeight = FontWeight.Bold, FontSize = 12, Foreground = UiHelpers.AccentBrush },
                    new TextBlock { Text = "Uploaded alongside your theme listing on Theme Store (never written into your .zip).", Foreground = UiHelpers.TextMuted, FontSize = 10.5, TextWrapping = TextWrapping.Wrap },
                    trayBorder,
                    shotHeader,
                    shotHostBorder,
                    vidHeader,
                    videoInfoBorder,
                    keepExistingMediaCheck,
                    uploadMeterBorder
                }
            }
        };

        var leftCol = new StackPanel
        {
            Spacing = 3,
            Children =
            {
                UiHelpers.SectionHeader("THEME STORE METADATA"),
                UiHelpers.FieldLabel("Theme Name"), nameBox,
                UiHelpers.FieldLabel("Theme ID (slug)"), idBox,
                UiHelpers.FieldLabel("Author"), authorBox,
                UiHelpers.FieldLabel("Category"), categoryCombo,
                UiHelpers.FieldLabel("Version"), versionBox,
                UiHelpers.FieldLabel("Revision"), revDock,
                UiHelpers.FieldLabel("Min App Version"), minVerBox,
                UiHelpers.FieldLabel("Tags (comma separated)"), tagsBox,
                UiHelpers.FieldLabel("Description"), descBox,
                mediaSection
            }
        };

        var rightCol = new StackPanel
        {
            Spacing = 8,
            Margin = new Thickness(14, 0, 0, 0),
            Children =
            {
                UiHelpers.SectionHeader("INCLUDED COVER (thumbnail.png)"),
                new Border { Background = Brushes.Black, BorderBrush = UiHelpers.BorderSubtle, BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(6), Child = thumbPreview },
                thumbInfoText,
                recaptureBtn,
                UiHelpers.SectionHeader("SAFETY & REFERENCED-ASSET AUDIT"),
                new Border { Background = UiHelpers.CardBg, BorderBrush = UiHelpers.BorderSubtle, BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(6), Padding = new Thickness(10), Child = new StackPanel { Spacing = 6, Children = { auditText, cleanUnusedBtn } } },
                UiHelpers.SectionHeader("CREATOR ACCOUNT"),
                new Border { Background = UiHelpers.CardBg, BorderBrush = UiHelpers.BorderSubtle, BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(6), Padding = new Thickness(10), Child = new DockPanel { Children = { signInBtn, accountText } } }
            }
        };
        DockPanel.SetDock(signInBtn, Dock.Right);

        var cols = new Grid { ColumnDefinitions = new ColumnDefinitions("1.2*,0.8*") };
        cols.Children.Add(leftCol);
        Grid.SetColumn(rightCol, 1);
        cols.Children.Add(rightCol);

        var footerBtns = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, Children = { saveZipBtn, uploadBtn, closeBtn } };
        var footer = new DockPanel { Margin = new Thickness(0, 10, 0, 0) };
        DockPanel.SetDock(footerBtns, Dock.Right);
        footer.Children.Add(footerBtns);
        footer.Children.Add(statusText);

        var root = new Grid { Margin = new Thickness(16), RowDefinitions = new RowDefinitions("*,Auto") };
        root.Children.Add(new ScrollViewer { Content = cols });
        Grid.SetRow(footer, 1);
        root.Children.Add(footer);
        Content = root;

        UpdateThumbPreview();
        ReloadSavedSnapshotsFromTray();
        if (savedSnapshots.Count > 0)
            SelectAllSavedSnapshotsUpToLimit();
        else
            RefreshMediaGalleryUi();
        RefreshAudit();
        RefreshSession();
    }

    private void UpdateThumbPreview()
    {
        try
        {
            using var ms = new MemoryStream(thumbBytes);
            var bmp = new Bitmap(ms);
            thumbPreview.Source = bmp;
            thumbInfoText.Text = $"{bmp.PixelSize.Width} × {bmp.PixelSize.Height} PNG ({StoreMediaHelper.FormatSize(thumbBytes.Length)})";
        }
        catch
        {
            thumbInfoText.Text = "No cover thumbnail captured.";
        }
        UpdateUploadSizeMeter();
    }

    private void ReloadSavedSnapshotsFromTray()
    {
        savedSnapshots = ThemeSnapshotTrayService.ListSnapshots(snapshotThemeId);
        var validIds = new HashSet<string>(savedSnapshots.Select(s => s.Id), StringComparer.OrdinalIgnoreCase);
        foreach (string staleKey in snapshotThumbCache.Keys.Where(k => !validIds.Contains(k)).ToList())
        {
            if (snapshotThumbCache.TryGetValue(staleKey, out var bmp))
            {
                try { bmp.Dispose(); } catch { }
            }
            snapshotThumbCache.Remove(staleKey);
        }
        extraScreenshots.RemoveAll(s => !string.IsNullOrWhiteSpace(s.SourceSnapshotId) && !validIds.Contains(s.SourceSnapshotId));
    }

    private Bitmap? GetOrLoadSnapshotThumb(ThemeSnapshotEntry snap)
    {
        if (snapshotThumbCache.TryGetValue(snap.Id, out var cached))
            return cached;

        byte[]? bytes = ThemeSnapshotTrayService.ReadSnapshotBytes(snapshotThemeId, snap.Id);
        if (bytes == null || bytes.Length == 0) return null;
        try
        {
            using var ms = new MemoryStream(bytes);
            var bmp = Bitmap.DecodeToWidth(ms, 220);
            snapshotThumbCache[snap.Id] = bmp;
            return bmp;
        }
        catch
        {
            return null;
        }
    }

    private int FindSelectedIndexForSnapshot(string snapshotId) =>
        extraScreenshots.FindIndex(s => string.Equals(s.SourceSnapshotId, snapshotId, StringComparison.OrdinalIgnoreCase));

    internal bool ToggleSnapshotSelection(ThemeSnapshotEntry snap, bool include)
    {
        int existingIdx = FindSelectedIndexForSnapshot(snap.Id);
        if (!include)
        {
            if (existingIdx >= 0)
            {
                extraScreenshots.RemoveAt(existingIdx);
                RefreshMediaGalleryUi();
                statusText.Text = $"Excluded snapshot '{snap.Label}' from Store gallery ({extraScreenshots.Count}/{StoreMediaHelper.MaxScreenshotCount}).";
                return true;
            }
            return false;
        }

        if (existingIdx >= 0) return true;
        if (extraScreenshots.Count >= StoreMediaHelper.MaxScreenshotCount)
        {
            statusText.Text = $"Maximum {StoreMediaHelper.MaxScreenshotCount} extra screenshots reached — uncheck or remove one first.";
            return false;
        }

        byte[]? bytes = ThemeSnapshotTrayService.ReadSnapshotBytes(snapshotThemeId, snap.Id);
        if (bytes == null || bytes.Length == 0)
        {
            ReloadSavedSnapshotsFromTray();
            RefreshMediaGalleryUi();
            statusText.Text = $"Snapshot '{snap.Label}' was no longer on disk and was removed from the tray.";
            return false;
        }

        try
        {
            var shot = StoreMediaHelper.PrepareScreenshotFromBytes(bytes, snap.FileName);
            shot.SourceSnapshotId = snap.Id;
            shot.DisplayLabel = snap.Label;
            extraScreenshots.Add(shot);
            RefreshMediaGalleryUi();
            statusText.Text = $"Included '{snap.Label}' as screenshot #{extraScreenshots.Count} ({extraScreenshots.Count}/{StoreMediaHelper.MaxScreenshotCount}).";
            return true;
        }
        catch (Exception ex)
        {
            RefreshSavedSnapshotsTrayUi();
            statusText.Text = $"Could not attach snapshot '{snap.Label}': {ex.Message}";
            return false;
        }
    }

    internal bool PromoteSnapshotToCover(ThemeSnapshotEntry snap)
    {
        byte[]? bytes = ThemeSnapshotTrayService.ReadSnapshotBytes(snapshotThemeId, snap.Id);
        if (bytes == null || bytes.Length == 0)
        {
            ReloadSavedSnapshotsFromTray();
            RefreshMediaGalleryUi();
            statusText.Text = $"Snapshot '{snap.Label}' was no longer on disk.";
            return false;
        }

        thumbBytes = bytes;
        coverSnapshotId = snap.Id;
        UpdateThumbPreview();
        RefreshSavedSnapshotsTrayUi();
        statusText.Text = $"Promoted snapshot '{snap.Label}' as the primary Store cover thumbnail.";
        return true;
    }

    internal int SelectAllSavedSnapshotsUpToLimit()
    {
        int added = 0;
        foreach (var snap in savedSnapshots)
        {
            if (extraScreenshots.Count >= StoreMediaHelper.MaxScreenshotCount) break;
            if (FindSelectedIndexForSnapshot(snap.Id) >= 0) continue;

            byte[]? bytes = ThemeSnapshotTrayService.ReadSnapshotBytes(snapshotThemeId, snap.Id);
            if (bytes == null || bytes.Length == 0) continue;
            try
            {
                var shot = StoreMediaHelper.PrepareScreenshotFromBytes(bytes, snap.FileName);
                shot.SourceSnapshotId = snap.Id;
                shot.DisplayLabel = snap.Label;
                extraScreenshots.Add(shot);
                added++;
            }
            catch { }
        }

        ReloadSavedSnapshotsFromTray();
        RefreshMediaGalleryUi();
        if (added > 0)
            statusText.Text = $"Selected {added} saved snapshot(s) for Store gallery ({extraScreenshots.Count}/{StoreMediaHelper.MaxScreenshotCount}).";
        return added;
    }

    internal int UnselectAllSavedSnapshots()
    {
        int removed = extraScreenshots.RemoveAll(s => !string.IsNullOrWhiteSpace(s.SourceSnapshotId));
        if (removed > 0)
        {
            RefreshMediaGalleryUi();
            statusText.Text = $"Unselected {removed} saved snapshot(s) from Store gallery (files kept in tray).";
        }
        return removed;
    }

    internal void SetPreviewVideoForTest(StoreUploadVideo? video)
    {
        previewVideo = video;
        RefreshMediaGalleryUi();
    }

    private async Task OnClearSnapshotsAsync()
    {
        if (savedSnapshots.Count == 0) return;
        bool ok = await UiHelpers.ConfirmAsync(
            this,
            $"Delete all {savedSnapshots.Count} saved editor snapshot(s) for this theme?\n\n(Any image files you added manually with 'Add Image File...' will remain attached.)",
            "Clear Snapshot Tray");
        if (!ok) return;

        int removed = ThemeSnapshotTrayService.ClearSnapshots(snapshotThemeId);
        foreach (var bmp in snapshotThumbCache.Values) { try { bmp.Dispose(); } catch { } }
        snapshotThumbCache.Clear();
        coverSnapshotId = null;
        extraScreenshots.RemoveAll(s => !string.IsNullOrWhiteSpace(s.SourceSnapshotId));
        ReloadSavedSnapshotsFromTray();
        RefreshMediaGalleryUi();
        statusText.Text = $"Cleared {removed} saved snapshot(s) for this theme.";
    }

    private void RefreshSavedSnapshotsTrayUi()
    {
        int count = savedSnapshots.Count;
        savedSnapshotsHeaderText.Text = $"Saved Editor Snapshots ({count})";
        savedSnapshotsHeaderText.Foreground = count > 0 ? UiHelpers.AccentBrush : UiHelpers.TextMuted;

        bool hasAny = count > 0;
        bool hasSelectedTray = hasAny && extraScreenshots.Any(s => !string.IsNullOrWhiteSpace(s.SourceSnapshotId));
        bool hasUnselected = hasAny && savedSnapshots.Any(s => FindSelectedIndexForSnapshot(s.Id) < 0);
        bool canSelectMore = hasUnselected && extraScreenshots.Count < StoreMediaHelper.MaxScreenshotCount;

        clearSnapshotsBtn.IsVisible = hasAny;
        selectAllSnapshotsBtn.IsVisible = hasAny && (canSelectMore || !hasSelectedTray);
        selectAllSnapshotsBtn.IsEnabled = canSelectMore;
        unselectAllSnapshotsBtn.IsVisible = hasSelectedTray;
        unselectAllSnapshotsBtn.IsEnabled = hasSelectedTray;

        savedSnapshotsHintText.Text = hasAny
            ? $"First {StoreMediaHelper.MaxScreenshotCount} snapshots are auto-selected for upload \u2014 uncheck any you want to skip, or click Cover to promote one as thumbnail.png."
            : "No saved snapshots yet \u2014 use \U0001F4F7 Snap on the editor toolbar to capture Day/Night views & pages as you design.";
        savedSnapshotsHintText.Foreground = hasAny ? UiHelpers.TextPrimary : UiHelpers.TextMuted;

        savedSnapshotsWrap.Children.Clear();
        savedSnapshotsScroll.IsVisible = hasAny;
        if (!hasAny) return;

        bool atCap = extraScreenshots.Count >= StoreMediaHelper.MaxScreenshotCount;
        foreach (var snap in savedSnapshots)
        {
            var capturedSnap = snap;
            int selectedIdx = FindSelectedIndexForSnapshot(snap.Id);
            bool isIncluded = selectedIdx >= 0;
            bool isCover = string.Equals(coverSnapshotId, snap.Id, StringComparison.OrdinalIgnoreCase);

            var img = new Image { Height = 51, Stretch = Stretch.Uniform, Source = GetOrLoadSnapshotThumb(snap) };
            var thumbGrid = new Grid { Height = 51, Background = Brushes.Black, ClipToBounds = true };
            thumbGrid.Children.Add(img);

            if (isIncluded)
            {
                thumbGrid.Children.Add(new Border
                {
                    Background = new SolidColorBrush(Color.Parse("#DD065F46")),
                    BorderBrush = new SolidColorBrush(Color.Parse("#FF10B981")),
                    BorderThickness = new Thickness(1),
                    CornerRadius = new CornerRadius(3),
                    Padding = new Thickness(4, 1),
                    HorizontalAlignment = HorizontalAlignment.Left,
                    VerticalAlignment = VerticalAlignment.Top,
                    Margin = new Thickness(2),
                    Child = new TextBlock { Text = $"#{selectedIdx + 1}", Foreground = Brushes.White, FontSize = 9.5, FontWeight = FontWeight.Bold }
                });
            }

            if (isCover)
            {
                thumbGrid.Children.Add(new Border
                {
                    Background = new SolidColorBrush(Color.Parse("#DD0369A1")),
                    CornerRadius = new CornerRadius(3),
                    Padding = new Thickness(4, 1),
                    HorizontalAlignment = HorizontalAlignment.Right,
                    VerticalAlignment = VerticalAlignment.Top,
                    Margin = new Thickness(2),
                    Child = new TextBlock { Text = "COVER", Foreground = Brushes.White, FontSize = 8.5, FontWeight = FontWeight.Bold }
                });
            }

            var delBtn = new Button
            {
                Content = "\U0001F5D1",
                Padding = new Thickness(5, 2),
                FontSize = 10,
                Margin = new Thickness(3, 0, 0, 0),
                Background = new SolidColorBrush(Color.Parse("#FF451A1A")),
                BorderBrush = new SolidColorBrush(Color.Parse("#FF991B1B")),
                Foreground = Brushes.White
            };
            ToolTip.SetTip(delBtn, $"Delete '{snap.Label}' from snapshot tray");
            delBtn.Click += (_, _) =>
            {
                ThemeSnapshotTrayService.DeleteSnapshot(snapshotThemeId, capturedSnap.Id);
                if (snapshotThumbCache.TryGetValue(capturedSnap.Id, out var oldBmp))
                {
                    try { oldBmp.Dispose(); } catch { }
                    snapshotThumbCache.Remove(capturedSnap.Id);
                }
                if (string.Equals(coverSnapshotId, capturedSnap.Id, StringComparison.OrdinalIgnoreCase))
                    coverSnapshotId = null;
                extraScreenshots.RemoveAll(s => string.Equals(s.SourceSnapshotId, capturedSnap.Id, StringComparison.OrdinalIgnoreCase));
                ReloadSavedSnapshotsFromTray();
                RefreshMediaGalleryUi();
                statusText.Text = $"Deleted snapshot '{capturedSnap.Label}' from tray.";
            };

            var coverBtn = new Button
            {
                Content = isCover ? "Cover \u2713" : "Cover",
                Padding = new Thickness(5, 2),
                FontSize = 9.5,
                Margin = new Thickness(3, 0, 0, 0),
                Background = new SolidColorBrush(Color.Parse(isCover ? "#FF065F46" : "#FF1E3A5F")),
                BorderBrush = new SolidColorBrush(Color.Parse(isCover ? "#FF10B981" : "#FF38BDF8")),
                Foreground = Brushes.White
            };
            ToolTip.SetTip(coverBtn, "Use this snapshot as the primary Store cover thumbnail (thumbnail.png)");
            coverBtn.Click += (_, _) => PromoteSnapshotToCover(capturedSnap);

            var includeChk = new CheckBox
            {
                Content = isIncluded ? "Added" : "Add",
                IsChecked = isIncluded,
                IsEnabled = isIncluded || !atCap,
                Foreground = new SolidColorBrush(Color.Parse(isIncluded ? "#FF34D399" : "#FFCBD5E1")),
                FontSize = 10,
                VerticalAlignment = VerticalAlignment.Center
            };
            ToolTip.SetTip(includeChk, (!isIncluded && atCap)
                ? $"Maximum {StoreMediaHelper.MaxScreenshotCount} extra screenshots reached — uncheck or remove one first."
                : (isIncluded ? "Uncheck to remove from Store upload" : "Check to include in Store gallery"));
            includeChk.IsCheckedChanged += (_, _) => ToggleSnapshotSelection(capturedSnap, includeChk.IsChecked == true);

            var actions = new DockPanel { Margin = new Thickness(0, 3, 0, 0) };
            DockPanel.SetDock(delBtn, Dock.Right);
            DockPanel.SetDock(coverBtn, Dock.Right);
            actions.Children.Add(delBtn);
            actions.Children.Add(coverBtn);
            actions.Children.Add(includeChk);

            var card = new Border
            {
                Width = 152,
                Margin = new Thickness(0, 0, 6, 6),
                Padding = new Thickness(5),
                Background = new SolidColorBrush(Color.Parse(isIncluded ? "#FF0F293A" : "#FF1E293B")),
                BorderBrush = new SolidColorBrush(Color.Parse(isIncluded ? "#FF10B981" : (isCover ? "#FF38BDF8" : "#FF334155"))),
                BorderThickness = new Thickness(isIncluded || isCover ? 1.5 : 1),
                CornerRadius = new CornerRadius(6),
                Child = new StackPanel
                {
                    Spacing = 2,
                    Children =
                    {
                        thumbGrid,
                        new TextBlock { Text = snap.Label, FontSize = 10, FontWeight = FontWeight.SemiBold, Foreground = UiHelpers.TextPrimary, TextTrimming = TextTrimming.CharacterEllipsis },
                        new TextBlock { Text = $"{snap.DimensionsLabel} \u00B7 {snap.FriendlySizeLabel}", FontSize = 9, Foreground = UiHelpers.TextMuted, TextTrimming = TextTrimming.CharacterEllipsis },
                        actions
                    }
                }
            };
            ToolTip.SetTip(card, $"{snap.Label}\n{snap.DimensionsLabel} \u00B7 {snap.FriendlySizeLabel}\nSaved: {snap.CreatedUtc}");
            savedSnapshotsWrap.Children.Add(card);
        }
    }

    private void RefreshMediaGalleryUi()
    {
        RefreshSavedSnapshotsTrayUi();

        screenshotsCountText.Text = $"Selected Store Screenshots ({extraScreenshots.Count} / {StoreMediaHelper.MaxScreenshotCount})";
        bool canAdd = extraScreenshots.Count < StoreMediaHelper.MaxScreenshotCount;
        snapCanvasBtn.IsEnabled = canAdd;
        addScreenshotBtn.IsEnabled = canAdd;

        screenshotsStrip.Children.Clear();
        screenshotsEmptyHint.IsVisible = extraScreenshots.Count == 0;

        for (int i = 0; i < extraScreenshots.Count; i++)
        {
            int idx = i;
            var shot = extraScreenshots[i];
            string displayTitle = !string.IsNullOrWhiteSpace(shot.DisplayLabel) ? shot.DisplayLabel! : shot.FileName;

            var img = new Image { Height = 44, Stretch = Stretch.Uniform };
            try
            {
                using var ms = new MemoryStream(shot.Bytes);
                img.Source = Bitmap.DecodeToWidth(ms, 180);
            }
            catch { }

            var numBadge = new Border
            {
                Background = new SolidColorBrush(Color.Parse("#CC0F172A")),
                CornerRadius = new CornerRadius(3),
                Padding = new Thickness(4, 1),
                HorizontalAlignment = HorizontalAlignment.Left,
                VerticalAlignment = VerticalAlignment.Top,
                Margin = new Thickness(2),
                Child = new TextBlock { Text = $"#{idx + 1}", Foreground = UiHelpers.AccentBrush, FontSize = 9.5, FontWeight = FontWeight.Bold }
            };

            var rmBtn = new Button
            {
                Content = "\u00D7",
                Width = 20,
                Height = 20,
                Padding = new Thickness(0),
                FontSize = 11,
                FontWeight = FontWeight.Bold,
                HorizontalAlignment = HorizontalAlignment.Right,
                VerticalAlignment = VerticalAlignment.Top,
                Margin = new Thickness(2),
                Background = new SolidColorBrush(Color.Parse("#CC7F1D1D")),
                BorderBrush = new SolidColorBrush(Color.Parse("#FFEF4444")),
                Foreground = Brushes.White
            };
            ToolTip.SetTip(rmBtn, $"Remove screenshot #{idx + 1}");
            rmBtn.Click += (_, _) =>
            {
                if (idx >= 0 && idx < extraScreenshots.Count)
                {
                    extraScreenshots.RemoveAt(idx);
                    RefreshMediaGalleryUi();
                    statusText.Text = $"Removed screenshot #{idx + 1}.";
                }
            };

            var thumbBox = new Grid
            {
                Height = 44,
                Background = Brushes.Black,
                ClipToBounds = true,
                Children = { img, numBadge, rmBtn }
            };

            var cardBody = new StackPanel
            {
                Spacing = 2,
                Children =
                {
                    thumbBox,
                    new TextBlock { Text = displayTitle, FontSize = 9.5, FontWeight = FontWeight.SemiBold, Foreground = UiHelpers.TextPrimary, TextTrimming = TextTrimming.CharacterEllipsis },
                    new TextBlock
                    {
                        Text = $"{shot.Width}\u00D7{shot.Height} \u00B7 {StoreMediaHelper.FormatSize(shot.Bytes.Length)}" + (shot.WasResized ? " (resized)" : ""),
                        FontSize = 8.5,
                        Foreground = shot.WasResized ? UiHelpers.AccentBrush : UiHelpers.TextMuted,
                        TextTrimming = TextTrimming.CharacterEllipsis
                    }
                }
            };

            if (extraScreenshots.Count > 1)
            {
                var moveGrid = new Grid { ColumnDefinitions = new ColumnDefinitions("*,4,*"), Margin = new Thickness(0, 2, 0, 0) };
                var leftBtn = new Button
                {
                    Content = "\u25C0",
                    Padding = new Thickness(0, 1),
                    FontSize = 9,
                    HorizontalAlignment = HorizontalAlignment.Stretch,
                    HorizontalContentAlignment = HorizontalAlignment.Center,
                    IsEnabled = idx > 0
                };
                ToolTip.SetTip(leftBtn, "Move earlier in Store gallery order");
                leftBtn.Click += (_, _) =>
                {
                    if (idx > 0 && idx < extraScreenshots.Count)
                    {
                        (extraScreenshots[idx - 1], extraScreenshots[idx]) = (extraScreenshots[idx], extraScreenshots[idx - 1]);
                        RefreshMediaGalleryUi();
                    }
                };
                var rightBtn = new Button
                {
                    Content = "\u25B6",
                    Padding = new Thickness(0, 1),
                    FontSize = 9,
                    HorizontalAlignment = HorizontalAlignment.Stretch,
                    HorizontalContentAlignment = HorizontalAlignment.Center,
                    IsEnabled = idx < extraScreenshots.Count - 1
                };
                ToolTip.SetTip(rightBtn, "Move later in Store gallery order");
                rightBtn.Click += (_, _) =>
                {
                    if (idx >= 0 && idx < extraScreenshots.Count - 1)
                    {
                        (extraScreenshots[idx], extraScreenshots[idx + 1]) = (extraScreenshots[idx + 1], extraScreenshots[idx]);
                        RefreshMediaGalleryUi();
                    }
                };
                moveGrid.Children.Add(leftBtn);
                Grid.SetColumn(rightBtn, 2);
                moveGrid.Children.Add(rightBtn);
                cardBody.Children.Add(moveGrid);
            }

            var card = new Border
            {
                Width = 116,
                Margin = new Thickness(0, 0, 6, 6),
                Padding = new Thickness(4),
                Background = UiHelpers.PanelBg,
                BorderBrush = UiHelpers.BorderSubtle,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(5),
                Child = cardBody
            };
            ToolTip.SetTip(card, shot.WasResized && !string.IsNullOrWhiteSpace(shot.ResizeNote)
                ? $"{displayTitle}\n{shot.ResizeNote}"
                : $"{displayTitle} ({shot.Width}\u00D7{shot.Height}, {StoreMediaHelper.FormatSize(shot.Bytes.Length)})");

            screenshotsStrip.Children.Add(card);
        }

        if (previewVideo == null)
        {
            videoCountText.Text = "Demo Video (0 / 1)";
            removeVideoBtn.IsVisible = false;
            attachVideoBtn.Content = "Attach Video / GIF...";
            videoInfoBorder.BorderBrush = UiHelpers.BorderSubtle;
            videoSummaryText.Foreground = UiHelpers.TextMuted;
            videoSummaryText.Text = "No demo video attached (.mp4/.mov H.264/HEVC or animated .gif, 0.5–15s, ≤20 MB — server strips audio & optimizes to KitKat MP4).";
            videoStatusNoteText.IsVisible = false;
        }
        else
        {
            videoCountText.Text = "Demo Video (1 / 1)";
            removeVideoBtn.IsVisible = true;
            attachVideoBtn.Content = "Replace Video / GIF...";
            videoInfoBorder.BorderBrush = new SolidColorBrush(Color.Parse(previewVideo.WillServerNormalize ? "#FF38BDF8" : "#FF10B981"));
            videoSummaryText.Foreground = UiHelpers.TextPrimary;
            string codecInfo = previewVideo.IsGif
                ? "Animated GIF"
                : $"{previewVideo.Codec.ToUpperInvariant()}" + (previewVideo.HasAudio ? " + audio" : " (silent)");
            videoSummaryText.Text =
                $"{previewVideo.FileName} — {previewVideo.Width}×{previewVideo.Height} · {StoreMediaHelper.FormatDuration(previewVideo.DurationMs)} · {StoreMediaHelper.FormatSize(previewVideo.Bytes.Length)} · {codecInfo}";
            videoStatusNoteText.Text = previewVideo.StatusNote;
            videoStatusNoteText.Foreground = new SolidColorBrush(Color.Parse(previewVideo.WillServerNormalize ? "#FF7DD3FC" : "#FF34D399"));
            videoStatusNoteText.IsVisible = true;
        }

        uploadBtn.Content = BuildUploadButtonLabel();
        UpdateUploadSizeMeter();
    }

    private string BuildUploadButtonLabel()
    {
        int shotCount = extraScreenshots.Count;
        bool hasVideo = previewVideo != null;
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
        bool keep = keepExistingMediaCheck.IsChecked == true;
        if (extraScreenshots.Count == 0 && previewVideo == null && !keep)
            return null;

        var payload = new StoreUploadMediaPayload
        {
            KeepExistingMedia = keep,
            PreviewVideo = previewVideo
        };
        payload.Screenshots.AddRange(extraScreenshots);
        return payload;
    }

    private void UpdateUploadSizeMeter()
    {
        long estPkg = (lastAudit?.TotalBytes ?? 0) + thumbBytes.Length + 8192;
        long thumbLen = thumbBytes?.Length ?? 0;
        long shotsLen = extraScreenshots.Sum(s => (long)s.Bytes.Length);
        long vidLen = previewVideo?.Bytes.Length ?? 0;
        long totalEst = estPkg + thumbLen + shotsLen + vidLen;

        double mb = totalEst / (1024.0 * 1024.0);
        double maxMb = StoreMediaHelper.MaxCombinedUploadBytes / (1024.0 * 1024.0);
        exceedsUploadLimit = totalEst >= StoreMediaHelper.MaxCombinedUploadBytes;

        uploadMeterBar.Maximum = maxMb;
        uploadMeterBar.Value = Math.Min(maxMb, mb);
        uploadMeterTotalText.Text = $"{mb:0.0} / {maxMb:0.0} MB";

        var parts = new List<string>
        {
            $"Pkg ~{StoreMediaHelper.FormatSize(estPkg)}",
            $"Cover {StoreMediaHelper.FormatSize(thumbLen)}"
        };
        if (extraScreenshots.Count > 0) parts.Add($"{extraScreenshots.Count} shot(s) {StoreMediaHelper.FormatSize(shotsLen)}");
        if (previewVideo != null) parts.Add($"Video {StoreMediaHelper.FormatSize(vidLen)}");

        if (exceedsUploadLimit)
        {
            uploadMeterBorder.BorderBrush = new SolidColorBrush(Color.Parse("#FFEF4444"));
            uploadMeterBar.Foreground = new SolidColorBrush(Color.Parse("#FFEF4444"));
            uploadMeterTotalText.Foreground = new SolidColorBrush(Color.Parse("#FFFCA5A5"));
            uploadMeterBreakdownText.Foreground = new SolidColorBrush(Color.Parse("#FFFCA5A5"));
            uploadMeterBreakdownText.Text = $"BLOCKED: Estimated upload ({StoreMediaHelper.FormatSize(totalEst)}) exceeds 95 MB Cloudflare cap! Remove or trim extra media.";
        }
        else if (mb >= maxMb * 0.80)
        {
            uploadMeterBorder.BorderBrush = new SolidColorBrush(Color.Parse("#FFF59E0B"));
            uploadMeterBar.Foreground = new SolidColorBrush(Color.Parse("#FFF59E0B"));
            uploadMeterTotalText.Foreground = new SolidColorBrush(Color.Parse("#FFFCD34D"));
            uploadMeterBreakdownText.Foreground = UiHelpers.TextPrimary;
            uploadMeterBreakdownText.Text = string.Join(" + ", parts);
        }
        else
        {
            uploadMeterBorder.BorderBrush = UiHelpers.BorderSubtle;
            uploadMeterBar.Foreground = new SolidColorBrush(Color.Parse("#FF10B981"));
            uploadMeterTotalText.Foreground = UiHelpers.AccentBrush;
            uploadMeterBreakdownText.Foreground = UiHelpers.TextMuted;
            uploadMeterBreakdownText.Text = string.Join(" + ", parts);
        }

        if (lastAudit != null)
            uploadBtn.IsEnabled = lastAudit.IsSafe && !exceedsUploadLimit;
    }

    private async Task OnSnapCanvasScreenshotAsync()
    {
        if (extraScreenshots.Count >= StoreMediaHelper.MaxScreenshotCount) return;
        try
        {
            byte[] png = snapCanvasFn();
            var shot = StoreMediaHelper.PrepareScreenshotFromBytes(png, $"canvas_shot_{extraScreenshots.Count + 1}.png");
            shot.DisplayLabel = $"Canvas Snap #{extraScreenshots.Count + 1}";
            extraScreenshots.Add(shot);
            RefreshMediaGalleryUi();
            statusText.Text = $"Snapped canvas screenshot #{extraScreenshots.Count} ({shot.Width}×{shot.Height}, {StoreMediaHelper.FormatSize(shot.Bytes.Length)}).";
        }
        catch (Exception ex)
        {
            await UiHelpers.ShowMessageAsync(this, "Could not snap canvas screenshot:\n\n" + ex.Message, "Canvas Snapshot Error");
        }
    }

    private async Task OnAddScreenshotFilesAsync()
    {
        if (extraScreenshots.Count >= StoreMediaHelper.MaxScreenshotCount) return;
        var files = await UiHelpers.PickOpenFilesAsync(this, "Select Extra Store Screenshot(s)", "PNG & JPEG Images", "*.png", "*.jpg", "*.jpeg");
        if (files.Count == 0) return;

        int added = 0;
        var notes = new List<string>();
        var errors = new List<string>();
        foreach (string file in files)
        {
            if (extraScreenshots.Count >= StoreMediaHelper.MaxScreenshotCount)
            {
                errors.Add($"Skipped '{Path.GetFileName(file)}' (max {StoreMediaHelper.MaxScreenshotCount} screenshots reached).");
                continue;
            }
            try
            {
                var shot = StoreMediaHelper.PrepareScreenshotFromFile(file);
                extraScreenshots.Add(shot);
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
            statusText.Text = notes.Count > 0
                ? $"Added {added} screenshot(s) — {notes[0]}"
                : $"Added {added} extra screenshot(s) ({extraScreenshots.Count}/{StoreMediaHelper.MaxScreenshotCount}).";
        }

        if (errors.Count > 0)
            await UiHelpers.ShowMessageAsync(this, "Some images could not be attached:\n\n- " + string.Join("\n- ", errors), "Screenshot Validation");
    }

    private async Task OnAttachVideoAsync()
    {
        string? file = await UiHelpers.PickOpenFileAsync(this, "Select Demo Video or Animated GIF", "MP4, MOV & GIF", "*.mp4", "*.mov", "*.gif");
        if (string.IsNullOrWhiteSpace(file)) return;

        try
        {
            var check = StoreMediaHelper.ValidatePreviewVideoFile(file);
            if (!check.IsValid)
            {
                await UiHelpers.ShowMessageAsync(this, check.Error ?? "This video cannot be attached.", "Demo Video Not Accepted");
                return;
            }

            previewVideo = StoreMediaHelper.CreateUploadVideoFromFile(file);
            RefreshMediaGalleryUi();
            statusText.Text = $"Attached demo video '{previewVideo.FileName}' — {previewVideo.StatusNote}";
        }
        catch (Exception ex)
        {
            await UiHelpers.ShowMessageAsync(this, "Could not inspect demo video:\n\n" + ex.Message, "Demo Video Error");
        }
    }

    private void ApplyMetadataToPack()
    {
        pack.Name = string.IsNullOrWhiteSpace(nameBox.Text) ? pack.Name : nameBox.Text.Trim();
        pack.Id = PackWorkspaceService.SanitizeId(string.IsNullOrWhiteSpace(idBox.Text) ? pack.Id : idBox.Text);
        pack.Author = string.IsNullOrWhiteSpace(authorBox.Text) ? pack.Author : authorBox.Text.Trim();
        pack.Category = categoryCombo.SelectedItem as string ?? pack.Category;
        pack.Version = string.IsNullOrWhiteSpace(versionBox.Text) ? "1.0.0" : versionBox.Text.Trim();
        pack.Revision = int.TryParse(revisionBox.Text, out int rev) && rev > 0 ? rev : 1;
        pack.MinAppVersion = string.IsNullOrWhiteSpace(minVerBox.Text) ? PresetCatalog.DefaultMinAppVersion : minVerBox.Text.Trim();
        pack.Description = (descBox.Text ?? "").Trim();
        ThemePackageService.StampPackDatesForRelease(pack);
        savePackFn(pack);
        MetadataModified = true;
    }

    private void RefreshAudit()
    {
        lastAudit = ThemePackageService.AuditWorkspaceTheme(pack, workspaceDir);
        string summary = lastAudit.IsSafe
            ? $"Safe: {lastAudit.IncludedFiles.Count} referenced asset(s) ({lastAudit.TotalBytes / 1024.0:0.#} KB)"
            : ("Blocked: " + string.Join("; ", lastAudit.Errors.Concat(lastAudit.RejectedFiles)));
        if (lastAudit.ExcludedUnusedFiles.Count > 0)
            summary += $"\nExcluded unused: {lastAudit.ExcludedUnusedFiles.Count} file(s) ({lastAudit.ExcludedUnusedBytes / 1024.0:0.#} KB)";
        auditText.Text = summary;
        auditText.Foreground = new SolidColorBrush(Color.Parse(lastAudit.IsSafe ? "#FF34D399" : "#FFF87171"));
        cleanUnusedBtn.IsVisible = lastAudit.ExcludedUnusedFiles.Count > 0;
        saveZipBtn.IsEnabled = lastAudit.IsSafe;
        UpdateUploadSizeMeter();
    }

    private void RefreshSession()
    {
        currentSession = StoreAuthStorage.LoadSession(ThemeStoreClient.DefaultBaseUrl);
        accountText.Text = currentSession != null ? $"Signed in as @{currentSession.Username}" : "Not signed in";
    }

    private async Task OnCleanUnusedAsync()
    {
        if (!await UiHelpers.ConfirmAsync(this, "Delete unreferenced custom files from your workspace folder? (Built-in icons are kept.)", "Clean Unused")) return;
        var (cnt, bytes) = PackWorkspaceService.CleanUnusedWorkspaceAssets(pack, workspaceDir);
        RefreshAudit();
        await UiHelpers.ShowMessageAsync(this, $"Removed {cnt} unused file(s) ({bytes / 1024.0:0.#} KB).", "Workspace Cleaned");
    }

    private async Task OnSignInAsync()
    {
        var dlg = new StoreAuthDialog(ThemeStoreClient.DefaultBaseUrl);
        await dlg.ShowDialog(this);
        if (dlg.Accepted) RefreshSession();
    }

    private async Task OnSaveSafeZipAsync()
    {
        ApplyMetadataToPack();
        string? outZip = await UiHelpers.PickSaveFileAsync(this, "Save Safe Theme Package (.zip)", $"{pack.Id}-v{pack.Version}.zip", "zip", "Gen5W Theme Package", "*.zip");
        if (string.IsNullOrWhiteSpace(outZip)) return;
        try
        {
            var res = ThemePackageService.BuildSingleThemeZip(pack, workspaceDir, thumbBytes, outZip);
            await UiHelpers.ShowMessageAsync(this, $"Built verified theme package ({res.Manifest.Files.Count} files)\nSHA-256: {res.PackageSha256[..16]}...", "Package Built");
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Package Error"); }
    }

    private async Task OnUploadAsync()
    {
        if (exceedsUploadLimit)
        {
            await UiHelpers.ShowMessageAsync(this,
                "Combined upload exceeds the 95 MB Cloudflare limit. Please remove or trim extra media before uploading.",
                "Upload Too Large");
            return;
        }

        if (currentSession == null || string.IsNullOrWhiteSpace(currentSession.Token))
        {
            await OnSignInAsync();
            if (currentSession == null) return;
        }
        ApplyMetadataToPack();
        RefreshAudit();
        if (lastAudit == null || !lastAudit.IsSafe) return;

        string tmpZip = Path.Combine(Path.GetTempPath(), $"gen5w_upload_{Guid.NewGuid():N}.zip");
        uploadBtn.IsEnabled = false;
        saveZipBtn.IsEnabled = false;
        statusText.Text = previewVideo?.WillServerNormalize == true
            ? "Building verified ZIP & uploading (server will auto-optimize demo video)..."
            : "Building verified ZIP & uploading to Theme Store...";
        try
        {
            var built = ThemePackageService.BuildSingleThemeZip(pack, workspaceDir, thumbBytes, tmpZip);
            var mediaPayload = BuildMediaPayloadOrNull();
            long actualZipBytes = new FileInfo(built.ZipPath).Length;
            if (!StoreMediaHelper.ValidateCombinedUploadSize(actualZipBytes, thumbBytes.Length, mediaPayload, out _, out string? limitErr))
            {
                await UiHelpers.ShowMessageAsync(this, limitErr!, "Upload Too Large (>95 MB)");
                statusText.Text = "Blocked: combined upload exceeded 95 MB Cloudflare cap.";
                return;
            }

            var res = await ThemeStoreClient.UploadThemeAsync(
                ThemeStoreClient.DefaultBaseUrl,
                built.ZipPath,
                thumbBytes,
                built.Manifest,
                currentSession.Token,
                mediaPayload);

            var msg = new StringBuilder();
            msg.AppendLine($"Uploaded '{res.Theme?.Name ?? pack.Name}' to Theme Store!");
            if (res.Theme?.Screenshots is { Count: > 0 } uploadedShots)
                msg.AppendLine($"Store Screenshots: {uploadedShots.Count} photo(s)");
            if (res.Theme?.PreviewVideo is { } pv)
                msg.AppendLine($"Demo Video (server-ready): {pv.FriendlySummaryLabel}");

            await UiHelpers.ShowMessageAsync(this, msg.ToString().TrimEnd(), "Upload Complete");
            Close();
        }
        catch (Exception ex)
        {
            statusText.Text = "Upload failed.";
            await UiHelpers.ShowMessageAsync(this, ex.Message, "Upload Error");
        }
        finally
        {
            uploadBtn.IsEnabled = lastAudit?.IsSafe == true && !exceedsUploadLimit;
            saveZipBtn.IsEnabled = lastAudit?.IsSafe == true;
            try { if (File.Exists(tmpZip)) File.Delete(tmpZip); } catch { }
        }
    }
}
