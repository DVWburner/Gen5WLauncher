using System;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;

namespace Gen5WStudio;

public sealed class ColorPickerDialog : Window
{
    private readonly Slider rSlider, gSlider, bSlider, aSlider;
    private readonly TextBox hexBox;
    private readonly Border previewSwatch;
    private bool updating;

    public string ResultHex { get; private set; } = "#FFFFFFFF";
    public bool Accepted { get; private set; }

    public ColorPickerDialog(string? initialHex, string title = "Color & Opacity Picker")
    {
        Title = title;
        Width = 420;
        SizeToContent = SizeToContent.Height;
        CanResize = false;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;

        Color initial = Colors.White;
        if (!string.IsNullOrWhiteSpace(initialHex))
        {
            try
            {
                string h = initialHex.Trim();
                if (!h.StartsWith('#')) h = "#" + h;
                initial = Color.Parse(h);
            }
            catch { }
        }

        previewSwatch = new Border
        {
            Height = 46,
            CornerRadius = new CornerRadius(6),
            BorderBrush = UiHelpers.BorderSubtle,
            BorderThickness = new Thickness(1),
            Background = new SolidColorBrush(initial)
        };

        hexBox = new TextBox { Text = $"#{initial.A:X2}{initial.R:X2}{initial.G:X2}{initial.B:X2}" };
        rSlider = MakeSlider(initial.R);
        gSlider = MakeSlider(initial.G);
        bSlider = MakeSlider(initial.B);
        aSlider = MakeSlider(initial.A);

        void SyncFromSliders()
        {
            if (updating) return;
            updating = true;
            byte a = (byte)Math.Round(aSlider.Value);
            byte r = (byte)Math.Round(rSlider.Value);
            byte g = (byte)Math.Round(gSlider.Value);
            byte b = (byte)Math.Round(bSlider.Value);
            var c = Color.FromArgb(a, r, g, b);
            previewSwatch.Background = new SolidColorBrush(c);
            hexBox.Text = $"#{a:X2}{r:X2}{g:X2}{b:X2}";
            ResultHex = hexBox.Text;
            updating = false;
        }

        rSlider.PropertyChanged += (_, e) => { if (e.Property == Slider.ValueProperty) SyncFromSliders(); };
        gSlider.PropertyChanged += (_, e) => { if (e.Property == Slider.ValueProperty) SyncFromSliders(); };
        bSlider.PropertyChanged += (_, e) => { if (e.Property == Slider.ValueProperty) SyncFromSliders(); };
        aSlider.PropertyChanged += (_, e) => { if (e.Property == Slider.ValueProperty) SyncFromSliders(); };

        hexBox.TextChanged += (_, _) =>
        {
            if (updating) return;
            try
            {
                string h = (hexBox.Text ?? "").Trim();
                if (!h.StartsWith('#')) h = "#" + h;
                var c = Color.Parse(h);
                updating = true;
                aSlider.Value = c.A; rSlider.Value = c.R; gSlider.Value = c.G; bSlider.Value = c.B;
                previewSwatch.Background = new SolidColorBrush(c);
                ResultHex = $"#{c.A:X2}{c.R:X2}{c.G:X2}{c.B:X2}";
                updating = false;
            }
            catch { }
        };

        var palette = new WrapPanel { Orientation = Orientation.Horizontal };
        foreach (string swatchHex in new[]
        {
            "#FF38BDF8", "#FF0EA5E9", "#FF10B981", "#FF34D399", "#FFF59E0B", "#FFEF4444",
            "#FF8B5CF6", "#FFEC4899", "#FFF1F5F9", "#FF94A3B8", "#D0121A26", "#00000000"
        })
        {
            var sb = new Button
            {
                Width = 26, Height = 26, Margin = new Thickness(2), Padding = new Thickness(0),
                Background = new SolidColorBrush(Color.Parse(swatchHex)),
                BorderBrush = UiHelpers.BorderSubtle
            };
            ToolTip.SetTip(sb, swatchHex);
            sb.Click += (_, _) => { hexBox.Text = swatchHex; };
            palette.Children.Add(sb);
        }

        var okBtn = UiHelpers.StyledButton("Apply Color", "#FF065F46", "#FF10B981");
        okBtn.Click += (_, _) => { ResultHex = (hexBox.Text ?? "#FFFFFFFF").Trim(); Accepted = true; Close(); };
        var cancelBtn = UiHelpers.StyledButton("Cancel");
        cancelBtn.Click += (_, _) => { Accepted = false; Close(); };

        Content = new Border
        {
            Padding = new Thickness(16),
            Child = new StackPanel
            {
                Spacing = 8,
                Children =
                {
                    previewSwatch,
                    UiHelpers.FieldLabel("Hex (#AARRGGBB)"),
                    hexBox,
                    UiHelpers.FieldLabel("Red"), rSlider,
                    UiHelpers.FieldLabel("Green"), gSlider,
                    UiHelpers.FieldLabel("Blue"), bSlider,
                    UiHelpers.FieldLabel("Alpha (Opacity)"), aSlider,
                    UiHelpers.FieldLabel("Quick Presets"), palette,
                    new StackPanel
                    {
                        Orientation = Orientation.Horizontal,
                        HorizontalAlignment = HorizontalAlignment.Right,
                        Spacing = 8,
                        Margin = new Thickness(0, 8, 0, 0),
                        Children = { cancelBtn, okBtn }
                    }
                }
            }
        };
        ResultHex = hexBox.Text ?? "#FFFFFFFF";
    }

    private static Slider MakeSlider(byte val) => new() { Minimum = 0, Maximum = 255, Value = val };
}
