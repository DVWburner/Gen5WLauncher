using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading.Tasks;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Platform.Storage;

namespace Gen5WStudio;

internal static class UiHelpers
{
    public static readonly IBrush AppBg = new SolidColorBrush(Color.Parse("#FF0A0F18"));
    public static readonly IBrush PanelBg = new SolidColorBrush(Color.Parse("#FF111A29"));
    public static readonly IBrush CardBg = new SolidColorBrush(Color.Parse("#FF0E1726"));
    public static readonly IBrush BorderSubtle = new SolidColorBrush(Color.Parse("#FF243752"));
    public static readonly IBrush TextPrimary = new SolidColorBrush(Color.Parse("#FFF1F5F9"));
    public static readonly IBrush TextMuted = new SolidColorBrush(Color.Parse("#FF94A3B8"));
    public static readonly IBrush AccentBrush = new SolidColorBrush(Color.Parse("#FF38BDF8"));

    public static TextBlock FieldLabel(string text) => new()
    {
        Text = text,
        Foreground = TextMuted,
        FontSize = 11,
        Margin = new Thickness(0, 6, 0, 2)
    };

    public static TextBlock SectionHeader(string text) => new()
    {
        Text = text,
        FontWeight = FontWeight.Bold,
        FontSize = 12,
        Foreground = new SolidColorBrush(Color.Parse("#FF7DD3FC")),
        Margin = new Thickness(0, 12, 0, 4)
    };

    public static Button StyledButton(string text, string? bgHex = null, string? borderHex = null, string? tooltip = null)
    {
        var btn = new Button
        {
            Content = text,
            FontWeight = FontWeight.SemiBold,
            Padding = new Thickness(10, 5),
            Margin = new Thickness(2)
        };
        if (!string.IsNullOrWhiteSpace(bgHex)) btn.Background = new SolidColorBrush(Color.Parse(bgHex));
        if (!string.IsNullOrWhiteSpace(borderHex)) btn.BorderBrush = new SolidColorBrush(Color.Parse(borderHex));
        if (!string.IsNullOrWhiteSpace(tooltip)) ToolTip.SetTip(btn, tooltip);
        return btn;
    }

    public static async Task ShowMessageAsync(Window? owner, string message, string title = "Gen5W Studio")
    {
        var dlg = new Window
        {
            Title = title,
            Width = 460,
            SizeToContent = SizeToContent.Height,
            CanResize = false,
            WindowStartupLocation = owner != null ? WindowStartupLocation.CenterOwner : WindowStartupLocation.CenterScreen,
            Background = AppBg
        };
        var okBtn = StyledButton("OK", "#FF1E3A8A", "#FF3B82F6");
        okBtn.HorizontalAlignment = HorizontalAlignment.Right;
        okBtn.MinWidth = 90;
        okBtn.Click += (_, _) => dlg.Close();

        dlg.Content = new Border
        {
            Padding = new Thickness(18),
            Child = new StackPanel
            {
                Spacing = 14,
                Children =
                {
                    new TextBlock { Text = message, TextWrapping = TextWrapping.Wrap, Foreground = TextPrimary, FontSize = 13 },
                    okBtn
                }
            }
        };
        if (owner != null) await dlg.ShowDialog(owner);
        else dlg.Show();
    }

    public static async Task<bool> ConfirmAsync(Window owner, string message, string title = "Confirm")
    {
        bool result = false;
        var dlg = new Window
        {
            Title = title,
            Width = 480,
            SizeToContent = SizeToContent.Height,
            CanResize = false,
            WindowStartupLocation = WindowStartupLocation.CenterOwner,
            Background = AppBg
        };
        var yesBtn = StyledButton("Yes", "#FF065F46", "#FF10B981");
        yesBtn.MinWidth = 84;
        yesBtn.Click += (_, _) => { result = true; dlg.Close(); };

        var noBtn = StyledButton("No");
        noBtn.MinWidth = 84;
        noBtn.Click += (_, _) => { result = false; dlg.Close(); };

        dlg.Content = new Border
        {
            Padding = new Thickness(18),
            Child = new StackPanel
            {
                Spacing = 14,
                Children =
                {
                    new TextBlock { Text = message, TextWrapping = TextWrapping.Wrap, Foreground = TextPrimary, FontSize = 13 },
                    new StackPanel
                    {
                        Orientation = Orientation.Horizontal,
                        HorizontalAlignment = HorizontalAlignment.Right,
                        Spacing = 8,
                        Children = { noBtn, yesBtn }
                    }
                }
            }
        };
        await dlg.ShowDialog(owner);
        return result;
    }

    public static async Task<string?> PickFolderAsync(Window owner, string title)
    {
        var res = await owner.StorageProvider.OpenFolderPickerAsync(new FolderPickerOpenOptions
        {
            Title = title,
            AllowMultiple = false
        });
        return res.FirstOrDefault()?.TryGetLocalPath();
    }

    public static async Task<string?> PickOpenFileAsync(Window owner, string title, string filterName, params string[] patterns)
    {
        var res = await owner.StorageProvider.OpenFilePickerAsync(new FilePickerOpenOptions
        {
            Title = title,
            AllowMultiple = false,
            FileTypeFilter = new List<FilePickerFileType>
            {
                new(filterName) { Patterns = patterns }
            }
        });
        return res.FirstOrDefault()?.TryGetLocalPath();
    }

    public static async Task<List<string>> PickOpenFilesAsync(Window owner, string title, string filterName, params string[] patterns)
    {
        var res = await owner.StorageProvider.OpenFilePickerAsync(new FilePickerOpenOptions
        {
            Title = title,
            AllowMultiple = true,
            FileTypeFilter = new List<FilePickerFileType>
            {
                new(filterName) { Patterns = patterns }
            }
        });
        return res
            .Select(f => f.TryGetLocalPath())
            .Where(p => !string.IsNullOrWhiteSpace(p))
            .Select(p => p!)
            .ToList();
    }

    public static async Task<string?> PickSaveFileAsync(Window owner, string title, string suggestedFileName, string defaultExtension, string filterName, params string[] patterns)
    {
        var res = await owner.StorageProvider.SaveFilePickerAsync(new FilePickerSaveOptions
        {
            Title = title,
            SuggestedFileName = suggestedFileName,
            DefaultExtension = defaultExtension,
            FileTypeChoices = new List<FilePickerFileType>
            {
                new(filterName) { Patterns = patterns }
            }
        });
        return res?.TryGetLocalPath();
    }
}
