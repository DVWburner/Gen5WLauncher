using System;
using System.IO;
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
    public bool InstalledFromDetail { get; private set; }
    public bool DeletedFromDetail { get; private set; }

    public ThemeDetailDialog(
        StoreThemeListing listing,
        byte[]? cachedThumbnailBytes,
        Func<StoreThemeListing, Button, Task<bool>> onInstallAsync,
        Func<StoreThemeListing, Button, Task> onSaveZipAsync,
        Func<StoreThemeListing, Button, Task<bool>>? onDeleteAsync = null)
    {
        string displayName = string.IsNullOrWhiteSpace(listing.Name) ? listing.Id : listing.Name;
        Title = $"{displayName} \u2014 Theme Preview";
        Width = 820;
        Height = 620;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;

        var previewImg = new Image { Stretch = Stretch.Uniform, Height = 270 };
        var placeholder = new TextBlock
        {
            Text = string.IsNullOrWhiteSpace(listing.ThumbnailUrl) ? "No preview screenshot provided." : "Loading preview...",
            Foreground = UiHelpers.TextMuted,
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center
        };
        if (cachedThumbnailBytes is { Length: > 0 })
        {
            try
            {
                using var ms = new MemoryStream(cachedThumbnailBytes);
                previewImg.Source = new Bitmap(ms);
                placeholder.IsVisible = false;
            }
            catch { }
        }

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

        string tags = (listing.Tags is { Count: > 0 }) ? ("Tags: " + string.Join(", ", listing.Tags)) : "";
        Content = new Border
        {
            Padding = new Thickness(18),
            Child = new StackPanel
            {
                Spacing = 10,
                Children =
                {
                    new TextBlock { Text = displayName, FontSize = 18, FontWeight = FontWeight.Bold, Foreground = UiHelpers.TextPrimary },
                    new TextBlock { Text = $"by {listing.Author} \u2022 {listing.Category} \u2022 v{listing.Version} (rev {Math.Max(1, listing.Revision)}) \u2022 {listing.FriendlySizeLabel}", Foreground = UiHelpers.TextMuted, FontSize = 12 },
                    new Border
                    {
                        Background = new SolidColorBrush(Color.Parse("#FF060B12")),
                        BorderBrush = UiHelpers.BorderSubtle,
                        BorderThickness = new Thickness(1),
                        CornerRadius = new CornerRadius(8),
                        Height = 280,
                        Child = new Grid { Children = { previewImg, placeholder } }
                    },
                    new TextBlock { Text = string.IsNullOrWhiteSpace(listing.Description) ? "No description provided." : listing.Description, TextWrapping = TextWrapping.Wrap, Foreground = UiHelpers.TextPrimary },
                    new TextBlock { Text = $"Compatibility: {listing.FriendlyCompatLabel} \u2022 Format v{Math.Max(1, listing.FormatVersion)} \u2022 {tags}", Foreground = UiHelpers.TextMuted, FontSize = 11.5, TextWrapping = TextWrapping.Wrap },
                    actions
                }
            }
        };

        Opened += async (_, _) =>
        {
            if (previewImg.Source == null && !string.IsNullOrWhiteSpace(listing.ThumbnailUrl))
            {
                try
                {
                    byte[] bytes = await ThemeStoreClient.DownloadThumbnailAsync(listing.ThumbnailUrl);
                    using var ms = new MemoryStream(bytes);
                    previewImg.Source = new Bitmap(ms);
                    placeholder.IsVisible = false;
                }
                catch { placeholder.Text = "Could not load thumbnail."; }
            }
        };
    }
}
