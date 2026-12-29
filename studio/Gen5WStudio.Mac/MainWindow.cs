using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Text;
using System.Threading.Tasks;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Controls.Templates;
using Avalonia.Input;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Gen5WStudio.Controls;
using Gen5WStudio.Models;
using Gen5WStudio.Services;

namespace Gen5WStudio;

public sealed class MainWindow : Window
{
    private readonly PackWorkspaceService workspace;
    private readonly TelemetrySimState sim = new();
    private ThemePackModel currentPack = new();
    private LayoutNodeModel? selectedNode;
    private bool hasActiveTheme;
    private readonly string? recentStoragePath;
    private readonly bool allowFirstRunDialogs;
    private bool suppressEvents;
    private bool suppressThemeSelect;

    private readonly Stack<string> undoStack = new();
    private readonly Stack<string> redoStack = new();

    private readonly ComboBox themeSelectorCombo = new() { Width = 190 };
    private readonly Button saveBtn, saveAsBtn, uploadStoreBtn, recentBtn, snapPreviewBtn;
    private readonly CheckBox topBarCheck = new() { Content = "90px Bar", IsChecked = true };
    private readonly Slider hvSlider = new() { Width = 70, Minimum = 0, Maximum = 100, Value = 78 };
    private readonly TextBlock hvReadout = new() { Text = "78%", Width = 36, FontWeight = FontWeight.Bold, Foreground = UiHelpers.AccentBrush, VerticalAlignment = VerticalAlignment.Center };
    private readonly Slider tempSlider = new() { Width = 58, Minimum = -10, Maximum = 115, Value = 68 };
    private readonly TextBlock tempReadout = new() { Text = "68\u00B0F", Width = 40, FontWeight = FontWeight.Bold, Foreground = new SolidColorBrush(Color.Parse("#FF34D399")), VerticalAlignment = VerticalAlignment.Center };
    private readonly CheckBox chargingCheck = new() { Content = "Chg" };
    private readonly CheckBox parkCheck = new() { Content = "Park", IsChecked = true };
    private readonly CheckBox mediaPlayCheck = new() { Content = "Media", IsChecked = true };
    private readonly CheckBox dayModeCheck = new() { Content = "Day", Foreground = new SolidColorBrush(Color.Parse("#FFFBBF24")), FontWeight = FontWeight.SemiBold };
    private readonly ComboBox simMapSourceCombo = new() { Width = 132 };

    private readonly Border leftSidebarPanel;
    private readonly TreeView hierarchyTree = new();
    private readonly StudioCanvasControl studioCanvas = new();
    private readonly Border emptyWorkspaceOverlay;
    private readonly ScrollViewer rightInspectorScroll;
    private readonly TextBlock statusFooterText = new() { Foreground = UiHelpers.TextMuted, FontSize = 11.5 };
    private readonly TextBlock workspacePathText = new() { Foreground = UiHelpers.TextMuted, FontSize = 11.5 };

    // Theme & Backdrop inspector controls
    private readonly TextBox packNameBox = new(), packIdBox = new(), packAuthorBox = new();
    private readonly ComboBox packCatCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly ComboBox speedUnitCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly ComboBox tempUnitCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly ComboBox bgTypeCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly TextBox bgPrimaryBox = new(), bgSecondaryBox = new(), bgAccentBox = new(), bgAssetBox = new();
    private readonly TextBox bgAnimSpeedKeyBox = new() { Watermark = "speed_mph, speed_kmh, car.speed, engine.rpm" };
    private readonly TextBox bgAnimMinFpsBox = new() { Watermark = "0..30" };
    private readonly TextBox bgAnimMaxFpsBox = new() { Watermark = "1..30" };
    private readonly TextBox bgAnimRangeMinBox = new() { Watermark = "0" };
    private readonly TextBox bgAnimRangeMaxBox = new() { Watermark = "88" };
    private readonly TextBox bgDayPrimaryBox = new(), bgDaySecondaryBox = new(), bgDayAccentBox = new(), bgDayDimBox = new(), bgDayBitmapBox = new();

    // Node inspector controls
    private readonly TextBox nodeIdBox = new();
    private readonly ComboBox nodeTypeCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly TextBox titleBox = new(), subtitleBox = new(), badgeBox = new();
    private readonly ComboBox sensorCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly TextBox unitBox = new(), minValBox = new(), maxValBox = new();
    private readonly ComboBox iconCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };

    // Clock inspector controls (visible when kind == clock)
    private readonly Border clockSectionPanel;
    private readonly TextBox clockFormatBox = new() { Watermark = "MMM, dd, yyyy, hh:mm a" };
    private readonly CheckBox clockUppercaseCheck = new() { Content = "Uppercase" };

    // Live Map inspector controls (visible when kind == live_map)
    private readonly StackPanel liveMapSectionPanel = new() { Spacing = 4, IsVisible = false };
    private readonly ComboBox mapSourceCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly ComboBox mapFallbackScaleCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly TextBox mapFallbackBox = new(), mapMaskBox = new(), mapMaskCarBox = new();
    private readonly ComboBox mapPhoneNightPresetCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly ComboBox mapPhoneDayPresetCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly ComboBox mapCarNightPresetCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly ComboBox mapCarDayPresetCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly TextBox mapPhoneNightMatrixBox = new(), mapPhoneDayMatrixBox = new(), mapCarNightMatrixBox = new(), mapCarDayMatrixBox = new();

    // Node Day Mode Override controls
    private readonly Border dayOverrideSectionPanel;
    private readonly TextBox dayBgColBox = new(), dayTextColBox = new(), dayBorderColBox = new(), dayAccentColBox = new(), dayImageBox = new();
    private readonly TextBlock dayImageLabel = UiHelpers.FieldLabel("Day Image / Card Bg");
    private readonly TextBox boundsXBox = new(), boundsYBox = new(), boundsWBox = new(), boundsHBox = new();
    private readonly TextBox widthBox = new(), heightBox = new(), flexBox = new(), gapBox = new(), colsBox = new(), rowsBox = new(), pageTitleBox = new();
    private readonly CheckBox swipeEnabledCheck = new() { Content = "Swipeable (include in swipe & page bar)", IsChecked = true };
    private readonly StackPanel visibilitySectionPanel = new() { Spacing = 4 };
    private readonly ComboBox visibilityPresetCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly TextBox visibleWhenBox = new();
    private readonly ComboBox hideModeCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly TextBlock visibilityStatusText = new() { Text = "Always visible (no condition set)", Foreground = UiHelpers.TextMuted, FontSize = 11, TextWrapping = TextWrapping.Wrap };
    private readonly CheckBox transparentCheck = new() { Content = "Transparent Background" };
    private readonly TextBox bgColBox = new(), bgEndColBox = new(), borderColBox = new(), accentColBox = new(), textColBox = new(), subTextColBox = new(), iconTintBox = new();
    private readonly TextBox cornerRadiusBox = new(), borderWBox = new(), titleSizeBox = new(), subSizeBox = new(), iconSizeBox = new(), opacityBox = new();
    private readonly StackPanel nodeAnimBgSection = new() { Spacing = 4 };
    private readonly TextBox nodeBgAnimBox = new() { Watermark = "anim/card_wave or img/card.jpg" };
    private readonly TextBox nodeAnimSpeedKeyBox = new() { Watermark = "speed_mph, speed_kmh, car.speed, engine.rpm" };
    private readonly TextBox nodeAnimMinFpsBox = new() { Watermark = "0..30" };
    private readonly TextBox nodeAnimMaxFpsBox = new() { Watermark = "1..30" };
    private readonly TextBox nodeAnimRangeMinBox = new() { Watermark = "0" };
    private readonly TextBox nodeAnimRangeMaxBox = new() { Watermark = "88" };
    private readonly ComboBox textAlignCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly ComboBox fontCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly ComboBox fontWeightCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly ComboBox actionPresetCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly ComboBox actionTypeCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly TextBox actionCmdBox = new(), actionPkgBox = new(), actionClsBox = new();
    private readonly ComboBox idleEffectCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };

    public bool HasActiveTheme => hasActiveTheme && workspace.HasActiveTheme;

    public MainWindow() : this(new PackWorkspaceService(), RecentWorkspacesService.DefaultStoragePath, enableFirstRunDialogs: true) { }

    public MainWindow(PackWorkspaceService customWorkspace, string? customRecentPath, bool enableFirstRunDialogs = false)
    {
        workspace = customWorkspace;
        recentStoragePath = customRecentPath;
        allowFirstRunDialogs = enableFirstRunDialogs;
        Title = $"Gen5W Studio v{PresetCatalog.StudioVersion} (macOS) \u2014 ThemePack v2 Customizer";
        Width = 1520;
        Height = 900;
        MinWidth = 1180;
        MinHeight = 720;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;

        // Top Toolbar
        var newBtn = UiHelpers.StyledButton("+ New Theme...", "#FF0F766E", "#FF14B8A6");
        newBtn.Click += async (_, _) => await OnNewThemeClickAsync();

        var openBtn = UiHelpers.StyledButton("Open...");
        openBtn.Click += async (_, _) => await OnOpenFolderClickAsync();

        recentBtn = UiHelpers.StyledButton("Recent \u25BE");
        recentBtn.Click += (_, _) => OnRecentClick();

        saveBtn = UiHelpers.StyledButton("Save");
        saveBtn.Click += (_, _) => SaveCurrentTheme();

        saveAsBtn = UiHelpers.StyledButton("Save As...");
        saveAsBtn.Click += async (_, _) => await OnSaveAsClickAsync();

        var exportUsbBtn = UiHelpers.StyledButton("Export to USB...", "#FF065F46", "#FF10B981");
        exportUsbBtn.Click += async (_, _) => await OnExportUsbClickAsync();

        var storeBtn = UiHelpers.StyledButton("Theme Store", "#FF1E3A8A", "#FF3B82F6");
        storeBtn.Click += async (_, _) => await OnOpenThemeStoreAsync();

        uploadStoreBtn = UiHelpers.StyledButton("Upload to Theme Store", "#FF065F46", "#FF10B981");
        uploadStoreBtn.Click += async (_, _) => await OnUploadThemeStoreAsync();

        var aiBtn = UiHelpers.StyledButton("AI Context", "#FF4C1D95", "#FF8B5CF6");
        aiBtn.Click += async (_, _) => await new AiContextDialog(HasActiveTheme ? currentPack : null).ShowDialog(this);

        var whatsNewBtn = UiHelpers.StyledButton("What's New", "#FF0E3554", "#FF38BDF8");
        whatsNewBtn.Click += async (_, _) =>
        {
            WhatsNewTracker.MarkSeen(PresetCatalog.StudioVersion);
            await new WhatsNewDialog().ShowDialog(this);
        };

        themeSelectorCombo.SelectionChanged += (_, _) => OnThemeSelectorChanged();
        topBarCheck.IsCheckedChanged += (_, _) => OnSimChanged();
        hvSlider.PropertyChanged += (_, e) => { if (e.Property == RangeBase.ValueProperty) OnSimChanged(); };
        tempSlider.PropertyChanged += (_, e) => { if (e.Property == RangeBase.ValueProperty) OnSimChanged(); };
        chargingCheck.IsCheckedChanged += (_, _) => OnSimChanged();
        parkCheck.IsCheckedChanged += (_, _) => OnSimChanged();
        mediaPlayCheck.IsCheckedChanged += (_, _) => OnSimChanged();
        dayModeCheck.IsCheckedChanged += (_, _) => OnSimChanged();
        simMapSourceCombo.Items.Add("Map: Phone (AA)");
        simMapSourceCombo.Items.Add("Map: Car Nav");
        simMapSourceCombo.Items.Add("Map: Off");
        simMapSourceCombo.SelectedIndex = 0;
        simMapSourceCombo.SelectionChanged += (_, _) => OnSimChanged();

        snapPreviewBtn = UiHelpers.StyledButton("\U0001F4F7 Snap", "#FF0E4A6F", "#FF38BDF8",
            "Capture a 1280\u00D7480 PNG snapshot of the current canvas view into this theme's Snapshot Tray for Theme Store upload");
        snapPreviewBtn.Click += async (_, _) => await OnSnapPreviewClickAsync();

        var topToolbar = new Border
        {
            Background = UiHelpers.PanelBg,
            BorderBrush = UiHelpers.BorderSubtle,
            BorderThickness = new Thickness(0, 0, 0, 1),
            Padding = new Thickness(12, 6),
            Child = new WrapPanel
            {
                Orientation = Orientation.Horizontal,
                Children =
                {
                    new TextBlock { Text = "GEN5W STUDIO", FontWeight = FontWeight.Bold, FontSize = 15, Foreground = UiHelpers.AccentBrush, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(0, 0, 10, 0) },
                    newBtn,
                    new TextBlock { Text = "Theme:", Foreground = UiHelpers.TextMuted, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(4, 0, 4, 0) },
                    themeSelectorCombo,
                    openBtn, recentBtn, saveBtn, saveAsBtn,
                    exportUsbBtn, storeBtn, uploadStoreBtn, aiBtn, whatsNewBtn,
                    topBarCheck,
                    new TextBlock { Text = "HV %", Foreground = UiHelpers.TextMuted, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(6, 0, 2, 0) },
                    hvSlider, hvReadout,
                    new TextBlock { Text = "EXT", Foreground = UiHelpers.TextMuted, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(6, 0, 2, 0) },
                    tempSlider, tempReadout,
                    chargingCheck, parkCheck, mediaPlayCheck, dayModeCheck, simMapSourceCombo, snapPreviewBtn
                }
            }
        };

        // Left Hierarchy
        hierarchyTree.ItemTemplate = new FuncTreeDataTemplate<LayoutNodeModel>(
            (n, _) =>
            {
                var tb = new TextBlock { Text = n.DisplayLabel, Foreground = UiHelpers.TextPrimary, FontSize = 12 };
                n.PropertyChanged += (_, e) =>
                {
                    if (e.PropertyName == nameof(LayoutNodeModel.DisplayLabel))
                        tb.Text = n.DisplayLabel;
                };
                return tb;
            },
            n => n.TreeChildren ?? Array.Empty<LayoutNodeModel>());
        hierarchyTree.SelectionChanged += (_, _) =>
        {
            if (suppressEvents) return;
            if (hierarchyTree.SelectedItem is LayoutNodeModel node) SelectNodeFromTree(node);
        };

        var addPanelBtn = UiHelpers.StyledButton("+ Panel", "#FF1E3A8A", "#FF3B82F6");
        addPanelBtn.Click += (_, _) => AddChildNode(isPanel: true);
        var addWidgetBtn = UiHelpers.StyledButton("+ Tile", "#FF0F766E", "#FF14B8A6");
        addWidgetBtn.Click += (_, _) => AddChildNode(isPanel: false);
        var addNowPlayingBtn = UiHelpers.StyledButton("+ Now Playing", "#FF1E294B", "#FF60A5FA");
        addNowPlayingBtn.Click += (_, _) => AddPresetNode(PresetCatalog.CreatePresetNowPlayingCardPanel());
        var addMiniPlayerBtn = UiHelpers.StyledButton("+ Mini Player", "#FF1E294B", "#FF60A5FA");
        addMiniPlayerBtn.Click += (_, _) => AddPresetNode(PresetCatalog.CreatePresetNowPlayingStripPanel());
        var addEvHeroBtn = UiHelpers.StyledButton("+ EV Hero", "#FF0D3B4C", "#FF0284C7");
        addEvHeroBtn.Click += (_, _) => AddPresetNode(PresetCatalog.CreatePresetEvHeroPanel());
        var addLiveMapBtn = UiHelpers.StyledButton("+ Live Map", "#FF0D3B4C", "#FF0284C7");
        addLiveMapBtn.Click += (_, _) => AddPresetNode(PresetCatalog.CreateLiveMapWidget());
        var dupBtn = UiHelpers.StyledButton("Duplicate");
        dupBtn.Click += (_, _) => DuplicateSelectedNode();
        var delBtn = UiHelpers.StyledButton("Delete", "#FF5F1D1D", "#FFEF4444");
        delBtn.Click += (_, _) => DeleteSelectedNode();
        var upBtn = UiHelpers.StyledButton("Up");
        upBtn.Click += (_, _) => MoveSelectedNode(-1);
        var downBtn = UiHelpers.StyledButton("Down");
        downBtn.Click += (_, _) => MoveSelectedNode(1);

        var leftGrid = new Grid { RowDefinitions = new RowDefinitions("Auto,*,Auto") };
        leftGrid.Children.Add(new TextBlock { Text = "LAYOUT HIERARCHY", FontWeight = FontWeight.Bold, Foreground = new SolidColorBrush(Color.Parse("#FF7DD3FC")), Margin = new Thickness(2, 2, 0, 8) });
        Grid.SetRow(hierarchyTree, 1);
        leftGrid.Children.Add(hierarchyTree);
        var leftBtns = new WrapPanel { Margin = new Thickness(0, 8, 0, 0), Children = { addPanelBtn, addWidgetBtn, addLiveMapBtn, addNowPlayingBtn, addMiniPlayerBtn, addEvHeroBtn, dupBtn, delBtn, upBtn, downBtn } };
        Grid.SetRow(leftBtns, 2);
        leftGrid.Children.Add(leftBtns);
        leftSidebarPanel = new Border
        {
            Background = UiHelpers.PanelBg,
            BorderBrush = UiHelpers.BorderSubtle,
            BorderThickness = new Thickness(0, 0, 1, 0),
            Padding = new Thickness(10),
            Child = leftGrid
        };

        // Center Canvas + Empty Overlay
        clockSectionPanel = BuildClockSectionPanel();
        dayOverrideSectionPanel = BuildNodeDayOverridePanel();
        studioCanvas.NodeSelected += n =>
        {
            if (suppressEvents) return;
            CommitInspectorToSelectedNode();
            selectedNode = n;
            BindSelectedInspector();
        };
        studioCanvas.PackMutated += () =>
        {
            PushUndoSnapshot();
            BindSelectedInspector();
            SaveCurrentTheme(quiet: true);
        };

        var emptyNewBtn = UiHelpers.StyledButton("+ Create New Theme", "#FF0F766E", "#FF14B8A6");
        emptyNewBtn.Click += async (_, _) => await OnNewThemeClickAsync();
        var emptyOpenBtn = UiHelpers.StyledButton("Open Theme / Pack Folder...", "#FF1E3A8A", "#FF3B82F6");
        emptyOpenBtn.Click += async (_, _) => await OnOpenFolderClickAsync();
        var emptyStoreBtn = UiHelpers.StyledButton("Browse Theme Store", "#FF1E3A8A", "#FF3B82F6");
        emptyStoreBtn.Click += async (_, _) => await OnOpenThemeStoreAsync();
        var emptyUsbBtn = UiHelpers.StyledButton("Prepare NEMESIS USB Installer", "#FF065F46", "#FF10B981");
        emptyUsbBtn.Click += async (_, _) => await OnExportUsbClickAsync();

        emptyWorkspaceOverlay = new Border
        {
            Background = new SolidColorBrush(Color.Parse("#E6070B12")),
            Child = new StackPanel
            {
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center,
                Spacing = 12,
                MaxWidth = 520,
                Children =
                {
                    new TextBlock { Text = $"GEN5W STUDIO v{PresetCatalog.StudioVersion} (macOS)", FontSize = 22, FontWeight = FontWeight.Bold, Foreground = UiHelpers.AccentBrush, HorizontalAlignment = HorizontalAlignment.Center },
                    new TextBlock { Text = "Create a new theme, open an existing ThemePack folder, or download community themes from market.ioniqthemes.com.", TextWrapping = TextWrapping.Wrap, TextAlignment = TextAlignment.Center, Foreground = UiHelpers.TextMuted },
                    new WrapPanel { HorizontalAlignment = HorizontalAlignment.Center, Children = { emptyNewBtn, emptyOpenBtn, emptyStoreBtn, emptyUsbBtn } }
                }
            }
        };

        var centerHost = new Grid { Margin = new Thickness(10), Children = { studioCanvas, emptyWorkspaceOverlay } };

        // Right Inspector
        rightInspectorScroll = BuildInspectorPanel();

        var workbench = new Grid { ColumnDefinitions = new ColumnDefinitions("290,*,410") };
        workbench.Children.Add(leftSidebarPanel);
        Grid.SetColumn(centerHost, 1); workbench.Children.Add(centerHost);
        var rightWrap = new Border
        {
            Background = UiHelpers.PanelBg,
            BorderBrush = UiHelpers.BorderSubtle,
            BorderThickness = new Thickness(1, 0, 0, 0),
            Padding = new Thickness(12),
            Child = rightInspectorScroll
        };
        Grid.SetColumn(rightWrap, 2); workbench.Children.Add(rightWrap);

        var footerBar = new Border
        {
            Background = UiHelpers.PanelBg,
            BorderBrush = UiHelpers.BorderSubtle,
            BorderThickness = new Thickness(0, 1, 0, 0),
            Padding = new Thickness(12, 5),
            Child = new DockPanel
            {
                Children = { workspacePathText, statusFooterText }
            }
        };
        DockPanel.SetDock(workspacePathText, Dock.Right);

        var shell = new Grid { RowDefinitions = new RowDefinitions("Auto,*,Auto") };
        shell.Children.Add(topToolbar);
        Grid.SetRow(workbench, 1); shell.Children.Add(workbench);
        Grid.SetRow(footerBar, 2); shell.Children.Add(footerBar);
        Content = shell;

        KeyDown += (_, e) =>
        {
            if (e.KeyModifiers.HasFlag(KeyModifiers.Meta) || e.KeyModifiers.HasFlag(KeyModifiers.Control))
            {
                if (e.Key == Key.Z) { PerformUndo(); e.Handled = true; }
                else if (e.Key == Key.Y) { PerformRedo(); e.Handled = true; }
                else if (e.Key == Key.S) { SaveCurrentTheme(); e.Handled = true; }
            }
        };

        PopulateStaticDropdowns();
        ApplyWorkspaceActiveState();

        if (allowFirstRunDialogs && !IsSelfTestProcess())
        {
            Opened += async (_, _) => await MaybeShowWhatsNewOnFirstRunAsync();
        }
    }

    private static bool IsSelfTestProcess()
    {
        try
        {
            return Environment.GetCommandLineArgs().Any(a => string.Equals(a, "--self-test", StringComparison.OrdinalIgnoreCase));
        }
        catch
        {
            return false;
        }
    }

    private async Task MaybeShowWhatsNewOnFirstRunAsync()
    {
        if (!allowFirstRunDialogs || IsSelfTestProcess()) return;
        if (!WhatsNewTracker.ShouldShowForVersion(PresetCatalog.StudioVersion)) return;
        WhatsNewTracker.MarkSeen(PresetCatalog.StudioVersion);
        try
        {
            await new WhatsNewDialog().ShowDialog(this);
        }
        catch
        {
            // Ignore on headless/non-interactive launch
        }
    }

    private ScrollViewer BuildInspectorPanel()
    {
        var sp = new StackPanel { Spacing = 4 };

        var importBgBtn = UiHelpers.StyledButton("Import Wallpaper...", "#FF0F766E", "#FF14B8A6");
        importBgBtn.Click += async (_, _) => await OnImportWallpaperAsync();
        var importVideoBtn = UiHelpers.StyledButton("Import GIF/Video...", "#FF4C1D95", "#FF8B5CF6");
        importVideoBtn.Click += async (_, _) => await OnImportAnimatedBackdropAsync();
        var importIconBtn = UiHelpers.StyledButton("Import SVG/Img...");
        importIconBtn.Click += async (_, _) => await OnImportIconOrImageAsync();
        var importFontBtn = UiHelpers.StyledButton("Import Font...");
        importFontBtn.Click += async (_, _) => await OnImportFontAsync();

        sp.Children.Add(UiHelpers.SectionHeader("THEME & BACKDROP"));
        sp.Children.Add(UiHelpers.FieldLabel("Theme Name")); sp.Children.Add(packNameBox);
        sp.Children.Add(UiHelpers.FieldLabel("Theme ID")); sp.Children.Add(packIdBox);
        sp.Children.Add(UiHelpers.FieldLabel("Author")); sp.Children.Add(packAuthorBox);
        sp.Children.Add(UiHelpers.FieldLabel("Category")); sp.Children.Add(packCatCombo);
        sp.Children.Add(UiHelpers.FieldLabel("Speed Unit / Temp Unit"));
        sp.Children.Add(TwoCol(speedUnitCombo, tempUnitCombo));
        sp.Children.Add(UiHelpers.FieldLabel("Background Type")); sp.Children.Add(bgTypeCombo);
        sp.Children.Add(UiHelpers.FieldLabel("Backdrop Primary / Secondary"));
        sp.Children.Add(TwoCol(WithPicker(bgPrimaryBox), WithPicker(bgSecondaryBox)));
        sp.Children.Add(UiHelpers.FieldLabel("Backdrop Accent / Asset Path"));
        sp.Children.Add(TwoCol(WithPicker(bgAccentBox), bgAssetBox));
        sp.Children.Add(new WrapPanel { Margin = new Thickness(0, 4, 0, 4), Children = { importBgBtn, importVideoBtn, importIconBtn, importFontBtn } });

        // Speed-Linked Backdrop FPS (Optional)
        var clearBgSpeedBtn = UiHelpers.StyledButton("Clear");
        clearBgSpeedBtn.Padding = new Thickness(6, 2);
        clearBgSpeedBtn.FontSize = 11;
        clearBgSpeedBtn.Click += (_, _) => OnClearBgAnimSpeed();
        var bgSpeedHdr = new DockPanel();
        DockPanel.SetDock(clearBgSpeedBtn, Dock.Right);
        bgSpeedHdr.Children.Add(clearBgSpeedBtn);
        bgSpeedHdr.Children.Add(new TextBlock { Text = "SPEED-LINKED BACKDROP FPS (OPTIONAL)", FontWeight = FontWeight.Bold, FontSize = 11.5, Foreground = new SolidColorBrush(Color.Parse("#FF7DD3FC")), VerticalAlignment = VerticalAlignment.Center });
        ToolTip.SetTip(bgAnimSpeedKeyBox, "Telemetry key driving animated backdrop FPS (e.g. speed_mph, speed_kmh, car.speed, engine.rpm). Leave blank for static FPS.");
        ToolTip.SetTip(bgAnimMinFpsBox, "Min FPS (0..30; 0 pauses animation when stopped)");
        ToolTip.SetTip(bgAnimMaxFpsBox, "Max FPS (1..30; capped at 30 FPS on head unit)");
        ToolTip.SetTip(bgAnimRangeMinBox, "Telemetry value mapped to Min FPS (e.g. 0)");
        ToolTip.SetTip(bgAnimRangeMaxBox, "Telemetry value mapped to Max FPS (e.g. 88)");
        sp.Children.Add(new Border
        {
            Background = new SolidColorBrush(Color.Parse("#FF111C2E")),
            BorderBrush = new SolidColorBrush(Color.Parse("#FF334E73")),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(6),
            Padding = new Thickness(8),
            Margin = new Thickness(0, 4, 0, 4),
            Child = new StackPanel
            {
                Spacing = 4,
                Children =
                {
                    bgSpeedHdr,
                    UiHelpers.FieldLabel("Speed Key"),
                    bgAnimSpeedKeyBox,
                    FourCol(Labeled("Min FPS", bgAnimMinFpsBox), Labeled("Max FPS", bgAnimMaxFpsBox), Labeled("Range Min", bgAnimRangeMinBox), Labeled("Range Max", bgAnimRangeMaxBox))
                }
            }
        });

        // Day Mode Backdrop Override (Optional)
        var clearBgDayBtn = UiHelpers.StyledButton("Clear Day");
        clearBgDayBtn.Padding = new Thickness(6, 2);
        clearBgDayBtn.FontSize = 11;
        clearBgDayBtn.Click += (_, _) => OnClearBgDay();
        var bgDayHdr = new DockPanel();
        DockPanel.SetDock(clearBgDayBtn, Dock.Right);
        bgDayHdr.Children.Add(clearBgDayBtn);
        bgDayHdr.Children.Add(new TextBlock { Text = "DAY MODE BACKDROP OVERRIDE (OPTIONAL)", FontWeight = FontWeight.Bold, FontSize = 11.5, Foreground = new SolidColorBrush(Color.Parse("#FFFBBF24")), VerticalAlignment = VerticalAlignment.Center });
        var importDayBgBtn = UiHelpers.StyledButton("+ Day Img");
        importDayBgBtn.Click += async (_, _) => await OnImportDayWallpaperAsync();
        var bgDayImgRow = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto") };
        bgDayImgRow.Children.Add(bgDayBitmapBox);
        Grid.SetColumn(importDayBgBtn, 1);
        bgDayImgRow.Children.Add(importDayBgBtn);
        sp.Children.Add(new Border
        {
            Background = new SolidColorBrush(Color.Parse("#FF111C2E")),
            BorderBrush = new SolidColorBrush(Color.Parse("#FF334E73")),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(6),
            Padding = new Thickness(8),
            Margin = new Thickness(0, 4, 0, 4),
            Child = new StackPanel
            {
                Spacing = 4,
                Children =
                {
                    bgDayHdr,
                    TwoCol(Labeled("Day Primary", WithPicker(bgDayPrimaryBox)), Labeled("Day Secondary", WithPicker(bgDaySecondaryBox))),
                    TwoCol(Labeled("Day Accent", WithPicker(bgDayAccentBox)), Labeled("Day Dim", WithPicker(bgDayDimBox))),
                    UiHelpers.FieldLabel("Day Wallpaper / Frames Asset"),
                    bgDayImgRow
                }
            }
        });

        sp.Children.Add(UiHelpers.SectionHeader("SELECTED NODE"));
        sp.Children.Add(TwoCol(Labeled("ID", nodeIdBox), Labeled("Kind / Layout", nodeTypeCombo)));
        sp.Children.Add(UiHelpers.FieldLabel("Title / Text (supports {hv.soc})")); sp.Children.Add(titleBox);
        sp.Children.Add(TwoCol(Labeled("Subtitle", subtitleBox), Labeled("Badge", badgeBox)));
        sp.Children.Add(UiHelpers.FieldLabel("Telemetry Sensor")); sp.Children.Add(sensorCombo);
        sp.Children.Add(ThreeCol(Labeled("Unit", unitBox), Labeled("Min", minValBox), Labeled("Max", maxValBox)));
        sp.Children.Add(UiHelpers.FieldLabel("Icon / Image Asset")); sp.Children.Add(iconCombo);

        sp.Children.Add(clockSectionPanel);

        // Live Map Inspector Section (kind == live_map)
        liveMapSectionPanel.Children.Add(UiHelpers.SectionHeader("LIVE MAP SETTINGS (PHONE AA & CAR NAV)"));
        liveMapSectionPanel.Children.Add(TwoCol(Labeled("Map Source", mapSourceCombo), Labeled("Fallback Scale", mapFallbackScaleCombo)));
        var fbPickBtn = UiHelpers.StyledButton("+ Img");
        fbPickBtn.Click += async (_, _) => await OnImportMapFallbackAsync();
        var fbClrBtn = UiHelpers.StyledButton("Clr");
        fbClrBtn.Click += (_, _) => { mapFallbackBox.Text = ""; CommitInspectorToSelectedNode(); };
        var fbRow = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto,Auto") };
        fbRow.Children.Add(mapFallbackBox); Grid.SetColumn(fbPickBtn, 1); fbRow.Children.Add(fbPickBtn); Grid.SetColumn(fbClrBtn, 2); fbRow.Children.Add(fbClrBtn);
        liveMapSectionPanel.Children.Add(UiHelpers.FieldLabel("Fallback Image (shown when map is off)"));
        liveMapSectionPanel.Children.Add(fbRow);

        var maskPickBtn = UiHelpers.StyledButton("+ PNG");
        maskPickBtn.Click += async (_, _) => await OnImportMapMaskAsync(isCar: false);
        var maskClrBtn = UiHelpers.StyledButton("Clr");
        maskClrBtn.Click += (_, _) => { mapMaskBox.Text = ""; CommitInspectorToSelectedNode(); };
        var maskRow = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto,Auto") };
        maskRow.Children.Add(mapMaskBox); Grid.SetColumn(maskPickBtn, 1); maskRow.Children.Add(maskPickBtn); Grid.SetColumn(maskClrBtn, 2); maskRow.Children.Add(maskClrBtn);
        liveMapSectionPanel.Children.Add(UiHelpers.FieldLabel("Map Alpha Mask PNG (mapMask)"));
        liveMapSectionPanel.Children.Add(maskRow);

        var maskCarPickBtn = UiHelpers.StyledButton("+ PNG");
        maskCarPickBtn.Click += async (_, _) => await OnImportMapMaskAsync(isCar: true);
        var maskCarClrBtn = UiHelpers.StyledButton("Clr");
        maskCarClrBtn.Click += (_, _) => { mapMaskCarBox.Text = ""; CommitInspectorToSelectedNode(); };
        var maskCarRow = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto,Auto") };
        maskCarRow.Children.Add(mapMaskCarBox); Grid.SetColumn(maskCarPickBtn, 1); maskCarRow.Children.Add(maskCarPickBtn); Grid.SetColumn(maskCarClrBtn, 2); maskCarRow.Children.Add(maskCarClrBtn);
        liveMapSectionPanel.Children.Add(UiHelpers.FieldLabel("Car Map Mask PNG (mapMaskCar, optional)"));
        liveMapSectionPanel.Children.Add(maskCarRow);

        liveMapSectionPanel.Children.Add(TwoCol(Labeled("Phone Night Tint", mapPhoneNightPresetCombo), Labeled("Phone Day Tint", mapPhoneDayPresetCombo)));
        liveMapSectionPanel.Children.Add(TwoCol(Labeled("Car Night Tint", mapCarNightPresetCombo), Labeled("Car Day Tint", mapCarDayPresetCombo)));
        liveMapSectionPanel.Children.Add(new Expander
        {
            Header = "Advanced: Custom 20-Float Color Matrices",
            Foreground = UiHelpers.TextMuted,
            Content = new StackPanel
            {
                Spacing = 3,
                Children =
                {
                    UiHelpers.FieldLabel("phoneColorMatrix (20 floats)"), mapPhoneNightMatrixBox,
                    UiHelpers.FieldLabel("phoneDayColorMatrix (20 floats)"), mapPhoneDayMatrixBox,
                    UiHelpers.FieldLabel("carColorMatrix (20 floats)"), mapCarNightMatrixBox,
                    UiHelpers.FieldLabel("carDayColorMatrix (20 floats)"), mapCarDayMatrixBox
                }
            }
        });
        sp.Children.Add(liveMapSectionPanel);

        sp.Children.Add(UiHelpers.SectionHeader("LAYOUT & GEOMETRY"));
        sp.Children.Add(FourCol(Labeled("X", boundsXBox), Labeled("Y", boundsYBox), Labeled("W", boundsWBox), Labeled("H", boundsHBox)));
        sp.Children.Add(FourCol(Labeled("Width", widthBox), Labeled("Height", heightBox), Labeled("Flex", flexBox), Labeled("Gap", gapBox)));
        sp.Children.Add(ThreeCol(Labeled("Cols", colsBox), Labeled("Rows", rowsBox), Labeled("PageTitle", pageTitleBox)));
        ToolTip.SetTip(swipeEnabledCheck, "When unchecked, this page is hidden from swipe gestures and page indicator bars — drivers can still open it via a goto_page button.");
        swipeEnabledCheck.IsVisible = false;
        sp.Children.Add(swipeEnabledCheck);

        // Conditional Visibility (for both panels & widgets)
        var visHeaderRow = new DockPanel { Margin = new Thickness(0, 8, 0, 0) };
        var clearVisBtn = UiHelpers.StyledButton("Clear");
        clearVisBtn.Padding = new Thickness(6, 2);
        clearVisBtn.FontSize = 11;
        clearVisBtn.Click += (_, _) => OnClearVisibilityRule();
        DockPanel.SetDock(clearVisBtn, Dock.Right);
        visHeaderRow.Children.Add(clearVisBtn);
        visHeaderRow.Children.Add(UiHelpers.SectionHeader("CONDITIONAL VISIBILITY (SHOW / HIDE)"));
        visibilitySectionPanel.Children.Add(visHeaderRow);
        visibilitySectionPanel.Children.Add(UiHelpers.FieldLabel("Quick Preset (one-click rule)"));
        visibilitySectionPanel.Children.Add(visibilityPresetCombo);

        var visHelpBtn = new Button
        {
            Content = "?",
            Width = 22,
            Height = 20,
            Padding = new Thickness(0),
            FontSize = 11,
            FontWeight = FontWeight.Bold,
            Background = Avalonia.Media.Brush.Parse("#FF0E3554"),
            BorderBrush = Avalonia.Media.Brush.Parse("#FF38BDF8"),
            Foreground = Avalonia.Media.Brush.Parse("#FF7DD3FC"),
            HorizontalContentAlignment = HorizontalAlignment.Center,
            VerticalContentAlignment = VerticalAlignment.Center
        };
        ToolTip.SetTip(visHelpBtn, "How Show When expressions, operators, and Keep Space vs Collapse work");
        visHelpBtn.Click += (_, _) => ShowVisibilityHelpDialog();
        var showWhenHdr = new DockPanel();
        DockPanel.SetDock(visHelpBtn, Dock.Right);
        showWhenHdr.Children.Add(visHelpBtn);
        showWhenHdr.Children.Add(UiHelpers.FieldLabel("Show When (optional rule)"));
        var showWhenCol = new StackPanel { Spacing = 2 };
        showWhenCol.Children.Add(showWhenHdr);
        ToolTip.SetTip(visibleWhenBox, "Leave blank to always show. Example: gear.park, !gear.park, speed_mph >= 30, charging");
        showWhenCol.Children.Add(visibleWhenBox);
        visibilitySectionPanel.Children.Add(TwoCol(showWhenCol, Labeled("When Hidden", hideModeCombo)));
        visibilitySectionPanel.Children.Add(visibilityStatusText);
        sp.Children.Add(visibilitySectionPanel);

        sp.Children.Add(UiHelpers.SectionHeader("STYLE & TYPOGRAPHY"));
        sp.Children.Add(transparentCheck);
        sp.Children.Add(TwoCol(Labeled("BgColor", WithPicker(bgColBox)), Labeled("BgEndColor", WithPicker(bgEndColBox))));
        sp.Children.Add(TwoCol(Labeled("BorderColor", WithPicker(borderColBox)), Labeled("AccentColor", WithPicker(accentColBox))));
        sp.Children.Add(TwoCol(Labeled("TextColor", WithPicker(textColBox)), Labeled("SubTextColor", WithPicker(subTextColBox))));
        sp.Children.Add(TwoCol(Labeled("IconTint", WithPicker(iconTintBox)), Labeled("Opacity (0-1)", opacityBox)));
        sp.Children.Add(FourCol(Labeled("Radius", cornerRadiusBox), Labeled("BorderW", borderWBox), Labeled("TitlePx", titleSizeBox), Labeled("SubPx", subSizeBox)));
        sp.Children.Add(TwoCol(Labeled("IconSizePx", iconSizeBox), Labeled("Align", textAlignCombo)));
        sp.Children.Add(TwoCol(Labeled("Font", fontCombo), Labeled("Weight", fontWeightCombo)));

        var importNodeAnimBtn = UiHelpers.StyledButton("+ Anim Bg");
        importNodeAnimBtn.Click += async (_, _) => await OnImportNodeAnimAsync();
        var nodeAnimRefRow = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto") };
        nodeAnimRefRow.Children.Add(nodeBgAnimBox);
        Grid.SetColumn(importNodeAnimBtn, 1);
        nodeAnimRefRow.Children.Add(importNodeAnimBtn);
        nodeAnimBgSection.Children.Add(UiHelpers.FieldLabel("Card / Animated Background (bgAnimAsset)"));
        nodeAnimBgSection.Children.Add(nodeAnimRefRow);

        var clearNodeSpeedBtn = UiHelpers.StyledButton("Clear");
        clearNodeSpeedBtn.Padding = new Thickness(6, 2);
        clearNodeSpeedBtn.FontSize = 11;
        clearNodeSpeedBtn.Click += (_, _) => OnClearNodeAnimSpeed();
        var nodeSpeedHdr = new DockPanel();
        DockPanel.SetDock(clearNodeSpeedBtn, Dock.Right);
        nodeSpeedHdr.Children.Add(clearNodeSpeedBtn);
        nodeSpeedHdr.Children.Add(new TextBlock { Text = "SPEED-LINKED ANIMATION FPS (OPTIONAL)", FontWeight = FontWeight.Bold, FontSize = 11.5, Foreground = new SolidColorBrush(Color.Parse("#FF7DD3FC")), VerticalAlignment = VerticalAlignment.Center });
        ToolTip.SetTip(nodeAnimSpeedKeyBox, "Telemetry key driving bgAnimAsset frame rate (e.g. speed_mph, speed_kmh, car.speed, engine.rpm). Leave blank for static FPS.");
        ToolTip.SetTip(nodeAnimMinFpsBox, "Min FPS (0..30; 0 pauses animation when stopped)");
        ToolTip.SetTip(nodeAnimMaxFpsBox, "Max FPS (1..30; capped at 30 FPS on head unit)");
        ToolTip.SetTip(nodeAnimRangeMinBox, "Telemetry value mapped to Min FPS (e.g. 0)");
        ToolTip.SetTip(nodeAnimRangeMaxBox, "Telemetry value mapped to Max FPS (e.g. 88)");
        nodeAnimBgSection.Children.Add(new Border
        {
            Background = new SolidColorBrush(Color.Parse("#FF111C2E")),
            BorderBrush = new SolidColorBrush(Color.Parse("#FF334E73")),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(6),
            Padding = new Thickness(8),
            Margin = new Thickness(0, 4, 0, 2),
            Child = new StackPanel
            {
                Spacing = 4,
                Children =
                {
                    nodeSpeedHdr,
                    UiHelpers.FieldLabel("Speed Key"),
                    nodeAnimSpeedKeyBox,
                    FourCol(Labeled("Min FPS", nodeAnimMinFpsBox), Labeled("Max FPS", nodeAnimMaxFpsBox), Labeled("Range Min", nodeAnimRangeMinBox), Labeled("Range Max", nodeAnimRangeMaxBox))
                }
            }
        });
        sp.Children.Add(nodeAnimBgSection);

        sp.Children.Add(dayOverrideSectionPanel);

        sp.Children.Add(UiHelpers.SectionHeader("TAP ACTION & ANIMATION"));
        sp.Children.Add(UiHelpers.FieldLabel("Action Preset")); sp.Children.Add(actionPresetCombo);
        var cmdHelpBtn = new Button
        {
            Content = "?",
            Width = 22,
            Height = 20,
            Padding = new Thickness(0),
            FontSize = 11,
            FontWeight = FontWeight.Bold,
            Background = Avalonia.Media.Brush.Parse("#FF0E3554"),
            BorderBrush = Avalonia.Media.Brush.Parse("#FF38BDF8"),
            Foreground = Avalonia.Media.Brush.Parse("#FF7DD3FC"),
            HorizontalContentAlignment = HorizontalAlignment.Center,
            VerticalContentAlignment = VerticalAlignment.Center
        };
        ToolTip.SetTip(cmdHelpBtn, "How launch_search, fuzzy app matching, and slot:* work");
        cmdHelpBtn.Click += (_, _) => ShowAppSearchHelpDialog();
        var cmdHeaderRow = new DockPanel();
        DockPanel.SetDock(cmdHelpBtn, Dock.Right);
        cmdHeaderRow.Children.Add(cmdHelpBtn);
        cmdHeaderRow.Children.Add(UiHelpers.FieldLabel("Cmd / App Search"));
        var cmdCol = new StackPanel { Spacing = 2 };
        cmdCol.Children.Add(cmdHeaderRow);
        cmdCol.Children.Add(actionCmdBox);
        sp.Children.Add(TwoCol(Labeled("Action Type", actionTypeCombo), cmdCol));
        sp.Children.Add(TwoCol(Labeled("Package", actionPkgBox), Labeled("Class", actionClsBox)));
        sp.Children.Add(UiHelpers.FieldLabel("Idle Animation")); sp.Children.Add(idleEffectCombo);

        var applyBtn = UiHelpers.StyledButton("Apply Inspector Changes", "#FF1E3A8A", "#FF3B82F6");
        applyBtn.Margin = new Thickness(0, 10, 0, 16);
        applyBtn.Click += (_, _) => CommitInspectorToSelectedNode();
        sp.Children.Add(applyBtn);

        WireAutoCommit(packNameBox, packIdBox, packAuthorBox, bgPrimaryBox, bgSecondaryBox, bgAccentBox, bgAssetBox,
            bgAnimSpeedKeyBox, bgAnimMinFpsBox, bgAnimMaxFpsBox, bgAnimRangeMinBox, bgAnimRangeMaxBox,
            bgDayPrimaryBox, bgDaySecondaryBox, bgDayAccentBox, bgDayDimBox, bgDayBitmapBox,
            nodeIdBox, titleBox, subtitleBox, badgeBox, unitBox, minValBox, maxValBox, clockFormatBox,
            mapFallbackBox, mapMaskBox, mapMaskCarBox, mapPhoneNightMatrixBox, mapPhoneDayMatrixBox, mapCarNightMatrixBox, mapCarDayMatrixBox,
            dayBgColBox, dayTextColBox, dayBorderColBox, dayAccentColBox, dayImageBox,
            boundsXBox, boundsYBox, boundsWBox, boundsHBox, widthBox, heightBox, flexBox, gapBox, colsBox, rowsBox, pageTitleBox, visibleWhenBox,
            bgColBox, bgEndColBox, borderColBox, accentColBox, textColBox, subTextColBox, iconTintBox,
            cornerRadiusBox, borderWBox, titleSizeBox, subSizeBox, iconSizeBox, opacityBox,
            nodeBgAnimBox, nodeAnimSpeedKeyBox, nodeAnimMinFpsBox, nodeAnimMaxFpsBox, nodeAnimRangeMinBox, nodeAnimRangeMaxBox,
            actionCmdBox, actionPkgBox, actionClsBox);

        WireComboCommit(packCatCombo, speedUnitCombo, tempUnitCombo, bgTypeCombo, nodeTypeCombo, sensorCombo,
            iconCombo, textAlignCombo, fontCombo, fontWeightCombo, actionTypeCombo, idleEffectCombo, hideModeCombo,
            mapSourceCombo, mapFallbackScaleCombo);
        mapPhoneNightPresetCombo.SelectionChanged += (_, _) => OnMapTintPresetPicked(mapPhoneNightPresetCombo, mapPhoneNightMatrixBox);
        mapPhoneDayPresetCombo.SelectionChanged += (_, _) => OnMapTintPresetPicked(mapPhoneDayPresetCombo, mapPhoneDayMatrixBox);
        mapCarNightPresetCombo.SelectionChanged += (_, _) => OnMapTintPresetPicked(mapCarNightPresetCombo, mapCarNightMatrixBox);
        mapCarDayPresetCombo.SelectionChanged += (_, _) => OnMapTintPresetPicked(mapCarDayPresetCombo, mapCarDayMatrixBox);
        transparentCheck.IsCheckedChanged += (_, _) => { if (!suppressEvents) CommitInspectorToSelectedNode(); };
        clockUppercaseCheck.IsCheckedChanged += (_, _) => { if (!suppressEvents) CommitInspectorToSelectedNode(); };
        swipeEnabledCheck.IsCheckedChanged += (_, _) => { if (!suppressEvents) CommitInspectorToSelectedNode(); };
        visibilityPresetCombo.SelectionChanged += (_, _) => OnVisibilityPresetPicked();
        actionPresetCombo.SelectionChanged += (_, _) => OnActionPresetPicked();

        return new ScrollViewer { Content = sp };
    }

    private Control WithPicker(TextBox tb)
    {
        var btn = new Button { Content = "\u25A3", Padding = new Thickness(6, 2), Margin = new Thickness(4, 0, 0, 0) };
        btn.Click += async (_, _) =>
        {
            var dlg = new ColorPickerDialog(tb.Text);
            await dlg.ShowDialog(this);
            if (dlg.Accepted) { tb.Text = dlg.ResultHex; CommitInspectorToSelectedNode(); }
        };
        var g = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto") };
        g.Children.Add(tb);
        Grid.SetColumn(btn, 1); g.Children.Add(btn);
        return g;
    }

    private static StackPanel Labeled(string label, Control c) => new() { Children = { UiHelpers.FieldLabel(label), c } };
    private static Grid TwoCol(Control a, Control b) { var g = new Grid { ColumnDefinitions = new ColumnDefinitions("*,*") }; a.Margin = new Thickness(0, 0, 4, 0); b.Margin = new Thickness(4, 0, 0, 0); g.Children.Add(a); Grid.SetColumn(b, 1); g.Children.Add(b); return g; }
    private static Grid ThreeCol(Control a, Control b, Control c) { var g = new Grid { ColumnDefinitions = new ColumnDefinitions("*,*,*") }; a.Margin = new Thickness(0, 0, 3, 0); b.Margin = new Thickness(3, 0, 3, 0); c.Margin = new Thickness(3, 0, 0, 0); g.Children.Add(a); Grid.SetColumn(b, 1); g.Children.Add(b); Grid.SetColumn(c, 2); g.Children.Add(c); return g; }
    private static Grid FourCol(Control a, Control b, Control c, Control d) { var g = new Grid { ColumnDefinitions = new ColumnDefinitions("*,*,*,*") }; a.Margin = new Thickness(0, 0, 3, 0); b.Margin = new Thickness(2, 0, 2, 0); c.Margin = new Thickness(2, 0, 2, 0); d.Margin = new Thickness(3, 0, 0, 0); g.Children.Add(a); Grid.SetColumn(b, 1); g.Children.Add(b); Grid.SetColumn(c, 2); g.Children.Add(c); Grid.SetColumn(d, 3); g.Children.Add(d); return g; }

    private void WireAutoCommit(params TextBox[] boxes)
    {
        foreach (var b in boxes) b.LostFocus += (_, _) => { if (!suppressEvents) CommitInspectorToSelectedNode(); };
    }

    private void WireComboCommit(params ComboBox[] combos)
    {
        foreach (var c in combos) c.SelectionChanged += (_, _) => { if (!suppressEvents) CommitInspectorToSelectedNode(); };
    }

    private void PopulateStaticDropdowns()
    {
        foreach (string c in PresetCatalog.ThemeCategories) packCatCombo.Items.Add(c);
        speedUnitCombo.Items.Add("mph"); speedUnitCombo.Items.Add("kmh");
        tempUnitCombo.Items.Add("F"); tempUnitCombo.Items.Add("C");
        foreach (string b in PresetCatalog.BackgroundTypes) bgTypeCombo.Items.Add(b);

        foreach (string k in new[] { "freeform", "flex_row", "flex_col", "grid", "pager" }) nodeTypeCombo.Items.Add(k);
        foreach (string k in PresetCatalog.WidgetKinds) nodeTypeCombo.Items.Add(k);

        foreach (var s in PresetCatalog.TelemetrySensors) if (!s.IsHeader) sensorCombo.Items.Add(s.Key);
        foreach (string f in PresetCatalog.FontPresets) fontCombo.Items.Add(f);
        fontWeightCombo.Items.Add(""); fontWeightCombo.Items.Add("normal"); fontWeightCombo.Items.Add("bold");
        textAlignCombo.Items.Add("left"); textAlignCombo.Items.Add("center"); textAlignCombo.Items.Add("right");
        foreach (string fx in PresetCatalog.IdleEffects) idleEffectCombo.Items.Add(fx);
        foreach (var vp in PresetCatalog.VisibilityPresets) visibilityPresetCombo.Items.Add(vp);
        hideModeCombo.Items.Add("Keep Space (Recommended)");
        hideModeCombo.Items.Add("Collapse");
        mapSourceCombo.Items.Add("Auto (Phone -> Car)");
        mapSourceCombo.Items.Add("Car Nav Only");
        mapSourceCombo.Items.Add("Phone AA Only");
        mapFallbackScaleCombo.Items.Add("cover");
        mapFallbackScaleCombo.Items.Add("fit");
        foreach (var mp in PresetCatalog.MapTintPresets)
        {
            mapPhoneNightPresetCombo.Items.Add(mp);
            mapPhoneDayPresetCombo.Items.Add(mp);
            mapCarNightPresetCombo.Items.Add(mp);
            mapCarDayPresetCombo.Items.Add(mp);
        }
        foreach (var a in PresetCatalog.ActionPresets) if (!a.IsHeader) actionPresetCombo.Items.Add(a);
        foreach (string at in new[] { "none", "preset", "launch_search", "car_cmd", "open_car_controls", "open_drawer", "open_theme_store", "open_themes", "open_switcher", "open_stock_tester", "sxm_info", "launch_stock", "launch_climate", "goto_page", "toggle_bar", "cycle_sound", "toggle_bg", "launch", "broadcast", "root_start", "root_service", "root_broadcast" })
            actionTypeCombo.Items.Add(at);
    }

    private void ShowAppSearchHelpDialog()
    {
        var win = new Window
        {
            Title = PresetCatalog.AppSearchHelpTitle,
            Width = 640,
            Height = 520,
            WindowStartupLocation = WindowStartupLocation.CenterOwner,
            Background = Avalonia.Media.Brush.Parse("#FF0B1220")
        };
        var root = new DockPanel { Margin = new Thickness(18) };
        var header = new TextBlock
        {
            Text = PresetCatalog.AppSearchHelpTitle,
            FontSize = 15,
            FontWeight = FontWeight.Bold,
            Foreground = Avalonia.Media.Brush.Parse("#FF7DD3FC"),
            TextWrapping = TextWrapping.Wrap,
            Margin = new Thickness(0, 0, 0, 10)
        };
        DockPanel.SetDock(header, Dock.Top);
        root.Children.Add(header);

        var closeBtn = UiHelpers.StyledButton("Got It", "#FF0E4A6F", "#FF38BDF8");
        closeBtn.HorizontalAlignment = HorizontalAlignment.Right;
        closeBtn.Margin = new Thickness(0, 12, 0, 0);
        closeBtn.Click += (_, _) => win.Close();
        DockPanel.SetDock(closeBtn, Dock.Bottom);
        root.Children.Add(closeBtn);

        var body = new TextBox
        {
            Text = PresetCatalog.AppSearchHelpText,
            IsReadOnly = true,
            AcceptsReturn = true,
            TextWrapping = TextWrapping.Wrap,
            Background = Avalonia.Media.Brush.Parse("#FF0F172A"),
            Foreground = Avalonia.Media.Brush.Parse("#FFE2E8F0"),
            BorderBrush = Avalonia.Media.Brush.Parse("#FF334155"),
            Padding = new Thickness(12),
            FontSize = 12
        };
        root.Children.Add(body);
        win.Content = root;
        _ = win.ShowDialog(this);
    }

    private void ShowVisibilityHelpDialog()
    {
        var win = new Window
        {
            Title = PresetCatalog.VisibilityHelpTitle,
            Width = 650,
            Height = 540,
            WindowStartupLocation = WindowStartupLocation.CenterOwner,
            Background = Avalonia.Media.Brush.Parse("#FF0B1220")
        };
        var root = new DockPanel { Margin = new Thickness(18) };
        var header = new TextBlock
        {
            Text = PresetCatalog.VisibilityHelpTitle,
            FontSize = 15,
            FontWeight = FontWeight.Bold,
            Foreground = Avalonia.Media.Brush.Parse("#FF7DD3FC"),
            TextWrapping = TextWrapping.Wrap,
            Margin = new Thickness(0, 0, 0, 10)
        };
        DockPanel.SetDock(header, Dock.Top);
        root.Children.Add(header);

        var closeBtn = UiHelpers.StyledButton("Got It", "#FF0E4A6F", "#FF38BDF8");
        closeBtn.HorizontalAlignment = HorizontalAlignment.Right;
        closeBtn.Margin = new Thickness(0, 12, 0, 0);
        closeBtn.Click += (_, _) => win.Close();
        DockPanel.SetDock(closeBtn, Dock.Bottom);
        root.Children.Add(closeBtn);

        var body = new TextBox
        {
            Text = PresetCatalog.VisibilityHelpText,
            IsReadOnly = true,
            AcceptsReturn = true,
            TextWrapping = TextWrapping.Wrap,
            Background = Avalonia.Media.Brush.Parse("#FF0F172A"),
            Foreground = Avalonia.Media.Brush.Parse("#FFE2E8F0"),
            BorderBrush = Avalonia.Media.Brush.Parse("#FF334155"),
            Padding = new Thickness(12),
            FontSize = 12
        };
        root.Children.Add(body);
        win.Content = root;
        _ = win.ShowDialog(this);
    }

    private void ApplyWorkspaceActiveState()
    {
        bool active = HasActiveTheme;
        emptyWorkspaceOverlay.IsVisible = !active;
        leftSidebarPanel.IsEnabled = active;
        rightInspectorScroll.IsEnabled = active;
        saveBtn.IsEnabled = active;
        saveAsBtn.IsEnabled = active;
        uploadStoreBtn.IsEnabled = active;
        snapPreviewBtn.IsEnabled = active;
        themeSelectorCombo.IsEnabled = active;
        RefreshSnapshotButtonBadge();
        if (!active)
        {
            hierarchyTree.ItemsSource = null;
            studioCanvas.Bind(null, null, sim, null);
            workspacePathText.Text = "No theme open";
            statusFooterText.Text = "Ready";
        }
    }

    private void RefreshThemeSelectorCombo(string? selectDir = null)
    {
        suppressThemeSelect = true;
        try
        {
            themeSelectorCombo.Items.Clear();
            var list = workspace.ListActivePackThemes();
            int selIdx = 0;
            for (int i = 0; i < list.Count; i++)
            {
                themeSelectorCombo.Items.Add(list[i]);
                if (!string.IsNullOrEmpty(selectDir) && string.Equals(list[i].Directory, selectDir, StringComparison.OrdinalIgnoreCase))
                    selIdx = i;
            }
            if (list.Count > 0) themeSelectorCombo.SelectedIndex = selIdx;
        }
        finally { suppressThemeSelect = false; }
    }

    private void RefreshIconsAndFontsDropdowns()
    {
        iconCombo.Items.Clear();
        iconCombo.Items.Add("");
        foreach (string i in PresetCatalog.BuiltInIcons) iconCombo.Items.Add(i);
        if (HasActiveTheme && Directory.Exists(workspace.WorkspaceDir))
        {
            foreach (string sub in new[] { "icons", "img" })
            {
                string d = Path.Combine(workspace.WorkspaceDir, sub);
                if (Directory.Exists(d))
                    foreach (string f in Directory.GetFiles(d))
                    {
                        string rel = sub + "/" + Path.GetFileName(f);
                        if (!iconCombo.Items.Contains(rel)) iconCombo.Items.Add(rel);
                    }
            }
        }
        fontCombo.Items.Clear();
        foreach (string f in PresetCatalog.FontPresets) fontCombo.Items.Add(f);
        foreach (string f in workspace.ListAvailableFonts()) if (!fontCombo.Items.Contains(f)) fontCombo.Items.Add(f);
    }

    private void BindWholePack(LayoutNodeModel? selectTarget)
    {
        suppressEvents = true;
        try
        {
            packNameBox.Text = currentPack.Name;
            packIdBox.Text = currentPack.Id;
            packAuthorBox.Text = currentPack.Author;
            packCatCombo.SelectedItem = currentPack.Category;
            speedUnitCombo.SelectedItem = currentPack.Tokens.SpeedUnit;
            tempUnitCombo.SelectedItem = currentPack.Tokens.TempUnit;
            bgTypeCombo.SelectedItem = currentPack.Background.Type;
            bgPrimaryBox.Text = currentPack.Background.PrimaryColor;
            bgSecondaryBox.Text = currentPack.Background.SecondaryColor;
            bgAccentBox.Text = currentPack.Background.AccentColor;
            bgAssetBox.Text = currentPack.Background.Type == "animated_frames" ? currentPack.Background.FramesDir : currentPack.Background.BitmapAsset;
            bgDayPrimaryBox.Text = currentPack.Background.Day?.PrimaryColor ?? "";
            bgDaySecondaryBox.Text = currentPack.Background.Day?.SecondaryColor ?? "";
            bgDayAccentBox.Text = currentPack.Background.Day?.AccentColor ?? "";
            bgDayDimBox.Text = currentPack.Background.Day?.DimColor ?? "";
            bgDayBitmapBox.Text = currentPack.Background.Type == "animated_frames"
                ? (currentPack.Background.Day?.FramesDir ?? "")
                : (currentPack.Background.Day?.BitmapAsset ?? "");
            bgAnimSpeedKeyBox.Text = currentPack.Background.AnimSpeedKey ?? "";
            bgAnimMinFpsBox.Text = currentPack.Background.AnimMinFps?.ToString(CultureInfo.InvariantCulture) ?? "";
            bgAnimMaxFpsBox.Text = currentPack.Background.AnimMaxFps?.ToString(CultureInfo.InvariantCulture) ?? "";
            bgAnimRangeMinBox.Text = currentPack.Background.AnimSpeedRange is { Length: 2 }
                ? currentPack.Background.AnimSpeedRange[0].ToString(CultureInfo.InvariantCulture)
                : "";
            bgAnimRangeMaxBox.Text = currentPack.Background.AnimSpeedRange is { Length: 2 }
                ? currentPack.Background.AnimSpeedRange[1].ToString(CultureInfo.InvariantCulture)
                : "";
            topBarCheck.IsChecked = currentPack.Tokens.ShowSystemBar;
            hierarchyTree.ItemsSource = new[] { currentPack.Root };
            selectedNode = selectTarget ?? currentPack.Root;
            hierarchyTree.SelectedItem = selectedNode;
            BindSelectedInspector();
            studioCanvas.Bind(currentPack, workspace, sim, selectedNode);
        }
        finally { suppressEvents = false; }
        RefreshSnapshotButtonBadge();
    }

    private void SelectNodeFromTree(LayoutNodeModel node)
    {
        CommitInspectorToSelectedNode();
        selectedNode = node;
        BindSelectedInspector();
        studioCanvas.SetSelected(node);
    }

    private void BindSelectedInspector()
    {
        if (selectedNode == null) return;
        suppressEvents = true;
        try
        {
            var n = selectedNode;
            nodeIdBox.Text = n.Id;
            nodeTypeCombo.SelectedItem = n.IsPanel ? (n.Layout ?? "flex_col") : (n.Kind ?? "tile");
            titleBox.Text = n.Title ?? "";
            subtitleBox.Text = n.Subtitle ?? "";
            badgeBox.Text = n.BadgeText ?? "";
            sensorCombo.SelectedItem = n.TelemetryKey ?? "";
            unitBox.Text = n.Unit ?? "";
            minValBox.Text = n.MinValue?.ToString(CultureInfo.InvariantCulture) ?? "";
            maxValBox.Text = n.MaxValue?.ToString(CultureInfo.InvariantCulture) ?? "";
            iconCombo.SelectedItem = n.Icon ?? "";

            if (n.Bounds is { Length: >= 4 })
            {
                boundsXBox.Text = n.Bounds[0].ToString(CultureInfo.InvariantCulture);
                boundsYBox.Text = n.Bounds[1].ToString(CultureInfo.InvariantCulture);
                boundsWBox.Text = n.Bounds[2].ToString(CultureInfo.InvariantCulture);
                boundsHBox.Text = n.Bounds[3].ToString(CultureInfo.InvariantCulture);
            }
            else if (studioCanvas.TryGetNodeLocalRefRect(n, out Rect lr))
            {
                boundsXBox.Text = Math.Round(lr.X).ToString(CultureInfo.InvariantCulture);
                boundsYBox.Text = Math.Round(lr.Y).ToString(CultureInfo.InvariantCulture);
                boundsWBox.Text = Math.Round(lr.Width).ToString(CultureInfo.InvariantCulture);
                boundsHBox.Text = Math.Round(lr.Height).ToString(CultureInfo.InvariantCulture);
            }
            else { boundsXBox.Text = boundsYBox.Text = boundsWBox.Text = boundsHBox.Text = ""; }

            widthBox.Text = n.Width?.ToString(CultureInfo.InvariantCulture) ?? "";
            heightBox.Text = n.Height?.ToString(CultureInfo.InvariantCulture) ?? "";
            flexBox.Text = n.FlexWeight?.ToString(CultureInfo.InvariantCulture) ?? "";
            gapBox.Text = n.GapPx?.ToString(CultureInfo.InvariantCulture) ?? "";
            colsBox.Text = n.Columns?.ToString(CultureInfo.InvariantCulture) ?? "";
            rowsBox.Text = n.Rows?.ToString(CultureInfo.InvariantCulture) ?? "";
            pageTitleBox.Text = n.PageTitle ?? "";

            bool isRoot = ReferenceEquals(n, currentPack.Root);
            bool inPager = n.IsPanel && string.Equals(FindParent(currentPack.Root, n)?.Layout, "pager", StringComparison.OrdinalIgnoreCase);
            swipeEnabledCheck.IsVisible = inPager;
            swipeEnabledCheck.IsChecked = n.SwipeEnabled != false;

            string nKind = (n.Kind ?? "tile").ToLowerInvariant();
            bool isClock = !n.IsPanel && nKind == "clock";
            clockSectionPanel.IsVisible = isClock;
            if (isClock)
            {
                clockFormatBox.Text = n.ClockFormat ?? "";
                clockUppercaseCheck.IsChecked = n.ClockUppercase;
            }

            bool isLiveMap = !n.IsPanel && nKind == "live_map";
            liveMapSectionPanel.IsVisible = isLiveMap;
            if (isLiveMap)
            {
                mapSourceCombo.SelectedIndex = string.Equals(n.MapSource, "car", StringComparison.OrdinalIgnoreCase) ? 1
                    : (string.Equals(n.MapSource, "phone", StringComparison.OrdinalIgnoreCase) ? 2 : 0);
                mapFallbackScaleCombo.SelectedItem = string.Equals(n.ScaleType, "fit", StringComparison.OrdinalIgnoreCase) ? "fit" : "cover";
                mapFallbackBox.Text = !string.IsNullOrWhiteSpace(n.BitmapAsset) ? n.BitmapAsset : (n.Icon ?? "");
                mapMaskBox.Text = n.Style?.MapMask ?? "";
                mapMaskCarBox.Text = n.Style?.MapMaskCar ?? "";
                mapPhoneNightMatrixBox.Text = PresetCatalog.FormatColorMatrix(n.Style?.PhoneColorMatrix);
                mapPhoneDayMatrixBox.Text = PresetCatalog.FormatColorMatrix(n.Style?.PhoneDayColorMatrix);
                mapCarNightMatrixBox.Text = PresetCatalog.FormatColorMatrix(n.Style?.CarColorMatrix);
                mapCarDayMatrixBox.Text = PresetCatalog.FormatColorMatrix(n.Style?.CarDayColorMatrix);
                mapPhoneNightPresetCombo.SelectedItem = PresetCatalog.FindMatchingMapTintPreset(n.Style?.PhoneColorMatrix);
                mapPhoneDayPresetCombo.SelectedItem = PresetCatalog.FindMatchingMapTintPreset(n.Style?.PhoneDayColorMatrix);
                mapCarNightPresetCombo.SelectedItem = PresetCatalog.FindMatchingMapTintPreset(n.Style?.CarColorMatrix);
                mapCarDayPresetCombo.SelectedItem = PresetCatalog.FindMatchingMapTintPreset(n.Style?.CarDayColorMatrix);
            }

            bool showDay = !isRoot && n.VirtualOwnerPager == null && nKind is not ("spacer" or "page_indicator");
            dayOverrideSectionPanel.IsVisible = showDay;
            if (showDay)
            {
                dayBgColBox.Text = n.Day?.Style?.BgColor ?? "";
                dayTextColBox.Text = n.Day?.Style?.TextColor ?? "";
                dayBorderColBox.Text = n.Day?.Style?.BorderColor ?? "";
                dayAccentColBox.Text = n.Day?.Style?.AccentColor ?? "";
                bool usesNodeDayImg = !n.IsPanel && nKind is "image" or "icon" or "tile" or "live_map" or "action_pill" or "ev_hero";
                dayImageLabel.Text = usesNodeDayImg ? "Day Image / Fallback (day.bitmapAsset)" : "Day Card Bg (day.style.bgBitmapAsset)";
                dayImageBox.Text = usesNodeDayImg
                    ? (n.Day?.BitmapAsset ?? n.Day?.Icon ?? "")
                    : (n.Day?.Style?.BgBitmapAsset ?? "");
            }

            bool showVis = !isRoot && n.VirtualOwnerPager == null;
            visibilitySectionPanel.IsVisible = showVis;
            if (showVis)
            {
                visibleWhenBox.Text = n.VisibleWhen ?? "";
                hideModeCombo.SelectedIndex = string.Equals(n.HideMode, "collapse", StringComparison.OrdinalIgnoreCase) ? 1 : 0;
                SelectMatchingVisibilityPreset(n.VisibleWhen);
                UpdateVisibilityStatusText(n);
            }

            var st = n.Style;
            transparentCheck.IsChecked = st?.Transparent == true;
            bgColBox.Text = st?.BgColor ?? "";
            bgEndColBox.Text = st?.BgEndColor ?? "";
            borderColBox.Text = st?.BorderColor ?? "";
            accentColBox.Text = st?.AccentColor ?? "";
            textColBox.Text = st?.TextColor ?? "";
            subTextColBox.Text = st?.SubTextColor ?? "";
            iconTintBox.Text = st?.IconTint ?? "";
            cornerRadiusBox.Text = st?.CornerRadiusPx?.ToString(CultureInfo.InvariantCulture) ?? "";
            borderWBox.Text = st?.BorderWidthPx?.ToString(CultureInfo.InvariantCulture) ?? "";
            titleSizeBox.Text = st?.TitleSizePx?.ToString(CultureInfo.InvariantCulture) ?? "";
            subSizeBox.Text = st?.SubtitleSizePx?.ToString(CultureInfo.InvariantCulture) ?? "";
            iconSizeBox.Text = st?.IconSizePx?.ToString(CultureInfo.InvariantCulture) ?? "";
            opacityBox.Text = st?.Opacity?.ToString(CultureInfo.InvariantCulture) ?? "";
            textAlignCombo.SelectedItem = st?.TextAlign ?? "left";
            fontCombo.SelectedItem = st?.FontFamily ?? "";
            fontWeightCombo.SelectedItem = st?.FontWeight ?? "";

            bool showNodeAnimBg = n.IsPanel || nKind is not ("spacer" or "divider" or "page_indicator" or "progress_bar" or "live_map");
            nodeAnimBgSection.IsVisible = showNodeAnimBg;
            if (showNodeAnimBg)
            {
                nodeBgAnimBox.Text = st?.BgAnimAsset ?? st?.BgBitmapAsset ?? "";
                nodeAnimSpeedKeyBox.Text = st?.AnimSpeedKey ?? "";
                nodeAnimMinFpsBox.Text = st?.AnimMinFps?.ToString(CultureInfo.InvariantCulture) ?? "";
                nodeAnimMaxFpsBox.Text = st?.AnimMaxFps?.ToString(CultureInfo.InvariantCulture) ?? "";
                nodeAnimRangeMinBox.Text = st?.AnimSpeedRange is { Length: 2 }
                    ? st.AnimSpeedRange[0].ToString(CultureInfo.InvariantCulture)
                    : "";
                nodeAnimRangeMaxBox.Text = st?.AnimSpeedRange is { Length: 2 }
                    ? st.AnimSpeedRange[1].ToString(CultureInfo.InvariantCulture)
                    : "";
            }

            actionTypeCombo.SelectedItem = n.Action?.Type ?? "none";
            actionCmdBox.Text = n.Action?.Cmd ?? "";
            actionPkgBox.Text = n.Action?.Package ?? "";
            actionClsBox.Text = n.Action?.Class ?? "";
            idleEffectCombo.SelectedItem = n.Animation?.IdleEffect ?? "none";
        }
        finally { suppressEvents = false; }
    }

    private void CommitInspectorToSelectedNode()
    {
        if (!HasActiveTheme || selectedNode == null) return;
        PushUndoSnapshot();

        currentPack.Name = string.IsNullOrWhiteSpace(packNameBox.Text) ? currentPack.Name : packNameBox.Text.Trim();
        currentPack.Id = PackWorkspaceService.SanitizeId(packIdBox.Text);
        RefreshSnapshotButtonBadge();
        currentPack.Author = packAuthorBox.Text?.Trim() ?? "";
        if (packCatCombo.SelectedItem is string cat) currentPack.Category = cat;
        if (speedUnitCombo.SelectedItem is string su) currentPack.Tokens.SpeedUnit = su;
        if (tempUnitCombo.SelectedItem is string tu) currentPack.Tokens.TempUnit = tu;
        if (bgTypeCombo.SelectedItem is string bgt) currentPack.Background.Type = bgt;
        if (!string.IsNullOrWhiteSpace(bgPrimaryBox.Text)) currentPack.Background.PrimaryColor = bgPrimaryBox.Text.Trim();
        if (!string.IsNullOrWhiteSpace(bgSecondaryBox.Text)) currentPack.Background.SecondaryColor = bgSecondaryBox.Text.Trim();
        if (!string.IsNullOrWhiteSpace(bgAccentBox.Text)) currentPack.Background.AccentColor = bgAccentBox.Text.Trim();
        if (currentPack.Background.Type == "animated_frames") currentPack.Background.FramesDir = NullIfBlank(bgAssetBox.Text);
        else if (currentPack.Background.Type == "bitmap") currentPack.Background.BitmapAsset = NullIfBlank(bgAssetBox.Text);

        string? bgDayP = NullIfBlank(bgDayPrimaryBox.Text);
        string? bgDayS = NullIfBlank(bgDaySecondaryBox.Text);
        string? bgDayA = NullIfBlank(bgDayAccentBox.Text);
        string? bgDayD = NullIfBlank(bgDayDimBox.Text);
        string? bgDayAsset = NullIfBlank(bgDayBitmapBox.Text);
        bool anyBgDay = bgDayP != null || bgDayS != null || bgDayA != null || bgDayD != null || bgDayAsset != null;
        if (currentPack.Background.Day != null || anyBgDay)
        {
            currentPack.Background.Day ??= new BackgroundDayOverrideModel();
            currentPack.Background.Day.PrimaryColor = bgDayP;
            currentPack.Background.Day.SecondaryColor = bgDayS;
            currentPack.Background.Day.AccentColor = bgDayA;
            currentPack.Background.Day.DimColor = bgDayD;
            if (currentPack.Background.Type == "animated_frames") currentPack.Background.Day.FramesDir = bgDayAsset;
            else currentPack.Background.Day.BitmapAsset = bgDayAsset;
            currentPack.Background.Day.NormalizeAliases();
            if (currentPack.Background.Day.IsEmpty) currentPack.Background.Day = null;
        }

        currentPack.Background.AnimSpeedKey = NullIfBlank(bgAnimSpeedKeyBox.Text);
        currentPack.Background.AnimMinFps = ClockFormatHelper.NormalizeAnimMinFps(TryParseDouble(bgAnimMinFpsBox.Text));
        currentPack.Background.AnimMaxFps = ClockFormatHelper.NormalizeAnimMaxFps(TryParseDouble(bgAnimMaxFpsBox.Text));
        currentPack.Background.AnimSpeedRange = ClockFormatHelper.BuildAnimSpeedRange(
            TryParseDouble(bgAnimRangeMinBox.Text),
            TryParseDouble(bgAnimRangeMaxBox.Text));

        var n = selectedNode;
        if (!string.IsNullOrWhiteSpace(nodeIdBox.Text)) n.Id = nodeIdBox.Text.Trim();
        if (nodeTypeCombo.SelectedItem is string nt)
        {
            bool isPanelType = nt is "freeform" or "flex_row" or "flex_col" or "grid" or "pager";
            if (isPanelType)
            {
                bool wasGrid = n.IsPanel && string.Equals(n.Layout, "grid", StringComparison.OrdinalIgnoreCase);
                n.Type = "panel";
                n.Layout = nt;
                n.Kind = null;
                n.Children ??= new List<LayoutNodeModel>();
                if (nt == "freeform" && wasGrid && n.Children.Count > 0)
                {
                    foreach (var ch in n.Children)
                    {
                        if (ch.Bounds == null && studioCanvas.TryGetNodeLocalRefRect(ch, out Rect lr))
                            ch.Bounds = new[] { Math.Round(lr.X), Math.Round(lr.Y), Math.Round(lr.Width), Math.Round(lr.Height) };
                    }
                }
            }
            else if (!ReferenceEquals(n, currentPack.Root))
            {
                n.Type = null;
                n.Layout = null;
                n.Kind = nt;
            }
        }

        n.Title = NullIfBlank(titleBox.Text);
        n.Subtitle = NullIfBlank(subtitleBox.Text);
        n.BadgeText = NullIfBlank(badgeBox.Text);
        n.TelemetryKey = NullIfBlank(sensorCombo.SelectedItem as string);
        n.Unit = NullIfBlank(unitBox.Text);
        n.MinValue = TryParseDouble(minValBox.Text);
        n.MaxValue = TryParseDouble(maxValBox.Text);
        bool isLiveMapNode = !n.IsPanel && string.Equals(n.Kind, "live_map", StringComparison.OrdinalIgnoreCase);
        bool isClockNode = !n.IsPanel && string.Equals(n.Kind, "clock", StringComparison.OrdinalIgnoreCase);
        if (isClockNode && clockSectionPanel.IsVisible)
        {
            n.ClockFormat = NullIfBlank(clockFormatBox.Text);
            n.ClockUppercase = clockUppercaseCheck.IsChecked == true;
        }
        if (!isLiveMapNode)
            n.Icon = NullIfBlank(iconCombo.SelectedItem as string);

        if (FindParent(currentPack.Root, n)?.Layout == "freeform"
            && double.TryParse(boundsXBox.Text, NumberStyles.Float, CultureInfo.InvariantCulture, out double bx)
            && double.TryParse(boundsYBox.Text, NumberStyles.Float, CultureInfo.InvariantCulture, out double by)
            && double.TryParse(boundsWBox.Text, NumberStyles.Float, CultureInfo.InvariantCulture, out double bw)
            && double.TryParse(boundsHBox.Text, NumberStyles.Float, CultureInfo.InvariantCulture, out double bh))
        {
            n.Bounds = new[] { bx, by, Math.Max(20, bw), Math.Max(20, bh) };
        }

        n.Width = TryParseInt(widthBox.Text);
        n.Height = TryParseInt(heightBox.Text);
        n.FlexWeight = TryParseDouble(flexBox.Text);
        n.GapPx = TryParseInt(gapBox.Text);
        n.Columns = TryParseInt(colsBox.Text);
        n.Rows = TryParseInt(rowsBox.Text);
        n.PageTitle = NullIfBlank(pageTitleBox.Text);
        if (swipeEnabledCheck.IsVisible)
            n.SwipeEnabled = swipeEnabledCheck.IsChecked == false ? false : null;

        if (visibilitySectionPanel.IsVisible)
        {
            n.VisibleWhen = NullIfBlank(visibleWhenBox.Text);
            bool isCollapse = hideModeCombo.SelectedIndex == 1;
            n.HideMode = (!string.IsNullOrWhiteSpace(n.VisibleWhen) && isCollapse) ? "collapse" : null;
            suppressEvents = true;
            try { SelectMatchingVisibilityPreset(n.VisibleWhen); }
            finally { suppressEvents = false; }
        }

        n.Style ??= new WidgetStyleModel();
        n.Style.Transparent = transparentCheck.IsChecked == true ? true : null;
        n.Style.BgColor = NullIfBlank(bgColBox.Text);
        n.Style.BgEndColor = NullIfBlank(bgEndColBox.Text);
        n.Style.BorderColor = NullIfBlank(borderColBox.Text);
        n.Style.AccentColor = NullIfBlank(accentColBox.Text);
        n.Style.TextColor = NullIfBlank(textColBox.Text);
        n.Style.SubTextColor = NullIfBlank(subTextColBox.Text);
        n.Style.IconTint = NullIfBlank(iconTintBox.Text);
        n.Style.CornerRadiusPx = TryParseInt(cornerRadiusBox.Text);
        n.Style.BorderWidthPx = TryParseInt(borderWBox.Text);
        n.Style.TitleSizePx = TryParseDouble(titleSizeBox.Text);
        n.Style.SubtitleSizePx = TryParseDouble(subSizeBox.Text);
        n.Style.IconSizePx = TryParseInt(iconSizeBox.Text);
        n.Style.Opacity = TryParseDouble(opacityBox.Text);
        n.Style.TextAlign = NullIfBlank(textAlignCombo.SelectedItem as string);
        n.Style.FontFamily = NullIfBlank(fontCombo.SelectedItem as string);
        n.Style.FontWeight = NullIfBlank(fontWeightCombo.SelectedItem as string);

        if (nodeAnimBgSection.IsVisible)
        {
            string mediaRef = (nodeBgAnimBox.Text ?? "").Trim();
            if (mediaRef.StartsWith("anim/", StringComparison.OrdinalIgnoreCase) || mediaRef.EndsWith(".gif", StringComparison.OrdinalIgnoreCase))
            {
                n.Style.BgAnimAsset = mediaRef;
                n.Style.BgBitmapAsset = null;
            }
            else if (!string.IsNullOrEmpty(mediaRef))
            {
                n.Style.BgBitmapAsset = mediaRef;
                n.Style.BgAnimAsset = null;
            }
            else
            {
                n.Style.BgAnimAsset = null;
                n.Style.BgBitmapAsset = null;
            }

            n.Style.AnimSpeedKey = NullIfBlank(nodeAnimSpeedKeyBox.Text);
            n.Style.AnimMinFps = ClockFormatHelper.NormalizeAnimMinFps(TryParseDouble(nodeAnimMinFpsBox.Text));
            n.Style.AnimMaxFps = ClockFormatHelper.NormalizeAnimMaxFps(TryParseDouble(nodeAnimMaxFpsBox.Text));
            n.Style.AnimSpeedRange = ClockFormatHelper.BuildAnimSpeedRange(
                TryParseDouble(nodeAnimRangeMinBox.Text),
                TryParseDouble(nodeAnimRangeMaxBox.Text));
        }

        if (isLiveMapNode && liveMapSectionPanel.IsVisible)
        {
            n.MapSource = mapSourceCombo.SelectedIndex switch { 1 => "car", 2 => "phone", _ => null };
            n.ScaleType = NullIfBlank(mapFallbackScaleCombo.SelectedItem as string) ?? "cover";
            string? fbAsset = NullIfBlank(mapFallbackBox.Text);
            if (fbAsset != null && fbAsset.EndsWith(".svg", StringComparison.OrdinalIgnoreCase))
            {
                n.Icon = fbAsset;
                n.BitmapAsset = null;
            }
            else
            {
                n.BitmapAsset = fbAsset;
                n.Icon = null;
            }
            n.Style.MapMask = NullIfBlank(mapMaskBox.Text);
            n.Style.MapMaskCar = NullIfBlank(mapMaskCarBox.Text);
            if (PresetCatalog.TryParseColorMatrix(mapPhoneNightMatrixBox.Text, out double[]? pn)) n.Style.PhoneColorMatrix = pn;
            if (PresetCatalog.TryParseColorMatrix(mapPhoneDayMatrixBox.Text, out double[]? pd)) n.Style.PhoneDayColorMatrix = pd;
            if (PresetCatalog.TryParseColorMatrix(mapCarNightMatrixBox.Text, out double[]? cn)) n.Style.CarColorMatrix = cn;
            if (PresetCatalog.TryParseColorMatrix(mapCarDayMatrixBox.Text, out double[]? cd)) n.Style.CarDayColorMatrix = cd;
            suppressEvents = true;
            try
            {
                mapPhoneNightPresetCombo.SelectedItem = PresetCatalog.FindMatchingMapTintPreset(n.Style.PhoneColorMatrix);
                mapPhoneDayPresetCombo.SelectedItem = PresetCatalog.FindMatchingMapTintPreset(n.Style.PhoneDayColorMatrix);
                mapCarNightPresetCombo.SelectedItem = PresetCatalog.FindMatchingMapTintPreset(n.Style.CarColorMatrix);
                mapCarDayPresetCombo.SelectedItem = PresetCatalog.FindMatchingMapTintPreset(n.Style.CarDayColorMatrix);
            }
            finally { suppressEvents = false; }
        }

        if (dayOverrideSectionPanel.IsVisible)
        {
            string? dBg = NullIfBlank(dayBgColBox.Text);
            string? dTxt = NullIfBlank(dayTextColBox.Text);
            string? dBdr = NullIfBlank(dayBorderColBox.Text);
            string? dAcc = NullIfBlank(dayAccentColBox.Text);
            string? dImg = NullIfBlank(dayImageBox.Text);
            string curKind = (n.Kind ?? "tile").ToLowerInvariant();
            bool usesNodeDayImg = !n.IsPanel && curKind is "image" or "icon" or "tile" or "live_map" or "action_pill" or "ev_hero";
            bool anyDay = dBg != null || dTxt != null || dBdr != null || dAcc != null || dImg != null;
            if (n.Day != null || anyDay)
            {
                n.Day ??= new NodeDayOverrideModel();
                n.Day.Style ??= new WidgetStyleModel();
                n.Day.Style.BgColor = dBg;
                n.Day.Style.TextColor = dTxt;
                n.Day.Style.BorderColor = dBdr;
                n.Day.Style.AccentColor = dAcc;
                if (usesNodeDayImg)
                {
                    if (dImg != null && dImg.EndsWith(".svg", StringComparison.OrdinalIgnoreCase))
                    {
                        n.Day.Icon = dImg;
                        n.Day.BitmapAsset = null;
                    }
                    else
                    {
                        n.Day.BitmapAsset = dImg;
                        if (dImg == null) n.Day.Icon = null;
                    }
                }
                else
                {
                    n.Day.Style.BgBitmapAsset = dImg;
                }
                n.Day.Normalize();
                if (n.Day.IsEmpty) n.Day = null;
            }
        }

        string actType = actionTypeCombo.SelectedItem as string ?? "none";
        if (actType == "none") n.Action = null;
        else
        {
            n.Action ??= new ActionSpecModel();
            n.Action.Type = actType;
            n.Action.Cmd = NullIfBlank(actionCmdBox.Text);
            n.Action.Package = NullIfBlank(actionPkgBox.Text);
            n.Action.Class = NullIfBlank(actionClsBox.Text);
        }

        string idleFx = idleEffectCombo.SelectedItem as string ?? "none";
        if (idleFx == "none") { if (n.Animation != null) n.Animation.IdleEffect = null; }
        else { n.Animation ??= new AnimationSpecModel(); n.Animation.IdleEffect = idleFx; }

        n.NotifyLabelChanged();
        bool wantLiveMap = !n.IsPanel && string.Equals(n.Kind, "live_map", StringComparison.OrdinalIgnoreCase);
        bool wantClock = !n.IsPanel && string.Equals(n.Kind, "clock", StringComparison.OrdinalIgnoreCase);
        if (wantLiveMap != liveMapSectionPanel.IsVisible || wantClock != clockSectionPanel.IsVisible) BindSelectedInspector();
        studioCanvas.Bind(currentPack, workspace, sim, selectedNode);
        UpdateVisibilityStatusText(n);
        SaveCurrentTheme(quiet: true);
    }

    private Border BuildClockSectionPanel()
    {
        ToolTip.SetTip(clockFormatBox, "Optional Java SimpleDateFormat pattern (yyyy, yy, MMMM, MMM, MM, M, dd, d, EEEE, EEE, HH, H, hh, h, mm, ss, a, 'literal'). When non-empty, renders single-line only (hides date line).");
        ToolTip.SetTip(clockUppercaseCheck, "Convert rendered clock text to UPPERCASE");
        return new Border
        {
            Background = new SolidColorBrush(Color.Parse("#FF111C2E")),
            BorderBrush = new SolidColorBrush(Color.Parse("#FF334E73")),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(6),
            Padding = new Thickness(8),
            Margin = new Thickness(0, 6, 0, 4),
            IsVisible = false,
            Child = new StackPanel
            {
                Spacing = 4,
                Children =
                {
                    new TextBlock { Text = "CLOCK FORMAT (SINGLE-LINE SIMPLEDATEFORMAT)", FontWeight = FontWeight.Bold, FontSize = 11.5, Foreground = new SolidColorBrush(Color.Parse("#FF7DD3FC")) },
                    UiHelpers.FieldLabel("Clock Format (leave blank for default 2-line clock)"),
                    clockFormatBox,
                    clockUppercaseCheck
                }
            }
        };
    }

    private void OnClearBgAnimSpeed()
    {
        if (!HasActiveTheme) return;
        suppressEvents = true;
        try
        {
            bgAnimSpeedKeyBox.Text = "";
            bgAnimMinFpsBox.Text = "";
            bgAnimMaxFpsBox.Text = "";
            bgAnimRangeMinBox.Text = "";
            bgAnimRangeMaxBox.Text = "";
        }
        finally { suppressEvents = false; }
        CommitInspectorToSelectedNode();
    }

    private void OnClearNodeAnimSpeed()
    {
        if (selectedNode == null) return;
        suppressEvents = true;
        try
        {
            nodeAnimSpeedKeyBox.Text = "";
            nodeAnimMinFpsBox.Text = "";
            nodeAnimMaxFpsBox.Text = "";
            nodeAnimRangeMinBox.Text = "";
            nodeAnimRangeMaxBox.Text = "";
        }
        finally { suppressEvents = false; }
        CommitInspectorToSelectedNode();
    }

    private async Task OnImportNodeAnimAsync()
    {
        if (!HasActiveTheme || selectedNode == null) return;
        string? file = await UiHelpers.PickOpenFileAsync(this, "Select Animated GIF or Card Image", "GIF & Images", "*.gif", "*.png", "*.jpg", "*.jpeg", "*.webp");
        if (string.IsNullOrWhiteSpace(file)) return;
        try
        {
            string rel;
            if (file.EndsWith(".gif", StringComparison.OrdinalIgnoreCase))
            {
                var res = await MediaConverterService.ConvertAnimatedMediaToFramesAsync(
                    file, workspace.WorkspaceDir, "tile_" + PackWorkspaceService.SanitizeId(selectedNode.Id), 480, 220, 15, 5, 80);
                rel = res.RelativeRef;
            }
            else
            {
                rel = MediaConverterService.ImportElementImage(file, workspace.WorkspaceDir);
            }
            nodeBgAnimBox.Text = rel;
            CommitInspectorToSelectedNode();
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Card Background Import Error"); }
    }

    private Border BuildNodeDayOverridePanel()
    {
        var clearBtn = UiHelpers.StyledButton("Clear Day");
        clearBtn.Padding = new Thickness(6, 2);
        clearBtn.FontSize = 11;
        clearBtn.Click += (_, _) => OnClearNodeDay();
        var hdr = new DockPanel();
        DockPanel.SetDock(clearBtn, Dock.Right);
        hdr.Children.Add(clearBtn);
        hdr.Children.Add(new TextBlock { Text = "DAY MODE OVERRIDE (OPTIONAL)", FontWeight = FontWeight.Bold, FontSize = 11.5, Foreground = new SolidColorBrush(Color.Parse("#FFFBBF24")), VerticalAlignment = VerticalAlignment.Center });

        var imgBtn = UiHelpers.StyledButton("+ Img");
        imgBtn.Click += async (_, _) => await OnImportNodeDayImageAsync();
        var imgRow = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto") };
        imgRow.Children.Add(dayImageBox);
        Grid.SetColumn(imgBtn, 1);
        imgRow.Children.Add(imgBtn);

        return new Border
        {
            Background = new SolidColorBrush(Color.Parse("#FF111C2E")),
            BorderBrush = new SolidColorBrush(Color.Parse("#FF334E73")),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(6),
            Padding = new Thickness(8),
            Margin = new Thickness(0, 6, 0, 4),
            IsVisible = false,
            Child = new StackPanel
            {
                Spacing = 4,
                Children =
                {
                    hdr,
                    TwoCol(Labeled("Day Bg Color", WithPicker(dayBgColBox)), Labeled("Day Text Color", WithPicker(dayTextColBox))),
                    TwoCol(Labeled("Day Border Color", WithPicker(dayBorderColBox)), Labeled("Day Accent Color", WithPicker(dayAccentColBox))),
                    dayImageLabel,
                    imgRow
                }
            }
        };
    }

    private void OnMapTintPresetPicked(ComboBox presetCombo, TextBox matrixBox)
    {
        if (suppressEvents || selectedNode == null || presetCombo.SelectedItem is not PresetCatalog.MapTintPresetOption opt) return;
        suppressEvents = true;
        try { matrixBox.Text = PresetCatalog.FormatColorMatrix(opt.Matrix); }
        finally { suppressEvents = false; }
        CommitInspectorToSelectedNode();
    }

    private void OnClearNodeDay()
    {
        if (selectedNode == null) return;
        selectedNode.Day = null;
        suppressEvents = true;
        try
        {
            dayBgColBox.Text = "";
            dayTextColBox.Text = "";
            dayBorderColBox.Text = "";
            dayAccentColBox.Text = "";
            dayImageBox.Text = "";
        }
        finally { suppressEvents = false; }
        studioCanvas.Bind(currentPack, workspace, sim, selectedNode);
        SaveCurrentTheme(quiet: true);
    }

    private void OnClearBgDay()
    {
        if (!HasActiveTheme) return;
        currentPack.Background.Day = null;
        suppressEvents = true;
        try
        {
            bgDayPrimaryBox.Text = "";
            bgDaySecondaryBox.Text = "";
            bgDayAccentBox.Text = "";
            bgDayDimBox.Text = "";
            bgDayBitmapBox.Text = "";
        }
        finally { suppressEvents = false; }
        studioCanvas.Bind(currentPack, workspace, sim, selectedNode);
        SaveCurrentTheme(quiet: true);
    }

    private async Task OnImportMapFallbackAsync()
    {
        if (!HasActiveTheme || selectedNode == null) return;
        string? file = await UiHelpers.PickOpenFileAsync(this, "Select Live Map Fallback Image", "Images & SVG", "*.png", "*.jpg", "*.jpeg", "*.webp", "*.svg");
        if (string.IsNullOrWhiteSpace(file)) return;
        try
        {
            string rel = file.EndsWith(".svg", StringComparison.OrdinalIgnoreCase)
                ? MediaConverterService.ImportSvg(file, workspace.WorkspaceDir)
                : MediaConverterService.ImportElementImage(file, workspace.WorkspaceDir);
            RefreshIconsAndFontsDropdowns();
            mapFallbackBox.Text = rel;
            CommitInspectorToSelectedNode();
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Fallback Image Import Error"); }
    }

    private async Task OnImportMapMaskAsync(bool isCar)
    {
        if (!HasActiveTheme || selectedNode == null) return;
        string? file = await UiHelpers.PickOpenFileAsync(this, isCar ? "Select Car Map Mask PNG" : "Select Map Mask PNG", "PNG Mask", "*.png", "*.webp");
        if (string.IsNullOrWhiteSpace(file)) return;
        try
        {
            string rel = MediaConverterService.ImportElementImage(file, workspace.WorkspaceDir);
            if (isCar) mapMaskCarBox.Text = rel;
            else mapMaskBox.Text = rel;
            CommitInspectorToSelectedNode();
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Map Mask Import Error"); }
    }

    private async Task OnImportNodeDayImageAsync()
    {
        if (!HasActiveTheme || selectedNode == null) return;
        string? file = await UiHelpers.PickOpenFileAsync(this, "Select Day Mode Image", "Images & SVG", "*.png", "*.jpg", "*.jpeg", "*.webp", "*.svg");
        if (string.IsNullOrWhiteSpace(file)) return;
        try
        {
            string rel = file.EndsWith(".svg", StringComparison.OrdinalIgnoreCase)
                ? MediaConverterService.ImportSvg(file, workspace.WorkspaceDir)
                : MediaConverterService.ImportElementImage(file, workspace.WorkspaceDir);
            RefreshIconsAndFontsDropdowns();
            dayImageBox.Text = rel;
            CommitInspectorToSelectedNode();
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Day Image Import Error"); }
    }

    private async Task OnImportDayWallpaperAsync()
    {
        if (!HasActiveTheme) return;
        string? file = await UiHelpers.PickOpenFileAsync(this, "Select Day Mode Wallpaper Image", "Images", "*.jpg", "*.jpeg", "*.png", "*.webp");
        if (string.IsNullOrWhiteSpace(file)) return;
        try
        {
            string rel = MediaConverterService.ImportStaticBitmap(file, workspace.WorkspaceDir, 1920, 720);
            bgDayBitmapBox.Text = rel;
            CommitInspectorToSelectedNode();
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Day Wallpaper Import Error"); }
    }

    private void SelectMatchingVisibilityPreset(string? expr)
    {
        string norm = (expr ?? "").Trim();
        foreach (var opt in PresetCatalog.VisibilityPresets)
        {
            if (string.Equals(opt.Expression, norm, StringComparison.OrdinalIgnoreCase))
            {
                visibilityPresetCombo.SelectedItem = opt;
                return;
            }
        }
        visibilityPresetCombo.SelectedIndex = -1;
    }

    private void UpdateVisibilityStatusText(LayoutNodeModel? node)
    {
        if (node == null || string.IsNullOrWhiteSpace(node.VisibleWhen))
        {
            visibilityStatusText.Text = "Always visible (no condition set)";
            visibilityStatusText.Foreground = UiHelpers.TextMuted;
            return;
        }
        if (!VisibilityRuleEvaluator.TryValidate(node.VisibleWhen, out string? syntaxErr))
        {
            visibilityStatusText.Text = $"Syntax note: {syntaxErr} (defaults to VISIBLE on car)";
            visibilityStatusText.Foreground = new SolidColorBrush(Color.FromRgb(251, 191, 36));
            return;
        }
        bool vis = studioCanvas.EvaluateNodeVisibility(node);
        bool isCollapse = string.Equals(node.HideMode, "collapse", StringComparison.OrdinalIgnoreCase);
        if (vis)
        {
            visibilityStatusText.Text = "Simulator preview: CURRENTLY VISIBLE";
            visibilityStatusText.Foreground = new SolidColorBrush(Color.FromRgb(52, 211, 153));
        }
        else
        {
            visibilityStatusText.Text = isCollapse
                ? "Simulator preview: CURRENTLY COLLAPSED (ghost shown while selected)"
                : "Simulator preview: CURRENTLY HIDDEN (ghost shown while selected)";
            visibilityStatusText.Foreground = new SolidColorBrush(Color.FromRgb(251, 191, 36));
        }
    }

    private void OnVisibilityPresetPicked()
    {
        if (suppressEvents || selectedNode == null || visibilityPresetCombo.SelectedItem is not PresetCatalog.VisibilityPresetOption opt) return;
        suppressEvents = true;
        try { visibleWhenBox.Text = opt.Expression; }
        finally { suppressEvents = false; }
        CommitInspectorToSelectedNode();
    }

    private void OnClearVisibilityRule()
    {
        if (selectedNode == null) return;
        suppressEvents = true;
        try
        {
            visibleWhenBox.Text = "";
            hideModeCombo.SelectedIndex = 0;
            visibilityPresetCombo.SelectedIndex = 0;
        }
        finally { suppressEvents = false; }
        CommitInspectorToSelectedNode();
    }

    private void OnActionPresetPicked()
    {
        if (suppressEvents || selectedNode == null || actionPresetCombo.SelectedItem is not ActionPresetOption opt) return;
        suppressEvents = true;
        try
        {
            actionTypeCombo.SelectedItem = opt.ActionType;
            actionCmdBox.Text = opt.Cmd;
            if (!string.IsNullOrEmpty(opt.DefaultIcon)) iconCombo.SelectedItem = opt.DefaultIcon;
            if (!string.IsNullOrEmpty(opt.DefaultTitle)) titleBox.Text = opt.DefaultTitle;
            if (!string.IsNullOrEmpty(opt.DefaultSubtitle)) subtitleBox.Text = opt.DefaultSubtitle;
            if (!string.IsNullOrEmpty(opt.DefaultSensorKey)) sensorCombo.SelectedItem = opt.DefaultSensorKey;
        }
        finally { suppressEvents = false; }
        CommitInspectorToSelectedNode();
    }

    private void OnSimChanged()
    {
        sim.HvSoc = Math.Round(hvSlider.Value);
        sim.OutsideTempF = Math.Round(tempSlider.Value);
        sim.Charging = chargingCheck.IsChecked == true;
        sim.InPark = parkCheck.IsChecked == true;
        sim.SpeedKmh = sim.InPark ? 0 : (sim.SpeedKmh == 0 ? 45 : sim.SpeedKmh);
        sim.MediaPlaying = mediaPlayCheck.IsChecked == true;
        sim.DayMode = dayModeCheck.IsChecked == true;
        sim.MapSource = simMapSourceCombo.SelectedIndex switch { 1 => "car", 2 => "none", _ => "phone" };
        hvReadout.Text = $"{sim.HvSoc:0}%";
        tempReadout.Text = currentPack.Tokens.TempUnit == "C"
            ? $"{Math.Round((sim.OutsideTempF - 32.0) * 5.0 / 9.0):0}\u00B0C"
            : $"{sim.OutsideTempF:0}\u00B0F";
        if (HasActiveTheme)
        {
            currentPack.Tokens.ShowSystemBar = topBarCheck.IsChecked == true;
            studioCanvas.Bind(currentPack, workspace, sim, selectedNode);
            UpdateVisibilityStatusText(selectedNode);
        }
    }

    private void OnThemeSelectorChanged()
    {
        if (suppressThemeSelect || themeSelectorCombo.SelectedItem is not ThemeLibraryEntry entry) return;
        if (HasActiveTheme) workspace.SaveCurrentTheme(currentPack);
        currentPack = workspace.SwitchToThemeDirectory(entry.Directory);
        currentPack.Normalize();
        ResetUndoHistory();
        RefreshIconsAndFontsDropdowns();
        BindWholePack(currentPack.Root);
        workspacePathText.Text = "Theme folder: " + workspace.WorkspaceDir;
    }

    private void AddPresetNode(LayoutNodeModel preset)
    {
        if (!HasActiveTheme) return;
        var parent = (selectedNode != null && selectedNode.IsPanel) ? selectedNode : (FindParent(currentPack.Root, selectedNode) ?? currentPack.Root);
        if (parent.Layout == "pager" && parent.Children != null && parent.Children.Count > 0)
        {
            parent = parent.Children[0];
        }
        parent.Children ??= new List<LayoutNodeModel>();
        PushUndoSnapshot();
        if (parent.Layout == "freeform" && preset.Bounds == null)
        {
            double w = preset.Width is > 0 ? preset.Width.Value : (preset.Kind == "live_map" ? 640 : 420);
            double h = preset.Height is > 0 ? preset.Height.Value : (preset.Kind == "live_map" ? 380 : 240);
            double x = Math.Clamp(60 + parent.Children.Count * 20, 0, Math.Max(0, 1920 - w));
            double y = Math.Clamp(120 + parent.Children.Count * 16, 0, Math.Max(0, 720 - h));
            preset.Bounds = new double[] { x, y, w, h };
        }
        parent.Children.Add(preset);
        parent.IsExpanded = true;
        BindWholePack(preset);
        SaveCurrentTheme(quiet: true);
    }

    private void AddChildNode(bool isPanel)
    {
        if (!HasActiveTheme) return;
        var parent = (selectedNode != null && selectedNode.IsPanel) ? selectedNode : (FindParent(currentPack.Root, selectedNode) ?? currentPack.Root);
        parent.Children ??= new List<LayoutNodeModel>();
        PushUndoSnapshot();
        var node = isPanel
            ? new LayoutNodeModel { Id = "panel_" + (parent.Children.Count + 1), Type = "panel", Layout = "flex_col", Children = new List<LayoutNodeModel>(), Bounds = new double[] { 60, 60, 420, 260 } }
            : new LayoutNodeModel { Id = "tile_" + (parent.Children.Count + 1), Kind = "tile", Title = "New Tile", Icon = "icons/apps.svg", Bounds = new double[] { 80, 80, 260, 150 } };
        parent.Children.Add(node);
        BindWholePack(node);
        SaveCurrentTheme(quiet: true);
    }

    private void DuplicateSelectedNode()
    {
        if (!HasActiveTheme || selectedNode == null || ReferenceEquals(selectedNode, currentPack.Root)) return;
        var parent = FindParent(currentPack.Root, selectedNode);
        if (parent?.Children == null) return;
        PushUndoSnapshot();
        var clone = selectedNode.DeepCloneWithFreshIds();
        parent.Children.Insert(parent.Children.IndexOf(selectedNode) + 1, clone);
        BindWholePack(clone);
        SaveCurrentTheme(quiet: true);
    }

    private void DeleteSelectedNode()
    {
        if (!HasActiveTheme || selectedNode == null || ReferenceEquals(selectedNode, currentPack.Root)) return;
        var parent = FindParent(currentPack.Root, selectedNode);
        if (parent?.Children == null) return;
        PushUndoSnapshot();
        parent.Children.Remove(selectedNode);
        BindWholePack(parent);
        SaveCurrentTheme(quiet: true);
    }

    private void MoveSelectedNode(int delta)
    {
        if (!HasActiveTheme || selectedNode == null || ReferenceEquals(selectedNode, currentPack.Root)) return;
        var parent = FindParent(currentPack.Root, selectedNode);
        if (parent?.Children == null) return;
        int idx = parent.Children.IndexOf(selectedNode);
        int next = idx + delta;
        if (idx < 0 || next < 0 || next >= parent.Children.Count) return;
        PushUndoSnapshot();
        parent.Children.RemoveAt(idx);
        parent.Children.Insert(next, selectedNode);
        BindWholePack(selectedNode);
        SaveCurrentTheme(quiet: true);
    }

    private static LayoutNodeModel? FindParent(LayoutNodeModel cur, LayoutNodeModel? target)
    {
        if (target == null || cur.Children == null) return null;
        foreach (var ch in cur.Children)
        {
            if (ReferenceEquals(ch, target)) return cur;
            var sub = FindParent(ch, target);
            if (sub != null) return sub;
        }
        return null;
    }

    private void SaveCurrentTheme(bool quiet = false)
    {
        if (!HasActiveTheme) return;
        workspace.SaveCurrentTheme(currentPack);
        if (!quiet) statusFooterText.Text = $"Saved '{currentPack.Name}'";
    }

    private void ResetUndoHistory() { undoStack.Clear(); redoStack.Clear(); }
    private void PushUndoSnapshot() { if (HasActiveTheme) { undoStack.Push(currentPack.ToJsonString()); redoStack.Clear(); } }

    private void PerformUndo()
    {
        if (!HasActiveTheme || undoStack.Count == 0) return;
        redoStack.Push(currentPack.ToJsonString());
        currentPack = ThemePackModel.FromJson(undoStack.Pop());
        BindWholePack(currentPack.Root);
    }

    private void PerformRedo()
    {
        if (!HasActiveTheme || redoStack.Count == 0) return;
        undoStack.Push(currentPack.ToJsonString());
        currentPack = ThemePackModel.FromJson(redoStack.Pop());
        BindWholePack(currentPack.Root);
    }

    private async Task OnNewThemeClickAsync()
    {
        var dlg = new NewThemeDialog(!workspace.HasActivePack, workspace.HasActivePack, HasActiveTheme);
        await dlg.ShowDialog(this);
        if (!dlg.Accepted) return;

        var pack = dlg.StarterStyle switch
        {
            "default_starter" => workspace.LoadRepoDefaultStarter(),
            "clone_current" when HasActiveTheme => currentPack.DeepClone(),
            _ => PresetCatalog.CreateNewPack(dlg.PackId, dlg.ThemeName, dlg.AuthorName, dlg.StarterStyle, dlg.ShowSystemBar)
        };
        pack.Id = dlg.PackId;
        pack.Name = dlg.ThemeName;
        pack.Author = string.IsNullOrWhiteSpace(dlg.AuthorName) ? "Creator" : dlg.AuthorName;
        pack.Tokens.SpeedUnit = dlg.SelectedSpeedUnit;
        pack.Tokens.TempUnit = dlg.SelectedTempUnit;
        pack.Tokens.ShowSystemBar = dlg.ShowSystemBar;

        var newEntry = dlg.StartNewCleanPack
            ? workspace.CreateNewCleanPackWithTheme(pack)
            : workspace.AddThemeToCurrentPack(pack);
        currentPack = workspace.SwitchToThemeDirectory(newEntry.Directory);

        hasActiveTheme = true;
        ResetUndoHistory();
        ApplyWorkspaceActiveState();
        RefreshIconsAndFontsDropdowns();
        RefreshThemeSelectorCombo(workspace.WorkspaceDir);
        BindWholePack(currentPack.Root);
        workspacePathText.Text = "Theme folder: " + workspace.WorkspaceDir;
        statusFooterText.Text = $"Created '{currentPack.Name}'";
    }

    private async Task OnOpenFolderClickAsync()
    {
        string? dir = await UiHelpers.PickFolderAsync(this, "Open Theme Folder or Multi-Theme Pack Folder");
        if (string.IsNullOrWhiteSpace(dir)) return;
        try
        {
            var list = workspace.OpenPackOrThemeFolder(dir);
            currentPack = workspace.SwitchToThemeDirectory(list[0].Directory);
            currentPack.Normalize();
            hasActiveTheme = true;
            ResetUndoHistory();
            ApplyWorkspaceActiveState();
            RefreshIconsAndFontsDropdowns();
            RefreshThemeSelectorCombo(workspace.WorkspaceDir);
            BindWholePack(currentPack.Root);
            RecentWorkspacesService.RecordOpened(dir, currentPack.Name, workspace.IsSingleThemeMode, recentStoragePath);
            workspacePathText.Text = "Theme folder: " + workspace.WorkspaceDir;
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Open Error"); }
    }

    private void OnRecentClick()
    {
        var recents = RecentWorkspacesService.LoadRecent(recentStoragePath);
        var menu = new ContextMenu();
        if (recents.Count == 0) menu.Items.Add(new MenuItem { Header = "(No recent folders)", IsEnabled = false });
        else
        {
            foreach (var r in recents)
            {
                var mi = new MenuItem { Header = $"{r.DisplayName} \u2014 {r.Path}" };
                mi.Click += async (_, _) =>
                {
                    try
                    {
                        var list = workspace.OpenPackOrThemeFolder(r.Path);
                        currentPack = workspace.SwitchToThemeDirectory(list[0].Directory);
                        currentPack.Normalize();
                        hasActiveTheme = true;
                        ApplyWorkspaceActiveState();
                        RefreshIconsAndFontsDropdowns();
                        RefreshThemeSelectorCombo(workspace.WorkspaceDir);
                        BindWholePack(currentPack.Root);
                        workspacePathText.Text = "Theme folder: " + workspace.WorkspaceDir;
                    }
                    catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Recent Error"); }
                };
                menu.Items.Add(mi);
            }
        }
        menu.Open(recentBtn);
    }

    private async Task OnSaveAsClickAsync()
    {
        if (!HasActiveTheme) return;
        string? dir = await UiHelpers.PickFolderAsync(this, "Save Theme Copy to Folder");
        if (string.IsNullOrWhiteSpace(dir)) return;
        workspace.SaveCurrentTheme(currentPack);
        PackWorkspaceService.CopyReferencedThemeToDirectory(currentPack, workspace.WorkspaceDir, dir);
        statusFooterText.Text = $"Saved referenced copy -> {dir}";
    }

    private async Task OnExportUsbClickAsync()
    {
        if (HasActiveTheme) workspace.SaveCurrentTheme(currentPack);
        var dlg = new ExportUsbDialog(workspace, HasActiveTheme ? currentPack : null);
        await dlg.ShowDialog(this);
        if (!string.IsNullOrWhiteSpace(dlg.ResultMessage)) statusFooterText.Text = dlg.ResultMessage;
    }

    private async Task OnOpenThemeStoreAsync()
    {
        if (HasActiveTheme) workspace.SaveCurrentTheme(currentPack);
        var dlg = new ThemeStoreWindow(workspace, null, canUploadActiveTheme: HasActiveTheme);
        await dlg.ShowDialog(this);
        if (dlg.Accepted && !string.IsNullOrWhiteSpace(dlg.InstalledThemeDir))
        {
            currentPack = workspace.SwitchToThemeDirectory(dlg.InstalledThemeDir);
            currentPack.Normalize();
            hasActiveTheme = true;
            ResetUndoHistory();
            ApplyWorkspaceActiveState();
            RefreshIconsAndFontsDropdowns();
            RefreshThemeSelectorCombo(workspace.WorkspaceDir);
            BindWholePack(currentPack.Root);
            workspacePathText.Text = "Theme folder: " + workspace.WorkspaceDir;
        }
    }

    private async Task OnUploadThemeStoreAsync()
    {
        if (!HasActiveTheme) return;
        ThemePackageService.StampPackDatesForRelease(currentPack);
        workspace.SaveCurrentTheme(currentPack);
        byte[] thumb = studioCanvas.CaptureThumbnailPng(960, 360);
        var dlg = new UploadThemeDialog(currentPack, workspace.WorkspaceDir, thumb,
            () => studioCanvas.CaptureThumbnailPng(960, 360),
            p => { workspace.SaveCurrentTheme(p); return true; },
            snapCanvasFn: () => studioCanvas.CaptureThumbnailPng(1280, 480));
        await dlg.ShowDialog(this);
        RefreshSnapshotButtonBadge();
        if (dlg.MetadataModified) BindWholePack(selectedNode);
    }

    private int RefreshSnapshotButtonBadge()
    {
        if (!HasActiveTheme)
        {
            snapPreviewBtn.Content = "\U0001F4F7 Snap";
            ToolTip.SetTip(snapPreviewBtn, "Open a theme to capture canvas snapshots for Theme Store upload.");
            return 0;
        }

        int count = ThemeSnapshotTrayService.CountSnapshots(currentPack.Id);
        snapPreviewBtn.Content = count > 0 ? $"\U0001F4F7 Snap ({count})" : "\U0001F4F7 Snap";
        ToolTip.SetTip(snapPreviewBtn, count > 0
            ? $"Capture a 1280\u00D7480 PNG snapshot of the current canvas view ({count} saved for this theme \u2014 pick them in Upload to Theme Store)."
            : "Capture a 1280\u00D7480 PNG snapshot of the current canvas view into this theme's Snapshot Tray for Theme Store upload.");
        return count;
    }

    internal ThemeSnapshotEntry? CaptureEditorSnapshotToTray()
    {
        if (!HasActiveTheme) return null;
        byte[] png = studioCanvas.CaptureThumbnailPng(1280, 480);
        string pageLabel = studioCanvas.GetActivePageLabel();
        bool hasLiveMap = ThemeSnapshotTrayService.PackContainsLiveMap(currentPack.Root);
        string label = ThemeSnapshotTrayService.BuildDefaultSnapshotLabel(
            pageLabel,
            sim.DayMode,
            sim.Charging,
            sim.InPark,
            sim.MapSource,
            hasLiveMap);

        var entry = ThemeSnapshotTrayService.SaveSnapshot(
            currentPack.Id,
            png,
            label,
            pageLabel,
            sim.DayMode);
        int count = RefreshSnapshotButtonBadge();
        statusFooterText.Text = $"Snapshot #{count} saved: {entry.Label} \u2014 open Upload to Store to pick snapshots";
        return entry;
    }

    private async Task OnSnapPreviewClickAsync()
    {
        if (!HasActiveTheme) return;
        try
        {
            CaptureEditorSnapshotToTray();
        }
        catch (Exception ex)
        {
            await UiHelpers.ShowMessageAsync(this, "Could not save canvas snapshot:\n\n" + ex.Message, "Snapshot Error");
        }
    }

    private async Task OnImportWallpaperAsync()
    {
        if (!HasActiveTheme) return;
        string? file = await UiHelpers.PickOpenFileAsync(this, "Select Static Wallpaper Image", "Images", "*.jpg", "*.jpeg", "*.png", "*.webp");
        if (string.IsNullOrWhiteSpace(file)) return;
        try
        {
            string rel = MediaConverterService.ImportStaticBitmap(file, workspace.WorkspaceDir, 1920, 720);
            currentPack.Background.Type = "bitmap";
            currentPack.Background.BitmapAsset = rel;
            BindWholePack(selectedNode);
            SaveCurrentTheme(quiet: true);
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Import Wallpaper Error"); }
    }

    private async Task OnImportAnimatedBackdropAsync()
    {
        if (!HasActiveTheme) return;
        string? file = await UiHelpers.PickOpenFileAsync(this, "Select Animated GIF or Video", "GIF & Video", "*.gif", "*.mp4", "*.mov", "*.m4v", "*.webm");
        if (string.IsNullOrWhiteSpace(file)) return;
        try
        {
            string slot = "backdrop_" + DateTime.Now.ToString("HHmmss");
            var res = await MediaConverterService.ConvertAnimatedMediaToFramesAsync(file, workspace.WorkspaceDir, slot, 960, 360, 16, 6, 82);
            currentPack.Background.Type = "animated_frames";
            currentPack.Background.FramesDir = res.RelativeRef;
            currentPack.Background.Fps = res.Fps;
            BindWholePack(selectedNode);
            SaveCurrentTheme(quiet: true);
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Import Media Error"); }
    }

    private async Task OnImportIconOrImageAsync()
    {
        if (!HasActiveTheme) return;
        string? file = await UiHelpers.PickOpenFileAsync(this, "Select SVG Icon or Image", "SVG & Images", "*.svg", "*.png", "*.jpg", "*.jpeg", "*.webp");
        if (string.IsNullOrWhiteSpace(file)) return;
        try
        {
            string rel = file.EndsWith(".svg", StringComparison.OrdinalIgnoreCase)
                ? MediaConverterService.ImportSvg(file, workspace.WorkspaceDir)
                : MediaConverterService.ImportElementImage(file, workspace.WorkspaceDir);
            RefreshIconsAndFontsDropdowns();
            if (selectedNode != null) { selectedNode.Icon = rel; BindSelectedInspector(); studioCanvas.Bind(currentPack, workspace, sim, selectedNode); }
            SaveCurrentTheme(quiet: true);
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Import Asset Error"); }
    }

    private async Task OnImportFontAsync()
    {
        if (!HasActiveTheme) return;
        string? file = await UiHelpers.PickOpenFileAsync(this, "Select Custom Font (.ttf / .otf)", "Fonts", "*.ttf", "*.otf");
        if (string.IsNullOrWhiteSpace(file)) return;
        try
        {
            string rel = MediaConverterService.ImportFont(file, workspace.WorkspaceDir);
            RefreshIconsAndFontsDropdowns();
            if (selectedNode != null) { selectedNode.Style ??= new WidgetStyleModel(); selectedNode.Style.FontFamily = rel; BindSelectedInspector(); }
            SaveCurrentTheme(quiet: true);
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Import Font Error"); }
    }

    public void CloseActiveWorkspace()
    {
        workspace.CloseWorkspace();
        hasActiveTheme = false;
        selectedNode = null;
        ResetUndoHistory();
        ApplyWorkspaceActiveState();
    }

    private static string? NullIfBlank(string? s) => string.IsNullOrWhiteSpace(s) ? null : s.Trim();
    private static int? TryParseInt(string? s) => int.TryParse(s?.Trim(), NumberStyles.Integer, CultureInfo.InvariantCulture, out int v) ? v : null;
    private static double? TryParseDouble(string? s) => double.TryParse(s?.Trim(), NumberStyles.Float, CultureInfo.InvariantCulture, out double v) ? v : null;

    public void SelfTestTreeStateAndBlankPacks()
    {
        if (HasActiveTheme) throw new InvalidOperationException("MainWindow must start with no active theme loaded.");
        var blankFree = PresetCatalog.CreateNewPack("blank-ff-test", "Blank Freeform", "Tester", "blank_freeform", true);
        var ffEntry = workspace.CreateNewCleanPackWithTheme(blankFree);
        currentPack = workspace.SwitchToThemeDirectory(ffEntry.Directory);
        hasActiveTheme = true;
        ApplyWorkspaceActiveState();
        BindWholePack(currentPack.Root);

        byte[] thumbPng = studioCanvas.CaptureThumbnailPng(960, 360);
        if (thumbPng.Length < 100 || thumbPng[0] != 0x89 || thumbPng[1] != 0x50 || thumbPng[2] != 0x4E || thumbPng[3] != 0x47)
            throw new InvalidOperationException("CaptureThumbnailPng did not produce valid PNG.");

        var defaultInstaller = NemesisInstallerService.ResolveDefaultInstaller()
            ?? throw new InvalidOperationException("NemesisInstallerService failed to resolve bundled installer.");
        if (!Version.TryParse(defaultInstaller.Version, out var resolvedVer) || resolvedVer < new Version(0, 5, 0))
            throw new InvalidOperationException($"NemesisInstallerService resolved stale version '{defaultInstaller.Version}'.");

        var exportDlg = new ExportUsbDialog(workspace, currentPack);
        string simUsb = Path.Combine(workspace.PacksRootDir, "_sim_usb_mac");
        var (expThemes, expVer, expFiles) = exportDlg.ExportToDirectory(simUsb, true, true);
        exportDlg.Close();
        if (expThemes != 1 || !File.Exists(Path.Combine(simUsb, "packages", "gen5w.launcher.zip")) || !expFiles.Contains("packages/gen5w.launcher.zip"))
            throw new InvalidOperationException("ExportUsbDialog USB staging failed.");

        // Verify nested freeform drag keeps local relative bounds
        currentPack.Tokens.ShowSystemBar = true;
        var nested = new LayoutNodeModel
        {
            Id = "ff_host", Type = "panel", Layout = "freeform", Width = 1920, Height = 680,
            Children = new List<LayoutNodeModel>
            {
                new()
                {
                    Id = "sys_b", Type = "panel", Layout = "freeform", Bounds = new double[] { 646, 50, 620, 540 }, PaddingPx = new[] { 10, 12, 10, 12 },
                    Children = new List<LayoutNodeModel>
                    {
                        new() { Id = "sys_b_item1", Kind = "tile", Title = "Item 1", Bounds = new double[] { 64, 20, 200, 80 } }
                    }
                }
            }
        };
        currentPack.Root.Children ??= new List<LayoutNodeModel>();
        currentPack.Root.Children.Add(nested);
        var item1 = nested.Children![0].Children![0];
        BindWholePack(item1);
        if (!studioCanvas.SimulateFreeformInteractionForTest(item1, 0, 30, 21))
            throw new InvalidOperationException("Expected freeform drag to mutate bounds.");
        if (Math.Abs(item1.Bounds![0] - 94) > 1 || Math.Abs(item1.Bounds[1] - 44) > 1)
            throw new InvalidOperationException($"Nested freeform drag corrupted bounds [{item1.Bounds[0]}, {item1.Bounds[1]}].");

        string aiPrompt = AiThemeContextBuilder.BuildPrompt(currentPack, includeActiveThemeJson: true);
        if (!aiPrompt.Contains($"v{PresetCatalog.StudioVersion}", StringComparison.Ordinal)
            || !aiPrompt.Contains("swipeEnabled", StringComparison.Ordinal)
            || !aiPrompt.Contains("visibleWhen", StringComparison.Ordinal)
            || !aiPrompt.Contains("hev.average", StringComparison.Ordinal))
            throw new InvalidOperationException("AI Context prompt missing version or new v0.6.4 schema docs.");

        // Verify swipeEnabled, visibleWhen/hideMode, hev.*, and WhatsNewTracker on macOS port
        var swipePager = new LayoutNodeModel
        {
            Id = "mac_swipe_pager",
            Type = "panel",
            Layout = "pager",
            ShowDots = true,
            Children = new List<LayoutNodeModel>
            {
                new() { Id = "mp1", PageTitle = "Main", Type = "panel", Layout = "grid", Children = new List<LayoutNodeModel>() },
                new() { Id = "mp2", PageTitle = "Apps", Type = "panel", Layout = "grid", Children = new List<LayoutNodeModel>() },
                new() { Id = "mp3", PageTitle = "Secret", Type = "panel", Layout = "grid", SwipeEnabled = false, Children = new List<LayoutNodeModel>() }
            }
        };
        currentPack.Root.Children.Add(swipePager);
        if (!swipePager.HasVisibleBuiltinIndicator || !swipePager.Children[2].DisplayLabel.Contains("[Button-Only]", StringComparison.Ordinal))
            throw new InvalidOperationException("macOS swipeEnabled indicator/badge check failed.");

        var visTile = new LayoutNodeModel { Id = "mac_vis_tile", Kind = "tile", Title = "Driving", VisibleWhen = "!gear.park", HideMode = "collapse" };
        var hevTile = new LayoutNodeModel { Id = "mac_hev_tile", Kind = "text", TelemetryKey = "hev.average", Unit = "km/L" };
        swipePager.Children[0].Children!.Add(visTile);
        swipePager.Children[0].Children!.Add(hevTile);
        sim.InPark = true;
        BindWholePack(visTile);
        if (studioCanvas.EvaluateNodeVisibility(visTile) || !studioCanvas.IsNodeHiddenByRule(visTile))
            throw new InvalidOperationException("macOS live visibleWhen evaluation failed.");
        if (VisibilityRuleEvaluator.Evaluate("charging", _ => TelemetryEvalValue.Missing)
            || VisibilityRuleEvaluator.Evaluate("charging == CHARGING", _ => TelemetryEvalValue.Missing)
            || VisibilityRuleEvaluator.Evaluate("moving", _ => TelemetryEvalValue.Missing)
            || !VisibilityRuleEvaluator.Evaluate("media.source == CarPlay", k => k == "media.source" ? new TelemetryEvalValue("CarPlay", "CarPlay", null) : TelemetryEvalValue.Missing)
            || VisibilityRuleEvaluator.Evaluate("climate.raw_off", k => k == "climate.raw_off" ? new TelemetryEvalValue("OFF", "CLIMATE OFF", null) : TelemetryEvalValue.Missing))
            throw new InvalidOperationException("macOS VisibilityRuleEvaluator parity check failed.");

        // Verify EV Utility Mode presets, sensor, AI Context docs, and live simulation/visibility rules on macOS port
        foreach (string utilCmd in new[] { "utility_mode_toggle", "utility_mode_on", "utility_mode_off" })
        {
            var preset = PresetCatalog.ActionPresets.FirstOrDefault(p => !p.IsHeader && p.ActionType == "car_cmd" && p.Cmd == utilCmd)
                ?? throw new InvalidOperationException($"macOS PresetCatalog.ActionPresets missing car_cmd '{utilCmd}'.");
            if (preset.DefaultSensorKey != "hv.utility_mode")
                throw new InvalidOperationException($"macOS Utility Mode preset '{utilCmd}' must bind DefaultSensorKey='hv.utility_mode'.");
        }
        var macUtilSensor = PresetCatalog.TelemetrySensors.FirstOrDefault(s => !s.IsHeader && s.Key == "hv.utility_mode")
            ?? throw new InvalidOperationException("macOS PresetCatalog.TelemetrySensors missing 'hv.utility_mode'.");
        if (macUtilSensor.DefaultMin != 0 || macUtilSensor.DefaultMax != 1)
            throw new InvalidOperationException("macOS hv.utility_mode sensor must have gauge range 0..1.");
        if (!aiPrompt.Contains("utility_mode_toggle", StringComparison.Ordinal)
            || !aiPrompt.Contains("`hv.utility_mode`", StringComparison.Ordinal))
            throw new InvalidOperationException("macOS AI Context prompt missing Utility Mode presets or hv.utility_mode.");
        var utilBareTile = new LayoutNodeModel { Id = "mac_util_bare", Kind = "tile", Title = "Util", TelemetryKey = "hv.utility_mode", VisibleWhen = "hv.utility_mode" };
        var utilOnTile = new LayoutNodeModel { Id = "mac_util_on", Kind = "tile", Title = "Util ON", TelemetryKey = "hv.utility_mode", VisibleWhen = "hv.utility_mode == ON" };
        swipePager.Children[0].Children!.Add(utilBareTile);
        swipePager.Children[0].Children!.Add(utilOnTile);
        sim.UtilityMode = false;
        BindWholePack(utilBareTile);
        if (studioCanvas.EvaluateNodeVisibility(utilBareTile) || studioCanvas.EvaluateNodeVisibility(utilOnTile))
            throw new InvalidOperationException("macOS hv.utility_mode visibility rules must evaluate false when UtilityMode is OFF.");
        sim.UtilityMode = true;
        BindWholePack(utilBareTile);
        if (!studioCanvas.EvaluateNodeVisibility(utilBareTile) || !studioCanvas.EvaluateNodeVisibility(utilOnTile))
            throw new InvalidOperationException("macOS hv.utility_mode visibility rules must evaluate true when UtilityMode is ON.");
        sim.UtilityMode = false;

        // Verify Gas / ICE & Performance (N-Series) sensors, visibility presets, live unit rendering, & visibility rules on macOS port
        var iceKeys = new[]
        {
            "engine.rpm", "engine.oil_temp", "engine.coolant_temp", "engine.boost_psi",
            "engine.power_hp", "engine.torque_lbft", "engine.g_long", "engine.g_lat",
            "engine.drive_mode", "engine.running", "engine.mil", "engine.oil_status",
            "fuel.level", "fuel.disp_level", "fuel.range", "fuel.avg_economy",
            "fuel.low_warn", "gear.position"
        };
        foreach (string ik in iceKeys)
        {
            if (!PresetCatalog.TelemetrySensors.Any(s => !s.IsHeader && s.Key == ik))
                throw new InvalidOperationException($"macOS PresetCatalog.TelemetrySensors missing ICE sensor '{ik}'.");
            if (!aiPrompt.Contains($"`{ik}`", StringComparison.Ordinal))
                throw new InvalidOperationException($"macOS AI Context prompt missing ICE sensor '{ik}'.");
        }
        foreach (string expr in new[] { "engine.running", "engine.drive_mode == 'N'", "fuel.low_warn", "engine.mil" })
        {
            if (!PresetCatalog.VisibilityPresets.Any(p => p.Expression == expr))
                throw new InvalidOperationException($"macOS PresetCatalog.VisibilityPresets missing ICE preset '{expr}'.");
        }

        static void CollectAvaloniaTexts(Avalonia.LogicalTree.ILogical node, List<string> acc)
        {
            if (node is TextBlock tb && !string.IsNullOrEmpty(tb.Text)) acc.Add(tb.Text);
            foreach (var ch in node.LogicalChildren)
                CollectAvaloniaTexts(ch, acc);
        }

        bool origIcePark = sim.InPark;
        bool origIceRun = sim.EngineRunning;
        string origIceMode = sim.EngineDriveMode;
        bool origIceFuelWarn = sim.FuelLowWarn;
        bool origIceMil = sim.EngineMil;
        try
        {
            sim.InPark = false;
            sim.EngineRunning = true;
            sim.EngineDriveMode = "N";
            sim.FuelLowWarn = false;
            sim.EngineMil = false;

            var iceUsPack = PresetCatalog.CreateNewPack("mac-ice-us", "ICE US", "T", "blank_grid", true, null, "mph", "F");
            var iceUsKids = iceUsPack.Root.Children![1].Children!;
            iceUsKids.Add(new LayoutNodeModel { Id = "ice_rpm", Kind = "text", TelemetryKey = "engine.rpm" });
            iceUsKids.Add(new LayoutNodeModel { Id = "ice_oil", Kind = "progress_bar", TelemetryKey = "engine.oil_temp", MinValue = 0, MaxValue = 150, ShowText = true });
            iceUsKids.Add(new LayoutNodeModel { Id = "ice_coolant", Kind = "text", TelemetryKey = "engine.coolant_temp" });
            iceUsKids.Add(new LayoutNodeModel { Id = "ice_boost", Kind = "text", TelemetryKey = "engine.boost_psi" });
            iceUsKids.Add(new LayoutNodeModel { Id = "ice_boost_bar", Kind = "text", TelemetryKey = "engine.boost_psi", Unit = "bar" });
            iceUsKids.Add(new LayoutNodeModel { Id = "ice_boost_kpa", Kind = "text", TelemetryKey = "engine.boost_psi", Unit = "kPa" });
            iceUsKids.Add(new LayoutNodeModel { Id = "ice_mode", Kind = "text", TelemetryKey = "engine.drive_mode" });
            iceUsKids.Add(new LayoutNodeModel { Id = "ice_range", Kind = "text", TelemetryKey = "fuel.range" });
            studioCanvas.Bind(iceUsPack, workspace, sim, iceUsPack.Root);
            var iceUsTexts = new List<string>();
            CollectAvaloniaTexts(studioCanvas, iceUsTexts);
            if (!iceUsTexts.Contains("2450 rpm")
                || !iceUsTexts.Contains("185\u00B0F")
                || !iceUsTexts.Contains("194\u00B0F")
                || !iceUsTexts.Contains("11.4 psi")
                || !iceUsTexts.Contains("0.79 bar")
                || !iceUsTexts.Contains("78.6 kPa")
                || !iceUsTexts.Contains("N")
                || !iceUsTexts.Contains("240 mi"))
            {
                throw new InvalidOperationException("macOS ICE US render check failed: " + string.Join(" | ", iceUsTexts));
            }

            sim.InPark = true;
            var iceMetricPack = PresetCatalog.CreateNewPack("mac-ice-metric", "ICE Metric", "T", "blank_grid", true, null, "kmh", "C");
            var iceMetricKids = iceMetricPack.Root.Children![1].Children!;
            iceMetricKids.Add(new LayoutNodeModel { Id = "ice_rpm_m", Kind = "text", TelemetryKey = "engine.rpm" });
            iceMetricKids.Add(new LayoutNodeModel { Id = "ice_oil_m", Kind = "progress_bar", TelemetryKey = "engine.oil_temp", MinValue = 0, MaxValue = 150, ShowText = true });
            iceMetricKids.Add(new LayoutNodeModel { Id = "ice_coolant_m", Kind = "text", TelemetryKey = "engine.coolant_temp" });
            iceMetricKids.Add(new LayoutNodeModel { Id = "ice_boost_m", Kind = "text", TelemetryKey = "engine.boost_psi" });
            iceMetricKids.Add(new LayoutNodeModel { Id = "ice_range_m", Kind = "text", TelemetryKey = "fuel.range" });
            studioCanvas.Bind(iceMetricPack, workspace, sim, iceMetricPack.Root);
            var iceMetricTexts = new List<string>();
            CollectAvaloniaTexts(studioCanvas, iceMetricTexts);
            if (!iceMetricTexts.Contains("850 rpm")
                || !iceMetricTexts.Contains("85\u00B0C")
                || !iceMetricTexts.Contains("90\u00B0C")
                || !iceMetricTexts.Contains("0.0 psi")
                || !iceMetricTexts.Contains("386 km"))
            {
                throw new InvalidOperationException("macOS ICE Metric render check failed: " + string.Join(" | ", iceMetricTexts));
            }

            var nModeNode = new LayoutNodeModel { Id = "mac_ice_vis_n", Kind = "tile", VisibleWhen = "engine.drive_mode == 'N'" };
            var c1ModeNode = new LayoutNodeModel { Id = "mac_ice_vis_c1", Kind = "tile", VisibleWhen = "engine.drive_mode == 4" };
            var c2ModeNode = new LayoutNodeModel { Id = "mac_ice_vis_c2", Kind = "tile", VisibleWhen = "engine.drive_mode == 13" };
            var runNode = new LayoutNodeModel { Id = "mac_ice_vis_run", Kind = "tile", VisibleWhen = "engine.running" };
            var fuelWarnNode = new LayoutNodeModel { Id = "mac_ice_vis_fuel", Kind = "tile", VisibleWhen = "fuel.low_warn" };
            var milNode = new LayoutNodeModel { Id = "mac_ice_vis_mil", Kind = "tile", VisibleWhen = "engine.mil" };
            var rpmNode = new LayoutNodeModel { Id = "mac_ice_vis_rpm", Kind = "tile", VisibleWhen = "engine.rpm >= 2000" };
            if (!studioCanvas.EvaluateNodeVisibility(nModeNode)
                || studioCanvas.EvaluateNodeVisibility(c1ModeNode)
                || studioCanvas.EvaluateNodeVisibility(c2ModeNode)
                || !studioCanvas.EvaluateNodeVisibility(runNode)
                || studioCanvas.EvaluateNodeVisibility(fuelWarnNode)
                || studioCanvas.EvaluateNodeVisibility(milNode)
                || studioCanvas.EvaluateNodeVisibility(rpmNode))
            {
                throw new InvalidOperationException("macOS ICE visibility rules failed in parked N-mode state.");
            }
            sim.EngineDriveMode = "CUSTOM 1";
            if (!studioCanvas.EvaluateNodeVisibility(c1ModeNode) || studioCanvas.EvaluateNodeVisibility(c2ModeNode))
                throw new InvalidOperationException("macOS engine.drive_mode CUSTOM 1 must map to numeric code 4.");
            sim.EngineDriveMode = "CUSTOM 2";
            if (!studioCanvas.EvaluateNodeVisibility(c2ModeNode) || studioCanvas.EvaluateNodeVisibility(c1ModeNode))
                throw new InvalidOperationException("macOS engine.drive_mode CUSTOM 2 must map to numeric code 13.");
            sim.EngineDriveMode = "SPORT";
            sim.EngineRunning = false;
            sim.FuelLowWarn = true;
            sim.EngineMil = true;
            if (studioCanvas.EvaluateNodeVisibility(nModeNode)
                || studioCanvas.EvaluateNodeVisibility(runNode)
                || !studioCanvas.EvaluateNodeVisibility(fuelWarnNode)
                || !studioCanvas.EvaluateNodeVisibility(milNode))
            {
                throw new InvalidOperationException("macOS ICE visibility rules failed after state transition.");
            }
            sim.EngineRunning = true;
            sim.InPark = false;
            if (!studioCanvas.EvaluateNodeVisibility(rpmNode))
                throw new InvalidOperationException("macOS engine.rpm >= 2000 visibility rule failed while driving.");
        }
        finally
        {
            sim.InPark = origIcePark;
            sim.EngineRunning = origIceRun;
            sim.EngineDriveMode = origIceMode;
            sim.FuelLowWarn = origIceFuelWarn;
            sim.EngineMil = origIceMil;
            BindWholePack(currentPack.Root);
        }

        // Verify Live Map (live_map), In-Theme Day/Night ("day" & background.day), Asset Bundling, & map.*/car.day_mode on macOS port
        if (!PresetCatalog.WidgetKinds.Contains("live_map"))
            throw new InvalidOperationException("macOS PresetCatalog.WidgetKinds missing 'live_map'.");
        if (PresetCatalog.MapTintPresets.Count < 7)
            throw new InvalidOperationException("macOS PresetCatalog.MapTintPresets must contain at least 7 presets.");
        foreach (string mk in new[] { "map.active", "map.source", "car.day_mode" })
        {
            if (!PresetCatalog.TelemetrySensors.Any(s => !s.IsHeader && s.Key == mk))
                throw new InvalidOperationException($"macOS PresetCatalog.TelemetrySensors missing '{mk}'.");
            if (!aiPrompt.Contains($"`{mk}`", StringComparison.Ordinal))
                throw new InvalidOperationException($"macOS AiThemeContextBuilder missing '{mk}'.");
        }
        foreach (string mExpr in new[] { "map.active", "!map.active", "map.source == 'phone'", "map.source == 'car'", "car.day_mode", "!car.day_mode" })
        {
            if (!PresetCatalog.VisibilityPresets.Any(p => p.Expression == mExpr))
                throw new InvalidOperationException($"macOS PresetCatalog.VisibilityPresets missing '{mExpr}'.");
        }
        if (!aiPrompt.Contains("live_map", StringComparison.Ordinal)
            || !aiPrompt.Contains("mapSource", StringComparison.Ordinal)
            || !aiPrompt.Contains("phoneColorMatrix", StringComparison.Ordinal)
            || !aiPrompt.Contains("phoneDayColorMatrix", StringComparison.Ordinal)
            || !aiPrompt.Contains("carColorMatrix", StringComparison.Ordinal)
            || !aiPrompt.Contains("carDayColorMatrix", StringComparison.Ordinal)
            || !aiPrompt.Contains("mapMask", StringComparison.Ordinal)
            || !aiPrompt.Contains("mapMaskCar", StringComparison.Ordinal)
            || !aiPrompt.Contains("background.day", StringComparison.Ordinal)
            || !aiPrompt.Contains("\"day\":", StringComparison.Ordinal)
            || !aiPrompt.Contains("map.active", StringComparison.Ordinal)
            || !aiPrompt.Contains("car.day_mode", StringComparison.Ordinal)
            || !aiPrompt.Contains("engine.rpm", StringComparison.Ordinal)
            || !aiPrompt.Contains("engine.boost_psi", StringComparison.Ordinal)
            || !aiPrompt.Contains("engine.drive_mode", StringComparison.Ordinal)
            || !aiPrompt.Contains("2048", StringComparison.Ordinal))
            throw new InvalidOperationException("macOS AiThemeContextBuilder missing required v0.6.7 live_map / day / ICE / visibleWhen documentation markers.");

        var macCyan = PresetCatalog.MapTintPresets.First(p => p.Id == "midnight_cyan").Matrix!;
        var macDayMat = PresetCatalog.MapTintPresets.First(p => p.Id == "soft_day_light").Matrix!;
        var macEmerald = PresetCatalog.MapTintPresets.First(p => p.Id == "emerald_ev").Matrix!;
        var macAmber = PresetCatalog.MapTintPresets.First(p => p.Id == "amber_tactical").Matrix!;

        var macMapPack = PresetCatalog.CreateNewPack("mac-livemap-day", "Mac Live Map Day", "T", "blank_grid", true);
        macMapPack.Background.Type = "bitmap";
        macMapPack.Background.BitmapAsset = "media/night_bg.jpg";
        macMapPack.Background.Day = new BackgroundDayOverrideModel
        {
            PrimaryColor = "#FFF1F5F9",
            SecondaryColor = "#FFE2E8F0",
            AccentColor = "#FF0284C7",
            DimColor = "#22000000",
            BitmapAsset = "media/day_bg.jpg",
            FramesDir = "anim/stale_day_frames"
        };
        var macMapWidget = PresetCatalog.CreateLiveMapWidget("phone");
        macMapWidget.Id = "mac_live_map";
        macMapWidget.BitmapAsset = "img/map_fallback.png";
        macMapWidget.Style!.PhoneColorMatrix = macCyan;
        macMapWidget.Style.PhoneDayColorMatrix = macDayMat;
        macMapWidget.Style.CarColorMatrix = macEmerald;
        macMapWidget.Style.CarDayColorMatrix = macAmber;
        macMapWidget.Style.MapMask = "img/map_mask.png";
        macMapWidget.Style.MapMaskCar = "img/map_mask_car.png";
        macMapWidget.Day = new NodeDayOverrideModel
        {
            BitmapAsset = "img/map_fallback_day.png",
            Icon = "icons/navi_day.svg",
            Style = new WidgetStyleModel
            {
                BgColor = "#E8F8FAFC",
                TextColor = "#FF0F172A",
                BgBitmapAsset = "img/panel_day_bg.png",
                BgAnimAsset = "anim/day_pulse",
                MapMask = "img/map_mask_day.png",
                MapMaskCar = "img/map_mask_car_day.png"
            }
        };
        macMapPack.Root.Children![1].Children!.Add(macMapWidget);

        var macMapRt = ThemePackModel.FromJson(macMapPack.ToJsonString());
        var macRtNode = macMapRt.Root.Children![1].Children!.First(c => c.Id == "mac_live_map");
        if (macRtNode.Kind != "live_map"
            || macRtNode.MapSource != "phone"
            || macRtNode.BitmapAsset != "img/map_fallback.png"
            || macRtNode.Style?.PhoneColorMatrix is not { Length: 20 }
            || macRtNode.Style?.CarColorMatrix is not { Length: 20 }
            || macRtNode.Style?.MapMask != "img/map_mask.png"
            || macRtNode.Style?.MapMaskCar != "img/map_mask_car.png"
            || macRtNode.Day?.BitmapAsset != "img/map_fallback_day.png"
            || macRtNode.Day?.Style?.BgBitmapAsset != "img/panel_day_bg.png"
            || macMapRt.Background.Day?.BitmapAsset != "media/day_bg.jpg")
        {
            throw new InvalidOperationException("macOS live_map / day / background.day round-trip failed.");
        }

        var macPruned = macMapPack.DeepClone();
        ThemePackageService.PruneInactiveFieldsForRelease(macPruned);
        if (macPruned.Background.Day?.BitmapAsset != "media/day_bg.jpg" || macPruned.Background.Day?.FramesDir != null)
            throw new InvalidOperationException("macOS PruneInactiveFieldsForRelease background.day check failed.");
        var (macRefFiles, macRefDirs) = ThemePackageService.CollectReferencedAssets(macMapPack);
        foreach (string reqAsset in new[] { "media/day_bg.jpg", "img/map_fallback.png", "img/map_mask.png", "img/map_mask_car.png", "img/map_fallback_day.png", "img/panel_day_bg.png", "img/map_mask_day.png", "img/map_mask_car_day.png" })
        {
            if (!macRefFiles.Contains(reqAsset))
                throw new InvalidOperationException($"macOS CollectReferencedAssets missed '{reqAsset}'.");
        }
        if (!macRefDirs.Contains("anim/day_pulse/") || macRefDirs.Contains("anim/stale_day_frames/"))
            throw new InvalidOperationException("macOS CollectReferencedAssets day dir check failed.");

        // End-to-end ZIP bundle check with real PNG/JPG assets on disk for live_map + day + background.day
        string macBundleDir = Path.Combine(workspace.PacksRootDir, "_mac_livemap_bundle_test");
        try
        {
            Directory.CreateDirectory(Path.Combine(macBundleDir, "media"));
            Directory.CreateDirectory(Path.Combine(macBundleDir, "img"));
            Directory.CreateDirectory(Path.Combine(macBundleDir, "icons"));
            Directory.CreateDirectory(Path.Combine(macBundleDir, "anim", "day_pulse"));
            byte[] tinyJpg = new byte[] { 0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01, 0x01, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0xFF, 0xD9 };
            File.WriteAllBytes(Path.Combine(macBundleDir, "media", "night_bg.jpg"), tinyJpg);
            File.WriteAllBytes(Path.Combine(macBundleDir, "media", "day_bg.jpg"), tinyJpg);
            File.WriteAllBytes(Path.Combine(macBundleDir, "img", "map_fallback.png"), thumbPng);
            File.WriteAllBytes(Path.Combine(macBundleDir, "img", "map_mask.png"), thumbPng);
            File.WriteAllBytes(Path.Combine(macBundleDir, "img", "map_mask_car.png"), thumbPng);
            File.WriteAllBytes(Path.Combine(macBundleDir, "img", "map_fallback_day.png"), thumbPng);
            File.WriteAllBytes(Path.Combine(macBundleDir, "img", "panel_day_bg.png"), thumbPng);
            File.WriteAllBytes(Path.Combine(macBundleDir, "img", "map_mask_day.png"), thumbPng);
            File.WriteAllBytes(Path.Combine(macBundleDir, "img", "map_mask_car_day.png"), thumbPng);
            File.WriteAllText(Path.Combine(macBundleDir, "icons", "navi_day.svg"), "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\"><circle cx=\"12\" cy=\"12\" r=\"6\"/></svg>");
            File.WriteAllText(Path.Combine(macBundleDir, "anim", "day_pulse", "frames.json"), "{\"fps\":12,\"frames\":[\"f1.jpg\"]}");
            File.WriteAllBytes(Path.Combine(macBundleDir, "anim", "day_pulse", "f1.jpg"), tinyJpg);
            File.WriteAllText(Path.Combine(macBundleDir, "layout.json"), macMapPack.ToJsonString());

            string macZipPath = Path.Combine(macBundleDir, "out.zip");
            var macBuilt = ThemePackageService.BuildSingleThemeZip(macMapPack, macBundleDir, thumbPng, macZipPath);
            var macZipEntries = new HashSet<string>(macBuilt.Manifest.Files.Select(f => f.Path), StringComparer.OrdinalIgnoreCase);
            foreach (string zEntry in new[] { "media/day_bg.jpg", "img/map_fallback.png", "img/map_mask.png", "img/map_mask_car.png", "img/map_fallback_day.png", "img/panel_day_bg.png", "img/map_mask_day.png", "img/map_mask_car_day.png", "icons/navi_day.svg", "anim/day_pulse/f1.jpg" })
            {
                if (!macZipEntries.Contains(zEntry))
                    throw new InvalidOperationException($"macOS BuildSingleThemeZip dropped '{zEntry}'.");
            }
        }
        finally
        {
            if (Directory.Exists(macBundleDir)) { try { Directory.Delete(macBundleDir, true); } catch { } }
        }

        string macLongRule = string.Join(" || ", Enumerable.Repeat("(map.active && map.source == PHONE && car.day_mode == DAY)", 16));
        if (macLongRule.Length <= 512 || !VisibilityRuleEvaluator.TryValidate(macLongRule, out _))
            throw new InvalidOperationException("macOS VisibilityRuleEvaluator >512 char rule check failed.");

        bool origMacDay = sim.DayMode;
        string origMacSrc = sim.MapSource;
        try
        {
            var rAct = new LayoutNodeModel { Id = "mr_act", Kind = "tile", VisibleWhen = "map.active" };
            var rPh = new LayoutNodeModel { Id = "mr_ph", Kind = "tile", VisibleWhen = "map.source == 'phone'" };
            var rCar = new LayoutNodeModel { Id = "mr_car", Kind = "tile", VisibleWhen = "map.source == CAR" };
            var rNone = new LayoutNodeModel { Id = "mr_none", Kind = "tile", VisibleWhen = "map.source == NONE" };
            var rDay = new LayoutNodeModel { Id = "mr_day", Kind = "tile", VisibleWhen = "car.day_mode && car.day_mode == DAY" };
            var rNight = new LayoutNodeModel { Id = "mr_night", Kind = "tile", VisibleWhen = "!car.day_mode && car.day_mode == NIGHT" };
            var rLong = new LayoutNodeModel { Id = "mr_long", Kind = "tile", VisibleWhen = macLongRule };

            sim.MapSource = "phone";
            sim.DayMode = true;
            studioCanvas.Bind(macMapPack, workspace, sim, macMapWidget);
            studioCanvas.TryGetNodeRefRect(macMapWidget, out Rect macRectPhoneDay);
            if (!studioCanvas.EvaluateNodeVisibility(rAct) || !studioCanvas.EvaluateNodeVisibility(rPh)
                || studioCanvas.EvaluateNodeVisibility(rCar) || studioCanvas.EvaluateNodeVisibility(rNone)
                || !studioCanvas.EvaluateNodeVisibility(rDay) || studioCanvas.EvaluateNodeVisibility(rNight)
                || !studioCanvas.EvaluateNodeVisibility(rLong))
                throw new InvalidOperationException("macOS canvas map.*/car.day_mode evaluation failed (Phone + Day).");

            sim.MapSource = "car";
            sim.DayMode = false;
            studioCanvas.Bind(macMapPack, workspace, sim, macMapWidget);
            studioCanvas.TryGetNodeRefRect(macMapWidget, out Rect macRectCarNight);
            if (!studioCanvas.EvaluateNodeVisibility(rAct) || studioCanvas.EvaluateNodeVisibility(rPh)
                || !studioCanvas.EvaluateNodeVisibility(rCar) || studioCanvas.EvaluateNodeVisibility(rDay)
                || !studioCanvas.EvaluateNodeVisibility(rNight) || studioCanvas.EvaluateNodeVisibility(rLong))
                throw new InvalidOperationException("macOS canvas map.*/car.day_mode evaluation failed (Car + Night).");

            sim.MapSource = "none";
            studioCanvas.Bind(macMapPack, workspace, sim, macMapWidget);
            studioCanvas.TryGetNodeRefRect(macMapWidget, out Rect macRectOff);
            if (studioCanvas.EvaluateNodeVisibility(rAct) || !studioCanvas.EvaluateNodeVisibility(rNone))
                throw new InvalidOperationException("macOS canvas map.* evaluation failed (Map Off).");
            if (Math.Abs(macRectPhoneDay.Width - macRectCarNight.Width) > 0.5
                || Math.Abs(macRectPhoneDay.Height - macRectCarNight.Height) > 0.5
                || Math.Abs(macRectPhoneDay.Width - macRectOff.Width) > 0.5
                || Math.Abs(macRectPhoneDay.Height - macRectOff.Height) > 0.5)
                throw new InvalidOperationException("macOS live_map bounds changed when toggling MapSource / DayMode!");
        }
        finally
        {
            sim.DayMode = origMacDay;
            sim.MapSource = origMacSrc;
            BindWholePack(currentPack.Root);
        }

        // Verify v0.6.8+: Custom Clock Format + Uppercase, Speed-Linked Animation Rate, sxm_info + audio.muted, & AI Context
        if (PresetCatalog.StudioVersion != "0.6.9")
            throw new InvalidOperationException($"macOS expected StudioVersion '0.6.9', got '{PresetCatalog.StudioVersion}'.");
        if (!PresetCatalog.ActionPresets.Any(p => !p.IsHeader && p.ActionType == "sxm_info"))
            throw new InvalidOperationException("macOS PresetCatalog.ActionPresets missing 'sxm_info' preset.");
        if (!actionTypeCombo.Items.Contains("sxm_info"))
            throw new InvalidOperationException("macOS actionTypeCombo missing 'sxm_info'.");
        if (PresetCatalog.TelemetrySensors.Count(s => !s.IsHeader && s.Key == "audio.muted") != 1)
            throw new InvalidOperationException("macOS PresetCatalog.TelemetrySensors must contain exactly 1 'audio.muted' entry.");
        if (!aiPrompt.Contains("clockFormat", StringComparison.Ordinal)
            || !aiPrompt.Contains("clockUppercase", StringComparison.Ordinal)
            || !aiPrompt.Contains("animSpeedKey", StringComparison.Ordinal)
            || !aiPrompt.Contains("animMinFps", StringComparison.Ordinal)
            || !aiPrompt.Contains("animMaxFps", StringComparison.Ordinal)
            || !aiPrompt.Contains("animSpeedRange", StringComparison.Ordinal)
            || !aiPrompt.Contains("sxm_info", StringComparison.Ordinal)
            || !aiPrompt.Contains("audio.muted", StringComparison.Ordinal))
        {
            throw new InvalidOperationException("macOS AiThemeContextBuilder missing required v0.6.8 documentation markers.");
        }

        var macRefDt = new DateTime(2026, 7, 4, 15, 8, 9);
        if (!ClockFormatHelper.TryFormatJavaSimpleDate(macRefDt, "MMM, dd, yyyy, hh:mm a", false, out string macFmt1)
            || macFmt1 != "Jul, 04, 2026, 03:08 PM"
            || !ClockFormatHelper.TryFormatJavaSimpleDate(macRefDt, "MMM, dd, yyyy, hh:mm a", true, out string macFmt1Up)
            || macFmt1Up != "JUL, 04, 2026, 03:08 PM"
            || ClockFormatHelper.TryFormatJavaSimpleDate(macRefDt, "bad qqq pattern", false, out string macFmtBad)
            || macFmtBad != "3:08 PM")
        {
            throw new InvalidOperationException("macOS ClockFormatHelper validation failed.");
        }

        const string macV068Json = """
        {
          "formatVersion": 2,
          "id": "mac-v068-test",
          "name": "Mac v068 Test",
          "background": {
            "type": "animated_frames",
            "framesDir": "anim/road",
            "fps": 16,
            "animSpeedKey": "speed_mph",
            "animMinFps": 0,
            "animMaxFps": 24,
            "animSpeedRange": [0, 88]
          },
          "root": {
            "id": "r",
            "type": "panel",
            "layout": "flex_col",
            "children": [
              { "id": "m_clk", "kind": "clock", "format": "MMM, dd, yyyy, hh:mm a", "uppercase": true },
              {
                "id": "m_card",
                "kind": "tile",
                "title": "RPM",
                "style": {
                  "bgAnimAsset": "anim/tach",
                  "animSpeedKey": "engine.rpm",
                  "animMinFps": 2,
                  "animMaxFps": 30,
                  "animSpeedRange": [800, 6500]
                }
              }
            ]
          }
        }
        """;
        var macV068Pack = ThemePackModel.FromJson(macV068Json);
        var macClk = macV068Pack.Root.Children![0];
        var macCard = macV068Pack.Root.Children![1];
        string macV068Out = macV068Pack.ToJsonString();
        if (macClk.ClockFormat != "MMM, dd, yyyy, hh:mm a" || !macClk.ClockUppercase
            || macV068Pack.Background.AnimSpeedKey != "speed_mph"
            || macCard.Style?.AnimSpeedKey != "engine.rpm"
            || !macV068Out.Contains("\"clockFormat\":", StringComparison.Ordinal)
            || !macV068Out.Contains("\"clockUppercase\": true", StringComparison.Ordinal)
            || macV068Out.Contains("\"format\":", StringComparison.Ordinal)
            || macV068Out.Contains("\"uppercase\":", StringComparison.Ordinal))
        {
            throw new InvalidOperationException("macOS v0.6.8 round-trip/alias serialization failed.");
        }

        // Verify Avalonia single-line uppercase clock canvas preview
        var macSingleClkPack = PresetCatalog.CreateNewPack("mac-clk-preview", "Mac Clk", "T", "blank_grid", true);
        macSingleClkPack.Root.Children![1].Children!.Add(new LayoutNodeModel
        {
            Id = "mac_single_clk",
            Kind = "clock",
            ClockFormat = "MMM, dd, yyyy",
            ClockUppercase = true
        });
        studioCanvas.Bind(macSingleClkPack, workspace, sim, macSingleClkPack.Root);
        var macClkTexts = new List<string>();
        CollectAvaloniaTexts(studioCanvas, macClkTexts);
        string macExpectedToday = DateTime.Now.ToString("MMM, dd, yyyy", CultureInfo.InvariantCulture).ToUpperInvariant();
        string macDefaultDateLine = DateTime.Now.ToString("ddd, MMM d", CultureInfo.InvariantCulture).ToUpperInvariant();
        if (!macClkTexts.Contains(macExpectedToday) || macClkTexts.Contains(macDefaultDateLine))
            throw new InvalidOperationException($"macOS single-line uppercase clock preview failed (expected '{macExpectedToday}', must hide '{macDefaultDateLine}').");

        // Verify v0.6.9: Theme Store v1.4 Multi-Screenshot & Demo Video guardrails, SkiaSharp auto-resize, loopback HTTP & Avalonia dialogs
        string macMediaTmp = Path.Combine(workspace.PacksRootDir, "_mac_store_v14_test");
        try
        {
            Directory.CreateDirectory(macMediaTmp);
            var v14Pack = PresetCatalog.CreateNewPack("mac-v14-media", "Mac v1.4 Media", "Tester", "blank_grid", true);
            v14Pack.Revision = 2;
            File.WriteAllText(Path.Combine(macMediaTmp, "layout.json"), v14Pack.ToJsonString());
            string v14Zip = Path.Combine(macMediaTmp, "mac_v14.zip");
            var v14Built = ThemePackageService.BuildSingleThemeZip(v14Pack, macMediaTmp, thumbPng, v14Zip);

            byte[] oversizedMacPng;
            byte[] validMacJpg;
            using (var bigBmp = new SkiaSharp.SKBitmap(2560, 1440))
            using (var bigImg = SkiaSharp.SKImage.FromBitmap(bigBmp))
            using (var bigData = bigImg.Encode(SkiaSharp.SKEncodedImageFormat.Png, 100))
                oversizedMacPng = bigData.ToArray();
            using (var smallBmp = new SkiaSharp.SKBitmap(320, 180))
            using (var smallImg = SkiaSharp.SKImage.FromBitmap(smallBmp))
            using (var smallData = smallImg.Encode(SkiaSharp.SKEncodedImageFormat.Jpeg, 85))
                validMacJpg = smallData.ToArray();

            StoreMediaSelfTest.RunAll(thumbPng, oversizedMacPng, validMacJpg, v14Zip, v14Built.Manifest);

            var macMediaListing = new StoreThemeListing
            {
                Id = "mac-media-ui",
                Name = "Mac Media UI",
                Author = "Tester",
                Version = "1.4.0",
                Revision = 2,
                Category = "EV & Telemetry",
                DownloadUrl = "https://market.ioniqthemes.com/downloads/mac-media.zip",
                ThumbnailUrl = "https://market.ioniqthemes.com/thumbs/mac-media.png",
                Screenshots = new List<StoreScreenshotItem>
                {
                    new() { Url = "https://market.ioniqthemes.com/media/s1.png", ContentType = "image/png", Width = 1280, Height = 480 }
                },
                PreviewVideo = new StorePreviewVideoInfo
                {
                    Url = "https://market.ioniqthemes.com/media/demo.mp4",
                    ContentType = "video/mp4",
                    PosterUrl = "https://market.ioniqthemes.com/media/demo_poster.jpg",
                    Width = 960,
                    Height = 360,
                    DurationMs = 6200,
                    FileSizeBytes = 1200000
                }
            };
            var macDetailDlg = new ThemeDetailDialog(
                macMediaListing,
                thumbPng,
                (_, _) => Task.FromResult(false),
                (_, _) => Task.CompletedTask,
                (_, _) => Task.FromResult(false));
            macDetailDlg.Close();

            string? prevMacSnapRoot = ThemeSnapshotTrayService.RootDirectoryOverride;
            ThemeSnapshotTrayService.RootDirectoryOverride = Path.Combine(macMediaTmp, "ui_snapshots");
            try
            {
                var macSnapEntry = CaptureEditorSnapshotToTray()
                    ?? throw new InvalidOperationException("Mac CaptureEditorSnapshotToTray returned null for active theme.");
                if (!string.Equals(snapPreviewBtn.Content?.ToString(), "\U0001F4F7 Snap (1)", StringComparison.Ordinal))
                    throw new InvalidOperationException($"Mac snapPreviewBtn badge mismatch: '{snapPreviewBtn.Content}'.");
                ThemeSnapshotTrayService.ClearSnapshots(currentPack.Id);
                RefreshSnapshotButtonBadge();
                if (!string.Equals(snapPreviewBtn.Content?.ToString(), "\U0001F4F7 Snap", StringComparison.Ordinal))
                    throw new InvalidOperationException($"Mac snapPreviewBtn badge did not reset after clear: '{snapPreviewBtn.Content}'.");

                byte[] macSnapPng = studioCanvas.CaptureThumbnailPng(1280, 480);
                var macPkgSnap1 = ThemeSnapshotTrayService.SaveSnapshot(v14Pack.Id, macSnapPng, "Wayfinder \u00B7 Day", "Wayfinder", isDayMode: true);
                var macPkgSnap2 = ThemeSnapshotTrayService.SaveSnapshot(v14Pack.Id, macSnapPng, "Wayfinder \u00B7 Night", "Wayfinder", isDayMode: false);
                ThemeSnapshotTrayService.SaveSnapshot(v14Pack.Id, macSnapPng, "Apps \u00B7 Day", "Apps", isDayMode: true);
                ThemeSnapshotTrayService.SaveSnapshot(v14Pack.Id, macSnapPng, "Apps \u00B7 Night", "Apps", isDayMode: false);
                ThemeSnapshotTrayService.SaveSnapshot(v14Pack.Id, macSnapPng, "Media \u00B7 Day", "Media", isDayMode: true);
                var macPkgSnap6 = ThemeSnapshotTrayService.SaveSnapshot(v14Pack.Id, macSnapPng, "Media \u00B7 Night", "Media", isDayMode: false);

                var postSnapMacAudit = ThemePackageService.AuditWorkspaceTheme(v14Pack, macMediaTmp);
                if (!postSnapMacAudit.IsSafe || postSnapMacAudit.ExcludedUnusedFiles.Any(f => f.Contains("snapshot", StringComparison.OrdinalIgnoreCase)))
                    throw new InvalidOperationException("Mac snapshot tray polluted theme workspace audit.");

                var macUploadDlg = new UploadThemeDialog(
                    v14Pack, macMediaTmp, thumbPng, () => thumbPng, _ => true,
                    snapCanvasFn: () => studioCanvas.CaptureThumbnailPng(1280, 480));
                if (macUploadDlg.SavedSnapshotCount != 6 || macUploadDlg.SelectedScreenshotCount != 5)
                    throw new InvalidOperationException($"Mac UploadThemeDialog auto-select init failed: saved={macUploadDlg.SavedSnapshotCount}, selected={macUploadDlg.SelectedScreenshotCount}.");
                if (!string.Equals(macUploadDlg.UploadButtonLabel, "Upload to Theme Store (+5 shots)", StringComparison.Ordinal))
                    throw new InvalidOperationException($"Mac UploadThemeDialog Upload button label mismatch on auto-select: '{macUploadDlg.UploadButtonLabel}'.");
                if (!macUploadDlg.IsUnselectAllVisible || macUploadDlg.IsSelectAllVisible)
                    throw new InvalidOperationException("Mac UploadThemeDialog expected Unselect All visible and Select All hidden/disabled when 5/5 auto-selected.");
                if (macUploadDlg.ToggleSnapshotSelection(macPkgSnap6, true))
                    throw new InvalidOperationException("Mac UploadThemeDialog should reject selecting 6th snapshot while 5 are already selected.");
                if (!macUploadDlg.ToggleSnapshotSelection(macPkgSnap2, false) || macUploadDlg.SelectedScreenshotCount != 4)
                    throw new InvalidOperationException("Mac UploadThemeDialog ToggleSnapshotSelection(false) failed.");
                if (!string.Equals(macUploadDlg.UploadButtonLabel, "Upload to Theme Store (+4 shots)", StringComparison.Ordinal))
                    throw new InvalidOperationException($"Mac UploadThemeDialog Upload button label mismatch after uncheck: '{macUploadDlg.UploadButtonLabel}'.");
                if (!macUploadDlg.IsSelectAllVisible || !macUploadDlg.IsUnselectAllVisible)
                    throw new InvalidOperationException("Mac UploadThemeDialog expected both Select All and Unselect All active on partial selection.");
                if (!macUploadDlg.ToggleSnapshotSelection(macPkgSnap6, true) || macUploadDlg.SelectedScreenshotCount != 5)
                    throw new InvalidOperationException("Mac UploadThemeDialog re-checking 6th snapshot into freed slot failed.");
                if (!string.Equals(macUploadDlg.UploadButtonLabel, "Upload to Theme Store (+5 shots)", StringComparison.Ordinal))
                    throw new InvalidOperationException($"Mac UploadThemeDialog Upload button label mismatch after re-check: '{macUploadDlg.UploadButtonLabel}'.");
                if (!macUploadDlg.PromoteSnapshotToCover(macPkgSnap1))
                    throw new InvalidOperationException("Mac UploadThemeDialog PromoteSnapshotToCover failed.");
                if (macUploadDlg.UnselectAllSavedSnapshots() != 5 || macUploadDlg.SelectedScreenshotCount != 0 || macUploadDlg.SavedSnapshotCount != 6)
                    throw new InvalidOperationException("Mac UploadThemeDialog UnselectAllSavedSnapshots failed or unexpectedly deleted tray files.");
                if (!string.Equals(macUploadDlg.UploadButtonLabel, "Upload to Theme Store", StringComparison.Ordinal))
                    throw new InvalidOperationException($"Mac UploadThemeDialog Upload button label mismatch after Unselect All: '{macUploadDlg.UploadButtonLabel}'.");
                if (macUploadDlg.IsUnselectAllVisible || !macUploadDlg.IsSelectAllVisible)
                    throw new InvalidOperationException("Mac UploadThemeDialog expected Select All visible and Unselect All hidden after Unselect All.");
                if (!macUploadDlg.ToggleSnapshotSelection(macPkgSnap1, true) || macUploadDlg.SelectedScreenshotCount != 1)
                    throw new InvalidOperationException("Mac UploadThemeDialog ToggleSnapshotSelection(true) single select failed.");
                if (!string.Equals(macUploadDlg.UploadButtonLabel, "Upload to Theme Store (+1 shot)", StringComparison.Ordinal))
                    throw new InvalidOperationException($"Mac UploadThemeDialog Upload button singular label mismatch: '{macUploadDlg.UploadButtonLabel}'.");
                if (macUploadDlg.SelectAllSavedSnapshotsUpToLimit() != 4 || macUploadDlg.SelectedScreenshotCount != 5)
                    throw new InvalidOperationException("Mac UploadThemeDialog SelectAllSavedSnapshotsUpToLimit failed.");
                if (!string.Equals(macUploadDlg.UploadButtonLabel, "Upload to Theme Store (+5 shots)", StringComparison.Ordinal))
                    throw new InvalidOperationException($"Mac UploadThemeDialog Upload button label mismatch after Select All: '{macUploadDlg.UploadButtonLabel}'.");

                macUploadDlg.SetPreviewVideoForTest(new StoreUploadVideo { FileName = "demo.mp4", Bytes = new byte[1024], DurationMs = 3000, Width = 960, Height = 360, Codec = "h264" });
                if (!string.Equals(macUploadDlg.UploadButtonLabel, "Upload to Theme Store (+5 shots, 1 video)", StringComparison.Ordinal))
                    throw new InvalidOperationException($"Mac UploadThemeDialog Upload button label mismatch with shots+video: '{macUploadDlg.UploadButtonLabel}'.");
                macUploadDlg.UnselectAllSavedSnapshots();
                if (!string.Equals(macUploadDlg.UploadButtonLabel, "Upload to Theme Store (+1 video)", StringComparison.Ordinal))
                    throw new InvalidOperationException($"Mac UploadThemeDialog Upload button label mismatch with video-only: '{macUploadDlg.UploadButtonLabel}'.");
                macUploadDlg.SetPreviewVideoForTest(null);
                if (!string.Equals(macUploadDlg.UploadButtonLabel, "Upload to Theme Store", StringComparison.Ordinal))
                    throw new InvalidOperationException($"Mac UploadThemeDialog Upload button label mismatch after clearing media: '{macUploadDlg.UploadButtonLabel}'.");
                macUploadDlg.Close();
            }
            finally
            {
                ThemeSnapshotTrayService.RootDirectoryOverride = prevMacSnapRoot;
                RefreshSnapshotButtonBadge();
            }
        }
        finally
        {
            if (Directory.Exists(macMediaTmp)) { try { Directory.Delete(macMediaTmp, true); } catch { } }
        }

        string macSettings = Path.Combine(workspace.PacksRootDir, "_whatsnew_mac_test.json");
        if (!WhatsNewTracker.ShouldShowForVersion("0.6.9", macSettings))
            throw new InvalidOperationException("WhatsNewTracker first run failed.");
        WhatsNewTracker.MarkSeen("0.6.9", macSettings);
        if (WhatsNewTracker.ShouldShowForVersion("0.6.9", macSettings)
            || !WhatsNewTracker.ShouldShowForVersion("0.6.10", macSettings))
            throw new InvalidOperationException("WhatsNewTracker repeat/new-version check failed.");
        var wnDlg = new WhatsNewDialog();
        wnDlg.Close();

        CloseActiveWorkspace();
        if (HasActiveTheme) throw new InvalidOperationException("CloseActiveWorkspace failed.");
    }
}
