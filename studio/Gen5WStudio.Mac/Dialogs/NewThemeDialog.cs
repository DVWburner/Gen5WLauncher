using System;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Gen5WStudio.Services;

namespace Gen5WStudio;

public sealed class NewThemeDialog : Window
{
    private readonly TextBox themeNameBox;
    private readonly TextBox packIdBox;
    private readonly TextBox authorBox;
    private readonly ComboBox starterStyleCombo;
    private readonly ComboBox speedUnitCombo;
    private readonly ComboBox tempUnitCombo;
    private readonly CheckBox showSystemBarCheck;
    private readonly RadioButton startCleanPackRadio;
    private readonly RadioButton addToPackRadio;
    private bool packIdManuallyEdited;

    public bool Accepted { get; private set; }
    public string ThemeName => (themeNameBox.Text ?? "").Trim();
    public string PackId => PresetCatalog.SanitizePackId(packIdBox.Text);
    public string AuthorName => (authorBox.Text ?? "").Trim();
    public string StarterStyle => (starterStyleCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "blank_freeform";
    public string SelectedSpeedUnit => (speedUnitCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "mph";
    public string SelectedTempUnit => (tempUnitCombo.SelectedItem as ComboBoxItem)?.Tag as string ?? "F";
    public bool ShowSystemBar => showSystemBarCheck.IsChecked == true;
    public bool StartNewCleanPack => startCleanPackRadio.IsChecked == true;

    public NewThemeDialog() : this(defaultStartCleanPack: true, canAddToCurrentPack: false, hasOpenTheme: false) { }

    public NewThemeDialog(bool defaultStartCleanPack, bool canAddToCurrentPack, bool hasOpenTheme = false)
    {
        Title = "Create New Theme";
        Width = 520;
        SizeToContent = SizeToContent.Height;
        CanResize = false;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;

        themeNameBox = new TextBox { Text = "My Custom Theme" };
        packIdBox = new TextBox { Text = "my-custom-theme" };
        authorBox = new TextBox { Text = string.IsNullOrWhiteSpace(Environment.UserName) ? "Creator" : Environment.UserName };

        themeNameBox.TextChanged += (_, _) =>
        {
            if (!packIdManuallyEdited)
                packIdBox.Text = PresetCatalog.SanitizePackId(themeNameBox.Text);
        };
        packIdBox.KeyUp += (_, _) => { packIdManuallyEdited = !string.IsNullOrWhiteSpace(packIdBox.Text); };

        starterStyleCombo = new ComboBox { HorizontalAlignment = HorizontalAlignment.Stretch };
        starterStyleCombo.Items.Add(new ComboBoxItem { Content = "Blank Freeform Canvas (Drag & Place)", Tag = "blank_freeform" });
        starterStyleCombo.Items.Add(new ComboBoxItem { Content = "Blank 3x2 Grid", Tag = "blank_grid" });
        starterStyleCombo.Items.Add(new ComboBoxItem { Content = "Starter: Default EV Cockpit", Tag = "default_starter" });
        if (hasOpenTheme)
            starterStyleCombo.Items.Add(new ComboBoxItem { Content = "Clone Currently Open Theme", Tag = "clone_current" });
        starterStyleCombo.SelectedIndex = 0;

        speedUnitCombo = new ComboBox { HorizontalAlignment = HorizontalAlignment.Stretch };
        speedUnitCombo.Items.Add(new ComboBoxItem { Content = "mph / miles", Tag = "mph" });
        speedUnitCombo.Items.Add(new ComboBoxItem { Content = "km/h / km", Tag = "kmh" });
        speedUnitCombo.SelectedIndex = 0;

        tempUnitCombo = new ComboBox { HorizontalAlignment = HorizontalAlignment.Stretch };
        tempUnitCombo.Items.Add(new ComboBoxItem { Content = "Fahrenheit (°F)", Tag = "F" });
        tempUnitCombo.Items.Add(new ComboBoxItem { Content = "Celsius (°C)", Tag = "C" });
        tempUnitCombo.SelectedIndex = 0;

        showSystemBarCheck = new CheckBox { Content = "Show 90px OEM Top System Bar (1920x630)", IsChecked = true, Foreground = UiHelpers.TextPrimary };

        startCleanPackRadio = new RadioButton { Content = "Start a new clean Theme folder / Pack", IsChecked = defaultStartCleanPack, GroupName = "Loc" };
        addToPackRadio = new RadioButton
        {
            Content = canAddToCurrentPack ? "Add to currently open Pack" : "Add to currently open Pack (only available inside a custom Pack)",
            IsChecked = !defaultStartCleanPack && canAddToCurrentPack,
            IsEnabled = canAddToCurrentPack,
            GroupName = "Loc"
        };
        if (!canAddToCurrentPack) startCleanPackRadio.IsChecked = true;

        var createBtn = UiHelpers.StyledButton("Create Theme", "#FF065F46", "#FF10B981");
        createBtn.Click += async (_, _) =>
        {
            if (string.IsNullOrWhiteSpace(themeNameBox.Text))
            {
                await UiHelpers.ShowMessageAsync(this, "Please enter a theme name.", "Create New Theme");
                return;
            }
            Accepted = true;
            Close();
        };
        var cancelBtn = UiHelpers.StyledButton("Cancel");
        cancelBtn.Click += (_, _) => { Accepted = false; Close(); };

        var unitRow = new Grid { ColumnDefinitions = new ColumnDefinitions("*,*") };
        var sPanel = new StackPanel { Margin = new Thickness(0, 0, 6, 0), Children = { UiHelpers.FieldLabel("Speed Unit"), speedUnitCombo } };
        var tPanel = new StackPanel { Margin = new Thickness(6, 0, 0, 0), Children = { UiHelpers.FieldLabel("Temp Unit"), tempUnitCombo } };
        Grid.SetColumn(tPanel, 1);
        unitRow.Children.Add(sPanel);
        unitRow.Children.Add(tPanel);

        Content = new Border
        {
            Padding = new Thickness(18),
            Child = new StackPanel
            {
                Spacing = 6,
                Children =
                {
                    new TextBlock { Text = "CREATE NEW THEME", FontSize = 15, FontWeight = FontWeight.Bold, Foreground = UiHelpers.AccentBrush },
                    UiHelpers.FieldLabel("Theme Name"), themeNameBox,
                    UiHelpers.FieldLabel("Theme ID (lowercase folder slug)"), packIdBox,
                    UiHelpers.FieldLabel("Author"), authorBox,
                    UiHelpers.FieldLabel("Starter Template"), starterStyleCombo,
                    unitRow,
                    showSystemBarCheck,
                    UiHelpers.FieldLabel("Destination"),
                    startCleanPackRadio,
                    addToPackRadio,
                    new StackPanel
                    {
                        Orientation = Orientation.Horizontal,
                        HorizontalAlignment = HorizontalAlignment.Right,
                        Spacing = 8,
                        Margin = new Thickness(0, 12, 0, 0),
                        Children = { cancelBtn, createBtn }
                    }
                }
            }
        };
    }
}
