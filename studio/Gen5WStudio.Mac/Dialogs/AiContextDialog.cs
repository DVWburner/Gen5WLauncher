using System;
using System.IO;
using System.Text;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Gen5WStudio.Models;
using Gen5WStudio.Services;

namespace Gen5WStudio;

public sealed class AiContextDialog : Window
{
    private readonly ThemePackModel? activeTheme;
    private readonly CheckBox includeActiveThemeCheck;
    private readonly TextBox promptBox;
    private readonly TextBlock statsLabel;
    private readonly TextBlock copyStatusText;

    public AiContextDialog(ThemePackModel? currentTheme)
    {
        activeTheme = currentTheme;
        Title = "AI Theme Builder Context — Copy & Paste to Any AI Agent";
        Width = 880;
        Height = 680;
        MinWidth = 640;
        MinHeight = 480;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;

        includeActiveThemeCheck = new CheckBox
        {
            Content = "Include currently open theme layout.json for remixing",
            IsChecked = false,
            IsEnabled = activeTheme != null,
            Foreground = UiHelpers.TextPrimary
        };
        includeActiveThemeCheck.IsCheckedChanged += (_, _) => { RebuildPromptText(); };

        statsLabel = new TextBlock { Foreground = UiHelpers.TextMuted, FontSize = 11.5, VerticalAlignment = VerticalAlignment.Center };
        copyStatusText = new TextBlock { Foreground = new SolidColorBrush(Color.Parse("#FF34D399")), FontSize = 12, VerticalAlignment = VerticalAlignment.Center };

        promptBox = new TextBox
        {
            IsReadOnly = true,
            AcceptsReturn = true,
            TextWrapping = TextWrapping.NoWrap,
            FontFamily = new FontFamily(OperatingSystem.IsMacOS() ? "Menlo, Courier New" : "Consolas, Courier New"),
            FontSize = 12
        };

        var copyBtn = UiHelpers.StyledButton("Copy Full Prompt", "#FF4C1D95", "#FF8B5CF6");
        copyBtn.Click += async (_, _) =>
        {
            if (Clipboard != null)
            {
                await Clipboard.SetTextAsync(promptBox.Text ?? "");
                copyStatusText.Text = "\u2713 Copied full AI Context prompt to clipboard!";
            }
        };

        var saveBtn = UiHelpers.StyledButton("Save as .md...", "#FF0F766E", "#FF14B8A6");
        saveBtn.Click += async (_, _) =>
        {
            string? path = await UiHelpers.PickSaveFileAsync(
                this,
                "Save Gen5W AI Theme Builder Context",
                $"Gen5W_AI_Theme_Builder_Context_v{PresetCatalog.StudioVersion}.md",
                "md",
                "Markdown Document", "*.md", "*.txt");
            if (string.IsNullOrWhiteSpace(path)) return;
            File.WriteAllText(path, promptBox.Text ?? "", new UTF8Encoding(false));
            copyStatusText.Text = $"\u2713 Saved to {Path.GetFileName(path)}";
        };

        var closeBtn = UiHelpers.StyledButton("Close");
        closeBtn.Click += (_, _) => Close();

        var grid = new Grid
        {
            Margin = new Thickness(16),
            RowDefinitions = new RowDefinitions("Auto,Auto,*,Auto")
        };

        grid.Children.Add(new StackPanel
        {
            Margin = new Thickness(0, 0, 0, 10),
            Children =
            {
                new TextBlock { Text = "AI THEME BUILDER CONTEXT", FontSize = 15, FontWeight = FontWeight.Bold, Foreground = new SolidColorBrush(Color.Parse("#FFC4B5FD")) },
                new TextBlock { Text = "Copy this always-synchronized specification into any AI assistant to generate valid ThemePack v2 themes.", Foreground = UiHelpers.TextMuted, FontSize = 12, TextWrapping = TextWrapping.Wrap }
            }
        });

        var optBar = new DockPanel { Margin = new Thickness(0, 0, 0, 8) };
        DockPanel.SetDock(statsLabel, Dock.Right);
        optBar.Children.Add(statsLabel);
        optBar.Children.Add(includeActiveThemeCheck);
        Grid.SetRow(optBar, 1);
        grid.Children.Add(optBar);

        Grid.SetRow(promptBox, 2);
        grid.Children.Add(promptBox);

        var footer = new DockPanel { Margin = new Thickness(0, 10, 0, 0) };
        var btns = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        btns.Children.Add(copyBtn);
        btns.Children.Add(saveBtn);
        btns.Children.Add(closeBtn);
        DockPanel.SetDock(btns, Dock.Right);
        footer.Children.Add(btns);
        footer.Children.Add(copyStatusText);
        Grid.SetRow(footer, 3);
        grid.Children.Add(footer);

        Content = grid;
        RebuildPromptText();
    }

    private void RebuildPromptText()
    {
        bool includeActive = includeActiveThemeCheck.IsChecked == true && activeTheme != null;
        string prompt = AiThemeContextBuilder.BuildPrompt(activeTheme, includeActive);
        promptBox.Text = prompt;
        int lines = prompt.Split('\n').Length;
        statsLabel.Text = $"Studio v{PresetCatalog.StudioVersion} \u2022 {lines:N0} lines \u2022 {prompt.Length:N0} chars";
    }
}
