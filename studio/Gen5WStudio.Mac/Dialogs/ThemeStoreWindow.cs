using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Gen5WStudio.Models;
using Gen5WStudio.Services;

namespace Gen5WStudio;

public sealed class ThemeStoreWindow : Window
{
    private readonly PackWorkspaceService workspace;
    private readonly Func<bool>? openUploadModalFn;
    private readonly bool canUploadActive;
    private readonly Dictionary<string, byte[]> thumbCache = new();
    private StoredStoreSession? currentSession;
    private List<StoreThemeListing> currentListings = new();

    private readonly TextBox searchBox = new() { Watermark = "Search themes, authors, tags...", Width = 240 };
    private readonly ComboBox categoryCombo = new() { Width = 170 };
    private readonly ComboBox sortCombo = new() { Width = 130 };
    private readonly CheckBox myUploadsCheck = new() { Content = "My Uploads", IsEnabled = false };
    private readonly TextBlock statusText = new() { Foreground = UiHelpers.TextMuted, FontSize = 12 };
    private readonly WrapPanel cardsPanel = new() { Orientation = Orientation.Horizontal };
    private readonly Button accountBtn;

    public string? InstalledThemeDir { get; private set; }
    public bool Accepted { get; private set; }

    public ThemeStoreWindow(PackWorkspaceService workspace, Func<bool>? openUploadModalFn = null, bool canUploadActiveTheme = false)
    {
        this.workspace = workspace;
        this.openUploadModalFn = openUploadModalFn;
        this.canUploadActive = canUploadActiveTheme;

        Title = "Gen5W Theme Store (market.ioniqthemes.com)";
        Width = 1040;
        Height = 700;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;

        categoryCombo.Items.Add("All Categories");
        foreach (string c in PresetCatalog.ThemeCategories) categoryCombo.Items.Add(c);
        categoryCombo.SelectedIndex = 0;

        sortCombo.Items.Add("Newest");
        sortCombo.Items.Add("Most Downloaded");
        sortCombo.SelectedIndex = 0;

        var searchBtn = UiHelpers.StyledButton("Search", "#FF1E3A8A", "#FF3B82F6");
        searchBtn.Click += async (_, _) => await LoadCatalogAsync();
        categoryCombo.SelectionChanged += async (_, _) => await LoadCatalogAsync();
        sortCombo.SelectionChanged += async (_, _) => await LoadCatalogAsync();
        myUploadsCheck.IsCheckedChanged += async (_, _) => await LoadCatalogAsync();

        accountBtn = UiHelpers.StyledButton("Sign In");
        accountBtn.Click += async (_, _) => await OnAccountClickAsync();

        var uploadBtn = UiHelpers.StyledButton("Upload Active Theme", "#FF065F46", "#FF10B981");
        uploadBtn.IsEnabled = canUploadActive && openUploadModalFn != null;
        uploadBtn.Click += async (_, _) =>
        {
            if (openUploadModalFn?.Invoke() == true) await LoadCatalogAsync();
        };

        var closeBtn = UiHelpers.StyledButton("Close");
        closeBtn.Click += (_, _) => Close();

        var toolbar = new WrapPanel
        {
            Margin = new Thickness(0, 0, 0, 10),
            Children = { searchBox, searchBtn, categoryCombo, sortCombo, myUploadsCheck, accountBtn, uploadBtn }
        };

        var grid = new Grid { Margin = new Thickness(16), RowDefinitions = new RowDefinitions("Auto,Auto,*,Auto") };
        grid.Children.Add(new StackPanel
        {
            Margin = new Thickness(0, 0, 0, 8),
            Children =
            {
                new TextBlock { Text = "ONLINE THEME STORE", FontSize = 16, FontWeight = FontWeight.Bold, Foreground = UiHelpers.AccentBrush },
                new TextBlock { Text = "Browse, preview, and install community ThemePack v2 themes from market.ioniqthemes.com", Foreground = UiHelpers.TextMuted, FontSize = 12 }
            }
        });
        Grid.SetRow(toolbar, 1); grid.Children.Add(toolbar);
        var scroll = new ScrollViewer { Content = cardsPanel };
        Grid.SetRow(scroll, 2); grid.Children.Add(scroll);
        var footer = new DockPanel { Margin = new Thickness(0, 8, 0, 0) };
        DockPanel.SetDock(closeBtn, Dock.Right);
        footer.Children.Add(closeBtn);
        footer.Children.Add(statusText);
        Grid.SetRow(footer, 3); grid.Children.Add(footer);
        Content = grid;

        RefreshSession();
        Opened += async (_, _) => await LoadCatalogAsync();
    }

    private void RefreshSession()
    {
        currentSession = StoreAuthStorage.LoadSession(ThemeStoreClient.DefaultBaseUrl);
        accountBtn.Content = currentSession != null ? $"Account: {currentSession.Username}" : "Sign In";
        myUploadsCheck.IsEnabled = currentSession != null;
        if (currentSession == null) myUploadsCheck.IsChecked = false;
    }

    private async Task OnAccountClickAsync()
    {
        if (currentSession != null)
        {
            if (await UiHelpers.ConfirmAsync(this, $"Signed in as {currentSession.Username}. Sign out?", "Account"))
            {
                StoreAuthStorage.ClearSession(ThemeStoreClient.DefaultBaseUrl);
                RefreshSession();
                await LoadCatalogAsync();
            }
            return;
        }
        var dlg = new StoreAuthDialog(ThemeStoreClient.DefaultBaseUrl);
        await dlg.ShowDialog(this);
        if (dlg.Accepted) { RefreshSession(); await LoadCatalogAsync(); }
    }

    private async Task LoadCatalogAsync()
    {
        statusText.Text = "Loading themes from market.ioniqthemes.com...";
        try
        {
            string? cat = categoryCombo.SelectedItem as string;
            if (string.Equals(cat, "All Categories", StringComparison.OrdinalIgnoreCase)) cat = null;
            string sort = sortCombo.SelectedIndex == 1 ? "downloads" : "newest";
            var res = await ThemeStoreClient.FetchCatalogAsync(
                ThemeStoreClient.DefaultBaseUrl,
                cat,
                searchBox.Text,
                currentSession?.Token);

            currentListings = res.Themes ?? new List<StoreThemeListing>();
            if (myUploadsCheck.IsChecked == true)
                currentListings = currentListings.Where(t => t.IsOwnedByCurrentUser).ToList();
            if (sortCombo.SelectedIndex == 1)
                currentListings = currentListings.OrderByDescending(t => t.Downloads).ToList();
            RenderCards();
            statusText.Text = $"Showing {currentListings.Count} theme(s)";
        }
        catch (Exception ex)
        {
            statusText.Text = "Could not load Theme Store: " + ex.Message;
        }
    }

    private void RenderCards()
    {
        cardsPanel.Children.Clear();
        foreach (var t in currentListings)
        {
            var thumbImg = new Image { Width = 290, Height = 108, Stretch = Stretch.UniformToFill };
            if (!string.IsNullOrWhiteSpace(t.ThumbnailUrl) && thumbCache.TryGetValue(t.ThumbnailUrl, out var cached))
            {
                try { using var ms = new MemoryStream(cached); thumbImg.Source = new Bitmap(ms); } catch { }
            }
            else if (!string.IsNullOrWhiteSpace(t.ThumbnailUrl))
            {
                _ = LoadThumbAsync(t.ThumbnailUrl, thumbImg);
            }

            var thumbStage = new Grid { Children = { thumbImg } };
            if (t.HasExtraMedia)
            {
                var mediaPills = new StackPanel
                {
                    Orientation = Orientation.Horizontal,
                    Spacing = 4,
                    HorizontalAlignment = HorizontalAlignment.Left,
                    VerticalAlignment = VerticalAlignment.Top,
                    Margin = new Thickness(5)
                };
                if (t.HasPreviewVideo)
                {
                    mediaPills.Children.Add(new Border
                    {
                        Background = new SolidColorBrush(Color.Parse("#CC4338CA")),
                        BorderBrush = new SolidColorBrush(Color.Parse("#FF818CF8")),
                        BorderThickness = new Thickness(1),
                        CornerRadius = new CornerRadius(4),
                        Padding = new Thickness(6, 2),
                        Child = new TextBlock { Text = t.VideoBadgeLabel, Foreground = Brushes.White, FontSize = 10, FontWeight = FontWeight.Bold }
                    });
                }
                if (t.HasScreenshots)
                {
                    mediaPills.Children.Add(new Border
                    {
                        Background = new SolidColorBrush(Color.Parse("#CC0F172A")),
                        BorderBrush = new SolidColorBrush(Color.Parse("#FF38BDF8")),
                        BorderThickness = new Thickness(1),
                        CornerRadius = new CornerRadius(4),
                        Padding = new Thickness(6, 2),
                        Child = new TextBlock { Text = t.ExtraPhotosBadgeLabel, Foreground = new SolidColorBrush(Color.Parse("#FFE0F2FE")), FontSize = 10, FontWeight = FontWeight.SemiBold }
                    });
                }
                thumbStage.Children.Add(mediaPills);
            }

            var openBtn = UiHelpers.StyledButton("Preview / Install", "#FF1E3A8A", "#FF3B82F6");
            openBtn.Click += async (_, _) => await OpenDetailAsync(t);

            var card = new Border
            {
                Width = 310,
                Margin = new Thickness(0, 0, 12, 12),
                Padding = new Thickness(10),
                Background = UiHelpers.CardBg,
                BorderBrush = UiHelpers.BorderSubtle,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(8),
                Child = new StackPanel
                {
                    Spacing = 6,
                    Children =
                    {
                        new Border { Background = Brushes.Black, CornerRadius = new CornerRadius(4), ClipToBounds = true, Height = 108, Child = thumbStage },
                        new TextBlock { Text = string.IsNullOrWhiteSpace(t.Name) ? t.Id : t.Name, FontWeight = FontWeight.Bold, FontSize = 14, Foreground = UiHelpers.TextPrimary },
                        new TextBlock { Text = $"by {t.Author} \u2022 {t.Category} \u2022 v{t.Version}", Foreground = UiHelpers.TextMuted, FontSize = 11.5 },
                        openBtn
                    }
                }
            };
            cardsPanel.Children.Add(card);
        }
    }

    private async Task LoadThumbAsync(string url, Image target)
    {
        try
        {
            byte[] bytes = await ThemeStoreClient.DownloadThumbnailAsync(url);
            thumbCache[url] = bytes;
            using var ms = new MemoryStream(bytes);
            target.Source = new Bitmap(ms);
        }
        catch { }
    }

    private async Task OpenDetailAsync(StoreThemeListing listing)
    {
        thumbCache.TryGetValue(listing.ThumbnailUrl ?? "", out byte[]? cached);
        var dlg = new ThemeDetailDialog(
            listing,
            cached,
            onInstallAsync: async (item, btn) =>
            {
                if (string.IsNullOrWhiteSpace(item.DownloadUrl)) return false;
                btn.IsEnabled = false;
                try
                {
                    byte[] zipBytes = await ThemeStoreClient.DownloadPackageAsync(item.DownloadUrl);
                    var entry = workspace.StageSingleThemeZipIntoCurrentPack(zipBytes, item.Sha256);
                    InstalledThemeDir = entry.Directory;
                    Accepted = true;
                    return true;
                }
                catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Install Error"); return false; }
                finally { btn.IsEnabled = true; }
            },
            onSaveZipAsync: async (item, btn) =>
            {
                if (string.IsNullOrWhiteSpace(item.DownloadUrl)) return;
                string? dest = await UiHelpers.PickSaveFileAsync(this, "Save Theme .zip", $"{item.Id}-v{item.Version}.zip", "zip", "Gen5W Theme Package", "*.zip");
                if (string.IsNullOrWhiteSpace(dest)) return;
                btn.IsEnabled = false;
                try
                {
                    byte[] zipBytes = await ThemeStoreClient.DownloadPackageAsync(item.DownloadUrl);
                    File.WriteAllBytes(dest, zipBytes);
                    await UiHelpers.ShowMessageAsync(this, $"Saved {Path.GetFileName(dest)}", "Saved");
                }
                catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Download Error"); }
                finally { btn.IsEnabled = true; }
            },
            onDeleteAsync: async (item, btn) =>
            {
                if (currentSession == null) return false;
                if (!await UiHelpers.ConfirmAsync(this, $"Permanently delete '{item.Name}' from Theme Store?", "Delete Theme")) return false;
                btn.IsEnabled = false;
                try
                {
                    await ThemeStoreClient.DeleteThemeAsync(ThemeStoreClient.DefaultBaseUrl, item.Id, currentSession.Token);
                    return true;
                }
                catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Delete Error"); return false; }
                finally { btn.IsEnabled = true; }
            });
        await dlg.ShowDialog(this);
        if (dlg.InstalledFromDetail) Close();
        else if (dlg.DeletedFromDetail) await LoadCatalogAsync();
    }
}
