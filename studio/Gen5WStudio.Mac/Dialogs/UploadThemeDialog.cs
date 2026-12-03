using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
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
    private readonly string workspaceDir;
    private readonly Func<byte[]> captureThumbFn;
    private readonly Func<ThemePackModel, bool> savePackFn;
    private byte[] thumbBytes;
    private StoredStoreSession? currentSession;

    private readonly TextBox nameBox = new();
    private readonly TextBox idBox = new();
    private readonly TextBox authorBox = new();
    private readonly ComboBox categoryCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly TextBox versionBox = new();
    private readonly TextBox revisionBox = new();
    private readonly TextBox minVerBox = new();
    private readonly TextBox tagsBox = new();
    private readonly TextBox descBox = new() { AcceptsReturn = true, Height = 70, TextWrapping = TextWrapping.Wrap };
    private readonly Image thumbPreview = new() { Stretch = Stretch.Uniform, Height = 135 };
    private readonly TextBlock auditText = new() { TextWrapping = TextWrapping.Wrap, FontSize = 11.5 };
    private readonly TextBlock accountText = new() { FontSize = 12 };
    private readonly Button cleanUnusedBtn;
    private readonly Button uploadBtn;
    private readonly Button saveZipBtn;
    private readonly Button signInBtn;

    public bool MetadataModified { get; private set; }

    public UploadThemeDialog(
        ThemePackModel pack,
        string workspaceDir,
        byte[] initialThumbnailPng,
        Func<byte[]> captureThumbFn,
        Func<ThemePackModel, bool> savePackFn)
    {
        this.pack = pack;
        this.workspaceDir = workspaceDir;
        this.thumbBytes = initialThumbnailPng;
        this.captureThumbFn = captureThumbFn;
        this.savePackFn = savePackFn;

        Title = "Package & Upload Theme to Online Store";
        Width = 760;
        Height = 700;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;

        nameBox.Text = pack.Name;
        idBox.Text = pack.Id;
        authorBox.Text = pack.Author;
        versionBox.Text = pack.Version;
        revisionBox.Text = Math.Max(1, pack.Revision).ToString();
        minVerBox.Text = string.IsNullOrWhiteSpace(pack.MinAppVersion) ? PresetCatalog.DefaultMinAppVersion : pack.MinAppVersion;
        descBox.Text = pack.Description ?? "";
        var cats = ThemeStoreClient.LastServerCategories ?? PresetCatalog.ThemeCategories;
        foreach (string c in cats) categoryCombo.Items.Add(c);
        categoryCombo.SelectedItem = cats.FirstOrDefault(c => c.Equals(pack.Category, StringComparison.OrdinalIgnoreCase)) ?? cats.FirstOrDefault();

        UpdateThumbPreview();

        var recaptureBtn = UiHelpers.StyledButton("Re-capture Preview");
        recaptureBtn.Click += (_, _) => { thumbBytes = captureThumbFn(); UpdateThumbPreview(); };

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

        var leftCol = new StackPanel
        {
            Spacing = 4,
            Children =
            {
                UiHelpers.FieldLabel("Theme Name"), nameBox,
                UiHelpers.FieldLabel("Theme ID (slug)"), idBox,
                UiHelpers.FieldLabel("Author"), authorBox,
                UiHelpers.FieldLabel("Category"), categoryCombo,
                UiHelpers.FieldLabel("Version"), versionBox,
                UiHelpers.FieldLabel("Revision"), revisionBox,
                UiHelpers.FieldLabel("Min App Version"), minVerBox,
                UiHelpers.FieldLabel("Tags (comma separated)"), tagsBox,
                UiHelpers.FieldLabel("Description"), descBox
            }
        };

        var rightCol = new StackPanel
        {
            Spacing = 8,
            Margin = new Thickness(14, 0, 0, 0),
            Children =
            {
                UiHelpers.SectionHeader("PREVIEW & REFERENCED-ASSET AUDIT"),
                new Border { Background = Brushes.Black, BorderBrush = UiHelpers.BorderSubtle, BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(6), Child = thumbPreview },
                recaptureBtn,
                new Border { Background = UiHelpers.CardBg, BorderBrush = UiHelpers.BorderSubtle, BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(6), Padding = new Thickness(10), Child = new StackPanel { Spacing = 6, Children = { auditText, cleanUnusedBtn } } },
                new Border { Background = UiHelpers.CardBg, BorderBrush = UiHelpers.BorderSubtle, BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(6), Padding = new Thickness(10), Child = new DockPanel { Children = { signInBtn, accountText } } }
            }
        };
        DockPanel.SetDock(signInBtn, Dock.Right);

        var cols = new Grid { ColumnDefinitions = new ColumnDefinitions("*,*") };
        cols.Children.Add(leftCol);
        Grid.SetColumn(rightCol, 1);
        cols.Children.Add(rightCol);

        var footer = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Spacing = 8, Margin = new Thickness(0, 10, 0, 0), Children = { saveZipBtn, uploadBtn, closeBtn } };

        var root = new Grid { Margin = new Thickness(16), RowDefinitions = new RowDefinitions("*,Auto") };
        root.Children.Add(new ScrollViewer { Content = cols });
        Grid.SetRow(footer, 1);
        root.Children.Add(footer);
        Content = root;

        RefreshAudit();
        RefreshSession();
    }

    private void UpdateThumbPreview()
    {
        try
        {
            using var ms = new MemoryStream(thumbBytes);
            thumbPreview.Source = new Bitmap(ms);
        }
        catch { }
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
        var audit = ThemePackageService.AuditWorkspaceTheme(pack, workspaceDir);
        string summary = audit.IsSafe
            ? $"Safe: {audit.IncludedFiles.Count} referenced asset(s) ({audit.TotalBytes / 1024.0:0.#} KB)"
            : ("Blocked: " + string.Join("; ", audit.Errors.Concat(audit.RejectedFiles)));
        if (audit.ExcludedUnusedFiles.Count > 0)
            summary += $"\nExcluded unused: {audit.ExcludedUnusedFiles.Count} file(s) ({audit.ExcludedUnusedBytes / 1024.0:0.#} KB)";
        auditText.Text = summary;
        auditText.Foreground = new SolidColorBrush(Color.Parse(audit.IsSafe ? "#FF34D399" : "#FFF87171"));
        cleanUnusedBtn.IsVisible = audit.ExcludedUnusedFiles.Count > 0;
    }

    private void RefreshSession()
    {
        currentSession = StoreAuthStorage.LoadSession(ThemeStoreClient.DefaultBaseUrl);
        accountText.Text = currentSession != null ? $"Signed in as {currentSession.Username}" : "Not signed in";
    }

    private async System.Threading.Tasks.Task OnCleanUnusedAsync()
    {
        if (!await UiHelpers.ConfirmAsync(this, "Delete unreferenced custom files from your workspace folder? (Built-in icons are kept.)", "Clean Unused")) return;
        var (cnt, bytes) = PackWorkspaceService.CleanUnusedWorkspaceAssets(pack, workspaceDir);
        RefreshAudit();
        await UiHelpers.ShowMessageAsync(this, $"Removed {cnt} unused file(s) ({bytes / 1024.0:0.#} KB).", "Workspace Cleaned");
    }

    private async System.Threading.Tasks.Task OnSignInAsync()
    {
        var dlg = new StoreAuthDialog(ThemeStoreClient.DefaultBaseUrl);
        await dlg.ShowDialog(this);
        if (dlg.Accepted) RefreshSession();
    }

    private async System.Threading.Tasks.Task OnSaveSafeZipAsync()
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

    private async System.Threading.Tasks.Task OnUploadAsync()
    {
        if (currentSession == null || string.IsNullOrWhiteSpace(currentSession.Token))
        {
            await OnSignInAsync();
            if (currentSession == null) return;
        }
        ApplyMetadataToPack();
        string tmpZip = Path.Combine(Path.GetTempPath(), $"gen5w_upload_{Guid.NewGuid():N}.zip");
        uploadBtn.IsEnabled = false;
        try
        {
            var built = ThemePackageService.BuildSingleThemeZip(pack, workspaceDir, thumbBytes, tmpZip);
            var res = await ThemeStoreClient.UploadThemeAsync(ThemeStoreClient.DefaultBaseUrl, built.ZipPath, thumbBytes, built.Manifest, currentSession.Token);
            await UiHelpers.ShowMessageAsync(this, $"Uploaded '{res.Theme?.Name ?? pack.Name}' to Theme Store!", "Upload Complete");
            Close();
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Upload Error"); }
        finally
        {
            uploadBtn.IsEnabled = true;
            try { if (File.Exists(tmpZip)) File.Delete(tmpZip); } catch { }
        }
    }
}
