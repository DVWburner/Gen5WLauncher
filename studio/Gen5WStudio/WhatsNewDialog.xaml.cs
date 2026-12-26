using System;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using Gen5WStudio.Services;

namespace Gen5WStudio;

public partial class WhatsNewDialog : Window
{
    public WhatsNewDialog()
    {
        InitializeComponent();
        Title = WhatsNewTracker.DialogTitle;
        VersionBadgeText.Text = $"v{PresetCatalog.StudioVersion}";
        HeaderTitleText.Text = WhatsNewTracker.DialogTitle;
        SubtitleText.Text = WhatsNewTracker.DialogSubtitle;
        BuildHighlightCards();
    }

    private void BuildHighlightCards()
    {
        HighlightsHost.Children.Clear();
        foreach (var item in WhatsNewTracker.Highlights)
        {
            (Color bg, Color border, Color fg) = item.Badge.ToUpperInvariant() switch
            {
                "FIXED" => (Color.FromRgb(0x06, 0x4E, 0x3B), Color.FromRgb(0x10, 0xB9, 0x81), Color.FromRgb(0x6E, 0xE7, 0xB7)),
                "UPDATED" => (Color.FromRgb(0x1E, 0x3A, 0x8A), Color.FromRgb(0x60, 0xA5, 0xFA), Color.FromRgb(0xBF, 0xDB, 0xFE)),
                _ => (Color.FromRgb(0x0E, 0x35, 0x54), Color.FromRgb(0x38, 0xBD, 0xF8), Color.FromRgb(0x7D, 0xD3, 0xFC))
            };

            var card = new Border
            {
                Background = new SolidColorBrush(Color.FromRgb(0x12, 0x1C, 0x2E)),
                BorderBrush = new SolidColorBrush(Color.FromRgb(0x24, 0x37, 0x52)),
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(8),
                Padding = new Thickness(14, 11, 14, 11),
                Margin = new Thickness(0, 0, 0, 9)
            };

            var stack = new StackPanel();
            var titleRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 4) };
            titleRow.Children.Add(new Border
            {
                Background = new SolidColorBrush(bg),
                BorderBrush = new SolidColorBrush(border),
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(4),
                Padding = new Thickness(6, 1, 6, 1),
                Margin = new Thickness(0, 0, 8, 0),
                VerticalAlignment = VerticalAlignment.Center,
                Child = new TextBlock
                {
                    Text = item.Badge,
                    Foreground = new SolidColorBrush(fg),
                    FontSize = 10,
                    FontWeight = FontWeights.Bold
                }
            });
            titleRow.Children.Add(new TextBlock
            {
                Text = item.Title,
                Foreground = new SolidColorBrush(Color.FromRgb(0xF8, 0xFA, 0xFC)),
                FontSize = 13.5,
                FontWeight = FontWeights.SemiBold,
                VerticalAlignment = VerticalAlignment.Center
            });
            stack.Children.Add(titleRow);
            stack.Children.Add(new TextBlock
            {
                Text = item.Summary,
                Foreground = new SolidColorBrush(Color.FromRgb(0xCB, 0xD5, 0xE1)),
                FontSize = 12,
                TextWrapping = TextWrapping.Wrap,
                LineHeight = 17
            });
            card.Child = stack;
            HighlightsHost.Children.Add(card);
        }
    }

    private void OnGotItClick(object sender, RoutedEventArgs e)
    {
        DialogResult = true;
        Close();
    }
}
