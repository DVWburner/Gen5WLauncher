using System;
using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.ComponentModel;
using System.IO;
using System.Linq;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Gen5WStudio.Models;
using Gen5WStudio.Services;

namespace Gen5WStudio;

public sealed class PackThemeRowItem : INotifyPropertyChanged
{
    private bool _isChecked;
    public ThemeLibraryEntry Entry { get; }
    public string Title => Entry.Name;
    public string Subtitle => Entry.IsBuiltInStarter && Entry.Id == "default"
        ? $"id: {Entry.Id} (Bundled inside Launcher APK)"
        : $"id: {Entry.Id}";
    public string Badge => Entry.IsBuiltInStarter ? "STARTER" : "THEME";
    public bool CanDelete { get; }

    public bool IsChecked
    {
        get => _isChecked;
        set
        {
            if (_isChecked != value)
            {
                _isChecked = value;
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(IsChecked)));
            }
        }
    }

    public event PropertyChangedEventHandler? PropertyChanged;

    public PackThemeRowItem(ThemeLibraryEntry entry, bool initialChecked, bool canDelete)
    {
        Entry = entry;
        _isChecked = initialChecked;
        CanDelete = canDelete;
    }
}

public sealed class ExportUsbDialog : Window
{
    private readonly PackWorkspaceService workspace;
    private readonly ThemePackModel? activePack;
    private readonly ObservableCollection<PackThemeRowItem> rows = new();
    private InstallerBundleInfo? activeInstaller;

    private readonly ComboBox usbCombo = new() { HorizontalAlignment = HorizontalAlignment.Stretch };
    private readonly TextBlock usbStatusText = new() { FontSize = 11 };
    private readonly CheckBox includeThemesCheck = new() { Content = "2. EXPORT SELECTED THEMES TO USB/Gen5WLauncher/packs/", FontWeight = FontWeight.Bold };
    private readonly TextBlock countText = new() { Foreground = new SolidColorBrush(Color.Parse("#FF34D399")), FontWeight = FontWeight.SemiBold };
    private readonly TextBlock packPathSummary = new() { Foreground = UiHelpers.TextMuted, FontSize = 11, TextWrapping = TextWrapping.Wrap };
    private readonly StackPanel rowsHost = new() { Spacing = 6 };
    private readonly TextBlock noThemesNotice = new()
    {
        Text = "No active theme or pack is currently open. You can import themes above, or uncheck theme export to prepare a NEMESIS-only USB installer stick below.",
        Foreground = UiHelpers.TextMuted, TextWrapping = TextWrapping.Wrap, TextAlignment = TextAlignment.Center, Margin = new Thickness(20)
    };
    private readonly CheckBox pruneCheck = new() { IsChecked = true, Content = "Clean destination packs folder (remove unchecked themes from target folder / USB)" };
    private readonly CheckBox includeInstallerCheck = new() { Content = "3. INCLUDE GEN5W LAUNCHER NEMESIS INSTALLER ON USB ROOT", FontWeight = FontWeight.Bold };
    private readonly TextBlock installerSourceText = new() { FontSize = 11.5 };
    private readonly Button resetInstallerBtn;
    private readonly Button savePackFolderBtn;
    private readonly Button exportUsbBtn;
    private readonly Button selectAllBtn;
    private readonly Button clearAllBtn;

    public bool PackWorkspaceChanged { get; private set; }
    public string? ResultMessage { get; private set; }
    public bool Accepted { get; private set; }

    public ExportUsbDialog(PackWorkspaceService workspace, ThemePackModel? activePack)
    {
        this.workspace = workspace;
        this.activePack = activePack;
        Title = "Export to USB & Pack Manager";
        Width = 720;
        Height = 680;
        MinWidth = 600;
        MinHeight = 540;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;

        bool hasThemes = workspace.HasActiveTheme && activePack != null;
        includeThemesCheck.IsChecked = hasThemes;
        includeInstallerCheck.IsChecked = !hasThemes;

        var refreshUsbBtn = UiHelpers.StyledButton("\u21BB Refresh USB Drives");
        refreshUsbBtn.Click += (_, _) => RefreshUsbDrives();
        usbCombo.SelectionChanged += (_, _) => UpdateActionButtonsState();

        var importFolderBtn = UiHelpers.StyledButton("+ Import Theme Folder...", "#FF0F766E", "#FF14B8A6");
        importFolderBtn.Click += async (_, _) => await OnImportFolderAsync();
        var importZipBtn = UiHelpers.StyledButton("+ Import Theme .zip...", "#FF1D4ED8", "#FF3B82F6");
        importZipBtn.Click += async (_, _) => await OnImportZipAsync();
        selectAllBtn = UiHelpers.StyledButton("Select All");
        selectAllBtn.Click += (_, _) => { foreach (var r in rows) r.IsChecked = true; RenderRows(); UpdateActionButtonsState(); };
        clearAllBtn = UiHelpers.StyledButton("Clear");
        clearAllBtn.Click += (_, _) => { foreach (var r in rows) r.IsChecked = false; RenderRows(); UpdateActionButtonsState(); };

        includeThemesCheck.IsCheckedChanged += (_, _) => UpdateActionButtonsState();
        includeInstallerCheck.IsCheckedChanged += (_, _) => UpdateActionButtonsState();

        var browseInstBtn = UiHelpers.StyledButton("Browse .zip...");
        browseInstBtn.Click += async (_, _) => await OnBrowseInstallerAsync();
        resetInstallerBtn = UiHelpers.StyledButton("Default");
        resetInstallerBtn.IsVisible = false;
        resetInstallerBtn.Click += (_, _) => { LoadDefaultInstaller(); UpdateActionButtonsState(); };

        var closeBtn = UiHelpers.StyledButton("Close");
        closeBtn.Click += (_, _) => Close();
        savePackFolderBtn = UiHelpers.StyledButton("Save Pack to Folder...");
        savePackFolderBtn.Click += async (_, _) => await OnSavePackFolderAsync();
        exportUsbBtn = UiHelpers.StyledButton("Export to USB", "#FF065F46", "#FF10B981");
        exportUsbBtn.Click += async (_, _) => await OnExportUsbAsync();

        var usbRow = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto") };
        usbRow.Children.Add(usbCombo);
        Grid.SetColumn(refreshUsbBtn, 1);
        usbRow.Children.Add(refreshUsbBtn);

        var usbCard = MakeCard(new StackPanel
        {
            Spacing = 6,
            Children =
            {
                new TextBlock { Text = "1. DESTINATION USB DRIVE", FontWeight = FontWeight.Bold, FontSize = 11.5, Foreground = new SolidColorBrush(Color.Parse("#FF7DD3FC")) },
                usbRow,
                usbStatusText
            }
        });

        var themesHeader = new DockPanel();
        DockPanel.SetDock(countText, Dock.Right);
        themesHeader.Children.Add(countText);
        themesHeader.Children.Add(includeThemesCheck);

        var listGrid = new Grid { Children = { new ScrollViewer { Content = rowsHost }, noThemesNotice } };
        var listBoxBorder = new Border
        {
            Background = new SolidColorBrush(Color.Parse("#FF0B121E")),
            BorderBrush = UiHelpers.BorderSubtle,
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(6),
            Padding = new Thickness(6),
            Child = listGrid
        };

        var themesGrid = new Grid { RowDefinitions = new RowDefinitions("Auto,Auto,*,Auto") };
        themesGrid.Children.Add(themesHeader);
        var btnBar = new StackPanel
        {
            Spacing = 6,
            Margin = new Thickness(0, 4, 0, 8),
            Children =
            {
                packPathSummary,
                new WrapPanel { Children = { importFolderBtn, importZipBtn, selectAllBtn, clearAllBtn } }
            }
        };
        Grid.SetRow(btnBar, 1);
        themesGrid.Children.Add(btnBar);
        Grid.SetRow(listBoxBorder, 2);
        themesGrid.Children.Add(listBoxBorder);
        Grid.SetRow(pruneCheck, 3);
        pruneCheck.Margin = new Thickness(0, 8, 0, 0);
        themesGrid.Children.Add(pruneCheck);

        var instRow = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto,Auto") };
        instRow.Children.Add(installerSourceText);
        Grid.SetColumn(browseInstBtn, 1);
        instRow.Children.Add(browseInstBtn);
        Grid.SetColumn(resetInstallerBtn, 2);
        instRow.Children.Add(resetInstallerBtn);

        var instCard = MakeCard(new StackPanel
        {
            Spacing = 6,
            Children =
            {
                includeInstallerCheck,
                new TextBlock { Text = "Copies NEMESIS.data, packages/gen5w.launcher.zip, and README.txt onto the root of the USB drive to install or update Gen5W Launcher standalone via NEMESIS (no HMG-API required).", Foreground = UiHelpers.TextMuted, FontSize = 11, TextWrapping = TextWrapping.Wrap },
                instRow
            }
        });

        var footer = new DockPanel();
        DockPanel.SetDock(closeBtn, Dock.Left);
        footer.Children.Add(closeBtn);
        footer.Children.Add(new StackPanel
        {
            Orientation = Orientation.Horizontal,
            HorizontalAlignment = HorizontalAlignment.Right,
            Spacing = 8,
            Children = { savePackFolderBtn, exportUsbBtn }
        });

        var mainGrid = new Grid
        {
            Margin = new Thickness(16),
            RowDefinitions = new RowDefinitions("Auto,Auto,*,Auto,Auto")
        };
        mainGrid.Children.Add(new StackPanel
        {
            Margin = new Thickness(0, 0, 0, 10),
            Children =
            {
                new TextBlock { Text = "EXPORT TO USB & PACK MANAGER", FontSize = 15, FontWeight = FontWeight.Bold, Foreground = UiHelpers.AccentBrush },
                new TextBlock { Text = "Select a removable USB drive, choose themes from your pack, and optionally include the NEMESIS launcher installer.", Foreground = UiHelpers.TextMuted, FontSize = 11.5, TextWrapping = TextWrapping.Wrap }
            }
        });
        Grid.SetRow(usbCard, 1); mainGrid.Children.Add(usbCard);
        var themesCard = MakeCard(themesGrid);
        Grid.SetRow(themesCard, 2); mainGrid.Children.Add(themesCard);
        Grid.SetRow(instCard, 3); mainGrid.Children.Add(instCard);
        Grid.SetRow(footer, 4); mainGrid.Children.Add(footer);

        Content = mainGrid;

        ReloadRows();
        LoadDefaultInstaller();
        RefreshUsbDrives();
        UpdateActionButtonsState();
    }

    private static Border MakeCard(Control child) => new()
    {
        Background = UiHelpers.CardBg,
        BorderBrush = UiHelpers.BorderSubtle,
        BorderThickness = new Thickness(1),
        CornerRadius = new CornerRadius(8),
        Padding = new Thickness(12),
        Margin = new Thickness(0, 0, 0, 10),
        Child = child
    };

    private void LoadDefaultInstaller()
    {
        activeInstaller = NemesisInstallerService.ResolveDefaultInstaller();
        resetInstallerBtn.IsVisible = false;
        UpdateInstallerLabel();
    }

    private void UpdateInstallerLabel()
    {
        if (activeInstaller == null)
        {
            installerSourceText.Text = "No NEMESIS installer archive found \u2014 click Browse .zip... to select a gen5w-launcher-*-nemesis.zip.";
            installerSourceText.Foreground = Brushes.Orange;
        }
        else
        {
            installerSourceText.Text = $"Ready: v{activeInstaller.Version}  ({activeInstaller.DisplaySource})";
            installerSourceText.Foreground = new SolidColorBrush(Color.Parse("#FFA7F3D0"));
        }
    }

    private void RefreshUsbDrives()
    {
        string? prevRoot = (usbCombo.SelectedItem as ComboBoxItem)?.Tag is PackWorkspaceService.UsbVolumeEntry prevD ? prevD.RootPath : null;
        var drives = PackWorkspaceService.DetectUsbVolumes();
        usbCombo.Items.Clear();

        foreach (var d in drives)
        {
            string label = string.IsNullOrWhiteSpace(d.VolumeLabel) ? "" : $" ({d.VolumeLabel})";
            double freeGb = d.FreeBytes / (1024.0 * 1024.0 * 1024.0);
            usbCombo.Items.Add(new ComboBoxItem { Content = $"{d.RootPath}{label} \u2014 {freeGb:0.0} GB free", Tag = d });
        }

        if (usbCombo.Items.Count > 0)
        {
            int idx = 0;
            if (!string.IsNullOrEmpty(prevRoot))
            {
                for (int i = 0; i < usbCombo.Items.Count; i++)
                {
                    if (usbCombo.Items[i] is ComboBoxItem ci && ci.Tag is PackWorkspaceService.UsbVolumeEntry di
                        && string.Equals(di.RootPath, prevRoot, StringComparison.OrdinalIgnoreCase))
                    {
                        idx = i;
                        break;
                    }
                }
            }
            usbCombo.SelectedIndex = idx;
            var sel = (PackWorkspaceService.UsbVolumeEntry)((ComboBoxItem)usbCombo.SelectedItem!).Tag!;
            usbStatusText.Text = $"Target USB ready: {sel.RootPath}";
            usbStatusText.Foreground = new SolidColorBrush(Color.Parse("#FF34D399"));
        }
        else
        {
            usbCombo.Items.Add(new ComboBoxItem { Content = "No removable USB drive detected" });
            usbCombo.SelectedIndex = 0;
            usbStatusText.Text = "Plug in a FAT32/exFAT USB drive and click Refresh USB Drives.";
            usbStatusText.Foreground = new SolidColorBrush(Color.Parse("#FFFBBF24"));
        }
        UpdateActionButtonsState();
    }

    private void ReloadRows()
    {
        rows.Clear();
        packPathSummary.Text = workspace.HasActivePack
            ? $"Active Pack Folder: {workspace.ActivePackDir}"
            : (workspace.HasActiveTheme ? $"Active Theme Folder: {workspace.WorkspaceDir}" : "No active theme/pack open.");

        var entries = workspace.HasActiveTheme ? workspace.ListActivePackThemes() : new List<ThemeLibraryEntry>();
        foreach (var e in entries)
        {
            bool canDel = !workspace.IsSingleThemeMode && entries.Count > 1;
            rows.Add(new PackThemeRowItem(e, initialChecked: true, canDelete: canDel));
        }

        bool hasAny = rows.Count > 0;
        noThemesNotice.IsVisible = !hasAny;
        includeThemesCheck.IsEnabled = hasAny;
        if (!hasAny) includeThemesCheck.IsChecked = false;
        selectAllBtn.IsEnabled = hasAny;
        clearAllBtn.IsEnabled = hasAny;
        RenderRows();
        UpdateActionButtonsState();
    }

    private void RenderRows()
    {
        rowsHost.Children.Clear();
        foreach (var item in rows)
        {
            var cb = new CheckBox { IsChecked = item.IsChecked, Content = $"{item.Title}  ({item.Subtitle})", Foreground = UiHelpers.TextPrimary };
            cb.IsCheckedChanged += (_, _) => { item.IsChecked = cb.IsChecked == true; UpdateActionButtonsState(); };
            var dock = new DockPanel();
            if (item.CanDelete)
            {
                var rem = UiHelpers.StyledButton("Remove", "#FF5F1D1D", "#FFEF4444");
                rem.Click += async (_, _) =>
                {
                    if (await UiHelpers.ConfirmAsync(this, $"Delete theme '{item.Title}' ({item.Entry.Id})?", "Remove Theme"))
                    {
                        if (workspace.DeleteThemeFromActivePack(item.Entry))
                        {
                            PackWorkspaceChanged = true;
                            ReloadRows();
                        }
                    }
                };
                DockPanel.SetDock(rem, Dock.Right);
                dock.Children.Add(rem);
            }
            dock.Children.Add(cb);
            rowsHost.Children.Add(new Border
            {
                Background = new SolidColorBrush(Color.Parse("#FF131E30")),
                BorderBrush = UiHelpers.BorderSubtle,
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(6),
                Padding = new Thickness(10, 6),
                Child = dock
            });
        }
    }

    private void UpdateActionButtonsState()
    {
        int n = rows.Count(r => r.IsChecked);
        countText.Text = $"{n} theme(s) selected";
        savePackFolderBtn.IsEnabled = activePack != null && n > 0;
        var drive = (usbCombo.SelectedItem as ComboBoxItem)?.Tag as PackWorkspaceService.UsbVolumeEntry;
        bool wantThemes = includeThemesCheck.IsChecked == true && n > 0 && activePack != null;
        bool wantInst = includeInstallerCheck.IsChecked == true && activeInstaller != null;
        pruneCheck.IsEnabled = includeThemesCheck.IsChecked == true && rows.Count > 0;
        exportUsbBtn.Content = drive != null ? $"Export to USB ({drive.VolumeLabel})" : "Export to USB";
        exportUsbBtn.IsEnabled = drive != null && (wantThemes || wantInst);
    }

    public (int ExportedThemes, string? InstallerVersion, List<string> InstallerFiles) ExportToDirectory(
        string targetRootDir, bool includeThemes, bool includeInstaller)
    {
        int themeCount = 0;
        string? installedVer = null;
        var installerFiles = new List<string>();

        if (includeThemes)
        {
            if (activePack == null) throw new InvalidOperationException("No active theme pack is loaded.");
            var chosen = rows.Where(r => r.IsChecked).Select(r => r.Entry).ToList();
            if (chosen.Count == 0) throw new InvalidOperationException("Select at least one theme to export.");
            string packsRoot = Path.Combine(targetRootDir, "Gen5WLauncher", "packs");
            themeCount = workspace.ExportSelectedThemesToDirectory(activePack, chosen, packsRoot, pruneCheck.IsChecked == true);
        }
        if (includeInstaller)
        {
            if (activeInstaller == null) throw new InvalidOperationException("No valid NEMESIS installer ZIP is selected.");
            var (ver, files) = NemesisInstallerService.ExtractInstallerToUsbRoot(activeInstaller, targetRootDir);
            installedVer = ver;
            installerFiles.AddRange(files);
        }
        return (themeCount, installedVer, installerFiles);
    }

    private async System.Threading.Tasks.Task OnImportFolderAsync()
    {
        string? dir = await UiHelpers.PickFolderAsync(this, "Select an Existing Theme Folder (contains layout.json)");
        if (string.IsNullOrWhiteSpace(dir)) return;
        if (!File.Exists(Path.Combine(dir, "layout.json"))) { await UiHelpers.ShowMessageAsync(this, "Selected folder does not contain layout.json.", "Import Theme"); return; }
        if (!workspace.HasActiveTheme) { await UiHelpers.ShowMessageAsync(this, "Open or create a theme/pack first.", "No Active Pack"); return; }
        try
        {
            if (activePack != null) workspace.SaveCurrentTheme(activePack);
            var added = workspace.StageThemeFolderIntoCurrentPack(dir);
            PackWorkspaceChanged = true;
            ReloadRows();
            includeThemesCheck.IsChecked = true;
            ResultMessage = $"Added theme '{added.Name}' into current pack";
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Import Theme Error"); }
    }

    private async System.Threading.Tasks.Task OnImportZipAsync()
    {
        string? file = await UiHelpers.PickOpenFileAsync(this, "Select a Verified Single-Theme Package (.zip)", "Gen5W Theme Package", "*.zip");
        if (string.IsNullOrWhiteSpace(file)) return;
        if (!workspace.HasActiveTheme) { await UiHelpers.ShowMessageAsync(this, "Open or create a theme/pack first.", "No Active Pack"); return; }
        try
        {
            if (activePack != null) workspace.SaveCurrentTheme(activePack);
            var added = workspace.StageSingleThemeZipIntoCurrentPack(File.ReadAllBytes(file));
            PackWorkspaceChanged = true;
            ReloadRows();
            includeThemesCheck.IsChecked = true;
            ResultMessage = $"Verified & added theme '{added.Name}' from .zip";
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, "Blocked or invalid theme .zip:\n\n" + ex.Message, "Import .zip Error"); }
    }

    private async System.Threading.Tasks.Task OnBrowseInstallerAsync()
    {
        string? file = await UiHelpers.PickOpenFileAsync(this, "Select Gen5W Launcher NEMESIS USB Installer (.zip)", "NEMESIS USB Installer", "*.zip");
        if (string.IsNullOrWhiteSpace(file)) return;
        try
        {
            activeInstaller = NemesisInstallerService.LoadCustomInstaller(file);
            resetInstallerBtn.IsVisible = true;
            includeInstallerCheck.IsChecked = true;
            UpdateInstallerLabel();
            UpdateActionButtonsState();
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Invalid NEMESIS Installer"); }
    }

    private async System.Threading.Tasks.Task OnSavePackFolderAsync()
    {
        if (activePack == null) return;
        var chosen = rows.Where(r => r.IsChecked).Select(r => r.Entry).ToList();
        if (chosen.Count == 0) return;
        string? folder = await UiHelpers.PickFolderAsync(this, "Select Destination Folder for Multi-Theme Pack");
        if (string.IsNullOrWhiteSpace(folder)) return;
        try
        {
            string leaf = Path.GetFileName(folder.TrimEnd('\\', '/'));
            string packsTarget = string.Equals(leaf, "packs", StringComparison.OrdinalIgnoreCase) ? folder : Path.Combine(folder, "packs");
            int n = workspace.ExportSelectedThemesToDirectory(activePack, chosen, packsTarget, pruneCheck.IsChecked == true);
            ResultMessage = $"Saved {n} theme(s) into pack -> {folder}";
            await UiHelpers.ShowMessageAsync(this, $"Saved {n} theme(s) cleanly into:\n{packsTarget}", "Pack Saved");
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "Save Pack Error"); }
    }

    private async System.Threading.Tasks.Task OnExportUsbAsync()
    {
        if (usbCombo.SelectedItem is not ComboBoxItem ci || ci.Tag is not PackWorkspaceService.UsbVolumeEntry drive)
        {
            RefreshUsbDrives();
            await UiHelpers.ShowMessageAsync(this, "Plug in a USB drive first, then click Refresh USB Drives.", "No USB Drive");
            return;
        }
        bool wantThemes = includeThemesCheck.IsChecked == true;
        bool wantInst = includeInstallerCheck.IsChecked == true;
        if (!wantThemes && !wantInst) return;

        if (wantInst && NemesisInstallerService.HasUnrelatedNemesisInstallOnUsb(drive.RootPath, out string existingData))
        {
            if (!await UiHelpers.ConfirmAsync(this, $"Another NEMESIS.data file was found:\n\n{existingData}\n\nReplace it?", "Replace NEMESIS.data?"))
                return;
        }
        try
        {
            var (themeCount, ver, instFiles) = ExportToDirectory(drive.RootPath, wantThemes, wantInst);
            ResultMessage = $"USB ({drive.VolumeLabel}) updated" + (themeCount > 0 ? $": {themeCount} theme(s)" : "") + (ver != null ? $" + NEMESIS v{ver}" : "");
            await UiHelpers.ShowMessageAsync(this, $"USB Ready at {drive.RootPath}\nThemes: {themeCount}\nInstaller: {(ver ?? "None")}", "USB Ready");
            Accepted = true;
            Close();
        }
        catch (Exception ex) { await UiHelpers.ShowMessageAsync(this, ex.Message, "USB Export Error"); }
    }
}
