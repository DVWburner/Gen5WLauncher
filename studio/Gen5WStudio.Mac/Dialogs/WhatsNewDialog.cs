using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Gen5WStudio.Services;

namespace Gen5WStudio;

public sealed class WhatsNewDialog : Window
{
    public WhatsNewDialog()
    {
        Title = WhatsNewTracker.DialogTitle;
        Width = 600;
        Height = 500;
        MinWidth = 480;
        MinHeight = 380;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;
        Background = Brush.Parse("#FF0B1220");

        var root = new Grid
        {
            Margin = new Thickness(22),
            RowDefinitions = new RowDefinitions("Auto,*,Auto")
        };

        var headerStack = new StackPanel { Margin = new Thickness(0, 0, 0, 14) };
        var titleRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10 };
        titleRow.Children.Add(new Border
        {
            Background = Brush.Parse("#FF0E3554"),
            BorderBrush = Brush.Parse("#FF38BDF8"),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(10),
            Padding = new Thickness(8, 2),
            VerticalAlignment = VerticalAlignment.Center,
            Child = new TextBlock
            {
                Text = $"v{PresetCatalog.StudioVersion}",
                Foreground = Brush.Parse("#FF7DD3FC"),
                FontSize = 11,
                FontWeight = FontWeight.Bold
            }
        });
        titleRow.Children.Add(new TextBlock
        {
            Text = WhatsNewTracker.DialogTitle,
            FontSize = 18,
            FontWeight = FontWeight.Bold,
            Foreground = Brush.Parse("#FFF8FAFC"),
            VerticalAlignment = VerticalAlignment.Center
        });
        headerStack.Children.Add(titleRow);
        headerStack.Children.Add(new TextBlock
        {
            Text = WhatsNewTracker.DialogSubtitle,
            Foreground = Brush.Parse("#FF94A3B8"),
            FontSize = 12.5,
            TextWrapping = TextWrapping.Wrap,
            Margin = new Thickness(0, 6, 0, 0)
        });
        root.Children.Add(headerStack);

        var cards = new StackPanel { Spacing = 9 };
        foreach (var item in WhatsNewTracker.Highlights)
        {
            (string bg, string border, string fg) = item.Badge.ToUpperInvariant() switch
            {
                "FIXED" => ("#FF064E3B", "#FF10B981", "#FF6EE7B7"),
                "UPDATED" => ("#FF1E3A8A", "#FF60A5FA", "#FFBFDBFE"),
                _ => ("#FF0E3554", "#FF38BDF8", "#FF7DD3FC")
            };

            var badge = new Border
            {
                Background = Brush.Parse(bg),
                BorderBrush = Brush.Parse(border),
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(4),
                Padding = new Thickness(6, 1),
                VerticalAlignment = VerticalAlignment.Center,
                Child = new TextBlock
                {
                    Text = item.Badge,
                    Foreground = Brush.Parse(fg),
                    FontSize = 10,
                    FontWeight = FontWeight.Bold
                }
            };

            var itemHeader = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, Margin = new Thickness(0, 0, 0, 4) };
            itemHeader.Children.Add(badge);
            itemHeader.Children.Add(new TextBlock
            {
                Text = item.Title,
                Foreground = Brush.Parse("#FFF8FAFC"),
                FontSize = 13.5,
                FontWeight = FontWeight.SemiBold,
                VerticalAlignment = VerticalAlignment.Center
            });

            var cardBody = new StackPanel();
            cardBody.Children.Add(itemHeader);
            cardBody.Children.Add(new TextBlock
            {
                Text = item.Summary,
                Foreground = Brush.Parse("#FFCBD5E1"),
                FontSize = 12,
                TextWrapping = TextWrapping.Wrap,
                LineHeight = 17
            });

            cards.Children.Add(new Border
            {
                Background = Brush.Parse("#FF121C2E"),
                BorderBrush = Brush.Parse("#FF243752"),
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(8),
                Padding = new Thickness(14, 11),
                Child = cardBody
            });
        }

        var scroll = new ScrollViewer { Content = cards };
        Grid.SetRow(scroll, 1);
        root.Children.Add(scroll);

        var footer = new DockPanel { Margin = new Thickness(0, 16, 0, 0) };
        var okBtn = UiHelpers.StyledButton("Got It", "#FF0E4A6F", "#FF38BDF8");
        okBtn.Width = 112;
        okBtn.HorizontalContentAlignment = HorizontalAlignment.Center;
        okBtn.Click += (_, _) => Close();
        DockPanel.SetDock(okBtn, Dock.Right);
        footer.Children.Add(okBtn);
        footer.Children.Add(new TextBlock
        {
            Text = "Tip: You can reopen this anytime from the top toolbar.",
            Foreground = Brush.Parse("#FF64748B"),
            FontSize = 11.5,
            VerticalAlignment = VerticalAlignment.Center
        });
        Grid.SetRow(footer, 2);
        root.Children.Add(footer);

        Content = root;
    }
}
