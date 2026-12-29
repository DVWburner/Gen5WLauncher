using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Text.Json;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Shapes;
using Avalonia.Input;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Threading;
using Gen5WStudio.Models;
using Gen5WStudio.Services;
using SkiaSharp;

namespace Gen5WStudio.Controls;

public sealed class TelemetrySimState
{
    public double HvSoc { get; set; } = 78;
    public double Aux12vSoc { get; set; } = 92;
    public double OutsideTempF { get; set; } = 68;
    public double HvPackTempC { get; set; } = 22;
    public int HvHealth { get; set; } = 98;
    public bool Charging { get; set; } = false;
    public bool Ready { get; set; } = true;
    public bool UtilityMode { get; set; } = false;
    public bool InPark { get; set; } = true;
    public bool ParkingBrake { get; set; } = true;
    public int SpeedKmh { get; set; } = 0;
    public int OdometerKm { get; set; } = 18420;
    public double SteeringAngleDeg { get; set; } = 0;
    public double AccelPedal { get; set; } = 0;
    public double BrakePressure { get; set; } = 0;
    public int DriverSeatHeat { get; set; } = 0;
    public int PassengerSeatHeat { get; set; } = 0;
    public int RearLeftSeatHeat { get; set; } = 0;
    public int RearRightSeatHeat { get; set; } = 0;
    public int DriverSeatVent { get; set; } = 0;
    public int PassengerSeatVent { get; set; } = 0;
    public bool WheelHeat { get; set; } = false;
    public bool Defogger { get; set; } = false;
    public bool ConditioningActive { get; set; } = false;
    public string ConditioningState { get; set; } = "off";
    public bool DrivingRestricted { get; set; } = false;
    public int Battery12vSaver { get; set; } = 1;
    public double HvRangeKm { get; set; } = 395;
    public int ChargingRemainMin { get; set; } = 0;
    public bool ClimateOn { get; set; } = true;
    public bool ClimateAuto { get; set; } = true;
    public bool ClimateAc { get; set; } = true;
    public bool ClimateHeat { get; set; } = false;
    public bool ClimateRecirc { get; set; } = false;
    public bool ClimateSync { get; set; } = true;
    public bool ClimateDriverOnly { get; set; } = false;
    public bool ClimateFrontDefrost { get; set; } = false;
    public bool ClimateRearOn { get; set; } = false;
    public bool ClimateSmartVent { get; set; } = true;
    public bool ClimateAutoDefog { get; set; } = true;
    public bool ClimateAfterBlow { get; set; } = true;
    public double ClimateDriverTempF { get; set; } = 72;
    public double ClimatePassTempF { get; set; } = 72;
    public int ClimateFanSpeed { get; set; } = 3;
    public int ClimateVentMode { get; set; } = 1;
    public int AudioVolume { get; set; } = 16;
    public bool AudioMuted { get; set; } = false;
    public bool DoorsLocked { get; set; } = true;
    public bool AnyDoorOpen { get; set; } = false;
    public bool TrunkOpen { get; set; } = false;
    public bool HoodOpen { get; set; } = false;
    public bool SunroofOpen { get; set; } = false;
    public bool MediaPlaying { get; set; } = true;
    public string MediaTitle { get; set; } = "Midnight City";
    public string MediaArtist { get; set; } = "M83";
    public string MediaAlbum { get; set; } = "Hurry Up, We're Dreaming";
    public string MediaSource { get; set; } = "CarPlay";
    public double MediaProgress { get; set; } = 62;
    public string MediaElapsed { get; set; } = "2:31";
    public string MediaDuration { get; set; } = "4:03";
    public double HevAverageMpg { get; set; } = 42.6;
    public double HevSecondaryMpg { get; set; } = 48.2;
    public string HevSecondaryLabel { get; set; } = "Drive Avg";
    public double EngineOilTempC { get; set; } = 85;
    public double EngineCoolantTempC { get; set; } = 90;
    public string EngineDriveMode { get; set; } = "N";
    public bool EngineRunning { get; set; } = true;
    public bool EngineMil { get; set; } = false;
    public int EngineOilStatus { get; set; } = 0;
    public double FuelLevelPct { get; set; } = 68;
    public double FuelRangeKm { get; set; } = 386;
    public double FuelAvgEconomyMpg { get; set; } = 26.4;
    public bool FuelLowWarn { get; set; } = false;
    public bool DayMode { get; set; } = false;
    public string MapSource { get; set; } = "phone";
}

/// <summary>
/// Scaled 1920x720 WYSIWYG Avalonia canvas matching KitKat LayoutEngine.java math 1:1.
/// </summary>
public sealed class StudioCanvasControl : Border
{
    private readonly Grid stageHost = new() { Width = 1920, Height = 720, ClipToBounds = true, Background = Brushes.Black };
    private readonly Grid launcherWindowHost = new() { Width = 1920, Height = 720, ClipToBounds = true, VerticalAlignment = VerticalAlignment.Bottom };
    private readonly Image backdropImage = new() { Stretch = Stretch.UniformToFill };
    private readonly Canvas proceduralCanvas = new() { IsHitTestVisible = false };
    private readonly Border backdropDimOverlay = new() { IsHitTestVisible = false };
    private readonly Canvas layoutLayer = new();
    private readonly Border oemSystemBarMock = BuildOemSystemBarMock();
    private readonly Canvas selectionOverlay = new() { IsHitTestVisible = true };

    private ThemePackModel? pack;
    private PackWorkspaceService? workspace;
    private TelemetrySimState sim = new();
    private LayoutNodeModel? selectedNode;
    private readonly Dictionary<string, int> pagerActiveIndex = new();
    private readonly Dictionary<LayoutNodeModel, Rect> nodeRects = new();
    private readonly Dictionary<LayoutNodeModel, Rect> panelInnerRects = new();
    private readonly Dictionary<LayoutNodeModel, LayoutNodeModel?> parentMap = new();
    private readonly HashSet<LayoutNodeModel> hiddenByRuleNodes = new();

    private double scaleX = 1.0;
    private double scaleY = 1.0;
    private double scaleMin = 1.0;
    private double windowTopOffset = 0.0;

    private readonly DispatcherTimer animTimer = new() { Interval = TimeSpan.FromMilliseconds(45) };
    private double animPhase = 0;
    private List<Bitmap> backdropFrames = new();
    private int backdropFrameIdx = 0;
    private string loadedFramesDir = "";
    private double backdropFps = 16;
    private DateTime lastFrameSwap = DateTime.UtcNow;

    private const double DragStartDeadzonePx = 3.0;
    private LayoutNodeModel? dragNode;
    private LayoutNodeModel? dragParent;
    private int dragMode = 0;
    private bool dragThresholdMet = false;
    private Point dragStartCanvas;
    private Rect dragStartLocalRefRect;
    private Size dragParentInnerRefSize;

    public event Action<LayoutNodeModel?>? NodeSelected;
    public event Action? PackMutated;

    public StudioCanvasControl()
    {
        Focusable = true;
        Background = new SolidColorBrush(Color.FromRgb(4, 7, 13));
        BorderBrush = new SolidColorBrush(Color.FromRgb(38, 59, 89));
        BorderThickness = new Thickness(1);
        CornerRadius = new CornerRadius(10);
        Padding = new Thickness(8);

        launcherWindowHost.Children.Add(backdropImage);
        launcherWindowHost.Children.Add(proceduralCanvas);
        launcherWindowHost.Children.Add(backdropDimOverlay);
        launcherWindowHost.Children.Add(layoutLayer);

        stageHost.Children.Add(launcherWindowHost);
        stageHost.Children.Add(oemSystemBarMock);
        stageHost.Children.Add(selectionOverlay);

        Child = new Viewbox
        {
            Stretch = Stretch.Uniform,
            Child = stageHost
        };

        animTimer.Tick += (_, _) => TickAnimation();
        AttachedToVisualTree += (_, _) => animTimer.Start();
        DetachedFromVisualTree += (_, _) => animTimer.Stop();

        layoutLayer.PointerPressed += OnLayoutPointerPressed;
        stageHost.PointerPressed += (_, _) => { if (!IsFocused) Focus(); };
        stageHost.PointerMoved += OnStagePointerMoved;
        stageHost.PointerReleased += OnStagePointerReleased;
    }

    private static Border BuildOemSystemBarMock()
    {
        var bar = new Border
        {
            Height = 90,
            Width = 1920,
            VerticalAlignment = VerticalAlignment.Top,
            Background = new SolidColorBrush(Color.FromRgb(5, 7, 11)),
            BorderBrush = new SolidColorBrush(Color.FromArgb(40, 255, 255, 255)),
            BorderThickness = new Thickness(0, 0, 0, 1),
            IsHitTestVisible = false
        };
        var grid = new Grid { Margin = new Thickness(48, 0, 36, 0) };
        grid.Children.Add(new TextBlock
        {
            Text = "<          \u2302          \u2261",
            Foreground = new SolidColorBrush(Color.FromRgb(220, 228, 240)),
            FontSize = 30,
            FontWeight = FontWeight.Light,
            VerticalAlignment = VerticalAlignment.Center,
            HorizontalAlignment = HorizontalAlignment.Left
        });
        grid.Children.Add(new TextBlock
        {
            Text = "3:51 PM     Tue, Nov. 17",
            Foreground = Brushes.White,
            FontSize = 30,
            FontWeight = FontWeight.SemiBold,
            VerticalAlignment = VerticalAlignment.Center,
            HorizontalAlignment = HorizontalAlignment.Center,
            Margin = new Thickness(260, 0, 0, 0)
        });
        grid.Children.Add(new TextBlock
        {
            Text = "OEM BAR (90px)   \u2022   BT \u2582\u2584\u2586",
            Foreground = new SolidColorBrush(Color.FromRgb(148, 163, 184)),
            FontSize = 18,
            VerticalAlignment = VerticalAlignment.Center,
            HorizontalAlignment = HorizontalAlignment.Right
        });
        bar.Child = grid;
        return bar;
    }

    public void Bind(ThemePackModel? pack, PackWorkspaceService? workspace, TelemetrySimState sim, LayoutNodeModel? selected)
    {
        this.pack = pack;
        this.workspace = workspace;
        this.sim = sim;
        this.selectedNode = selected;
        UpdateActivePagerIndicesForNode(selected);
        RebuildScene();
    }

    public void SetSelected(LayoutNodeModel? node)
    {
        bool hadHidden = hiddenByRuleNodes.Count > 0 || !string.IsNullOrWhiteSpace(selectedNode?.VisibleWhen) || !string.IsNullOrWhiteSpace(node?.VisibleWhen);
        selectedNode = node;
        if (UpdateActivePagerIndicesForNode(node) || hadHidden) RebuildScene();
        else DrawSelectionAdorner();
    }

    public bool EvaluateNodeVisibility(LayoutNodeModel? node)
    {
        if (node == null || string.IsNullOrWhiteSpace(node.VisibleWhen)) return true;
        return VisibilityRuleEvaluator.Evaluate(node.VisibleWhen, ResolveEvalTelemetry);
    }

    public bool IsNodeHiddenByRule(LayoutNodeModel? node)
        => node != null && hiddenByRuleNodes.Contains(node);

    private static bool IsCollapseHideMode(LayoutNodeModel node)
        => string.Equals(node.HideMode?.Trim(), "collapse", StringComparison.OrdinalIgnoreCase);

    private bool IsSelectedOrContainsSelected(LayoutNodeModel node)
    {
        if (selectedNode == null) return false;
        if (ReferenceEquals(node, selectedNode)) return true;
        return IsDescendantNode(node, selectedNode);
    }

    private static bool IsDescendantNode(LayoutNodeModel root, LayoutNodeModel target)
    {
        if (root.Children == null) return false;
        for (int i = 0; i < root.Children.Count; i++)
        {
            var ch = root.Children[i];
            if (ReferenceEquals(ch, target) || IsDescendantNode(ch, target)) return true;
        }
        return false;
    }

    private TelemetryEvalValue ResolveEvalTelemetry(string key)
    {
        if (string.IsNullOrWhiteSpace(key)) return TelemetryEvalValue.Missing;
        string raw = key.Trim();
        double num = ParseSimNumeric(raw, null, out bool validNum);
        if (validNum)
        {
            string disp = ResolveSimValue(raw, null);
            return new TelemetryEvalValue(num.ToString(CultureInfo.InvariantCulture), disp, num, true);
        }

        string canon = CanonicalSensorKey(raw);
        switch (canon)
        {
            case "media.title":
            case "media.artist":
            case "media.album":
            case "media.source":
            case "media.state":
            case "media.elapsed":
            case "media.duration":
            case "conditioning.state":
            case "profile.name":
            case "hev.secondary_label":
            case "map.source":
                string s = ResolveSimValue(raw, null);
                return new TelemetryEvalValue(s, s, null, true);
            default:
                return TelemetryEvalValue.Missing;
        }
    }

    private string EffectiveSimMapSource => (sim.MapSource ?? "none").Trim().ToLowerInvariant() switch
    {
        "phone" => "phone",
        "car" => "car",
        _ => "none"
    };

    private bool IsSimMapActive => EffectiveSimMapSource is "phone" or "car";

    private BackgroundSpecModel? GetEffectiveBackground() => pack?.Background?.ResolveForMode(sim.DayMode);

    private WidgetStyleModel? GetEffectiveStyle(LayoutNodeModel node)
    {
        if (!sim.DayMode || node.Day?.Style == null || node.Day.Style.IsEmpty)
            return node.Style;
        return (node.Style ?? new WidgetStyleModel()).MergeDayOverlay(node.Day.Style);
    }

    private string? GetEffectiveBitmapAsset(LayoutNodeModel node) =>
        (sim.DayMode && !string.IsNullOrWhiteSpace(node.Day?.BitmapAsset))
            ? node.Day!.BitmapAsset
            : node.BitmapAsset;

    private string? GetEffectiveIcon(LayoutNodeModel node) =>
        (sim.DayMode && !string.IsNullOrWhiteSpace(node.Day?.Icon))
            ? node.Day!.Icon
            : node.Icon;

    private string? ResolveActiveLiveMapSource(LayoutNodeModel node)
    {
        string nodeSrc = (node.MapSource ?? "auto").Trim().ToLowerInvariant();
        string simSrc = EffectiveSimMapSource;
        return nodeSrc switch
        {
            "car" => simSrc == "car" ? "car" : null,
            "phone" => simSrc == "phone" ? "phone" : null,
            _ => (simSrc is "phone" or "car") ? simSrc : null
        };
    }

    private static byte ClampByte(double v) => (byte)Math.Clamp(Math.Round(v), 0, 255);

    private static Color ApplyColorMatrix(Color c, double[]? m)
    {
        if (m == null || m.Length < 20) return c;
        double r = m[0] * c.R + m[1] * c.G + m[2] * c.B + m[3] * c.A + m[4];
        double g = m[5] * c.R + m[6] * c.G + m[7] * c.B + m[8] * c.A + m[9];
        double b = m[10] * c.R + m[11] * c.G + m[12] * c.B + m[13] * c.A + m[14];
        double a = m[15] * c.R + m[16] * c.G + m[17] * c.B + m[18] * c.A + m[19];
        return Color.FromArgb(ClampByte(a), ClampByte(r), ClampByte(g), ClampByte(b));
    }

    private bool UpdateActivePagerIndicesForNode(LayoutNodeModel? target)
    {
        if (pack?.Root == null || target == null) return false;
        var path = new List<LayoutNodeModel>();
        if (!FindNodePath(pack.Root, target, path)) return false;

        bool changed = false;
        for (int i = 0; i < path.Count - 1; i++)
        {
            var parent = path[i];
            if (parent.IsPanel && string.Equals(parent.Layout, "pager", StringComparison.OrdinalIgnoreCase) && parent.Children != null)
            {
                int pageIdx = parent.Children.IndexOf(path[i + 1]);
                if (pageIdx >= 0 && GetPagerPageIndex(parent.Id) != pageIdx)
                {
                    pagerActiveIndex[parent.Id] = pageIdx;
                    changed = true;
                }
            }
        }
        return changed;
    }

    private static bool FindNodePath(LayoutNodeModel current, LayoutNodeModel target, List<LayoutNodeModel> path)
    {
        path.Add(current);
        if (ReferenceEquals(current, target)) return true;
        if (current.Children != null)
        {
            foreach (var child in current.Children)
                if (FindNodePath(child, target, path)) return true;
        }
        path.RemoveAt(path.Count - 1);
        return false;
    }

    public bool TryGetNodeRefRect(LayoutNodeModel? node, out Rect refRect)
    {
        if (node != null && nodeRects.TryGetValue(node, out Rect r))
        {
            double sx = scaleX > 0.01 ? scaleX : 1.0;
            double sy = scaleY > 0.01 ? scaleY : 1.0;
            refRect = new Rect(r.X / sx, r.Y / sy, r.Width / sx, r.Height / sy);
            return true;
        }
        refRect = default;
        return false;
    }

    public bool TryGetPanelInnerRefRect(LayoutNodeModel? panel, out Rect innerRefRect)
    {
        if (panel != null && panelInnerRects.TryGetValue(panel, out Rect inner))
        {
            double sx = scaleX > 0.01 ? scaleX : 1.0;
            double sy = scaleY > 0.01 ? scaleY : 1.0;
            innerRefRect = new Rect(inner.X / sx, inner.Y / sy, inner.Width / sx, inner.Height / sy);
            return true;
        }
        innerRefRect = default;
        return false;
    }

    public bool TryGetNodeLocalRefRect(LayoutNodeModel? node, out Rect localRefRect)
    {
        if (node != null && nodeRects.TryGetValue(node, out Rect r))
        {
            double sx = scaleX > 0.01 ? scaleX : 1.0;
            double sy = scaleY > 0.01 ? scaleY : 1.0;
            double parentInnerX = 0, parentInnerY = 0;
            if (parentMap.TryGetValue(node, out var par) && par != null && panelInnerRects.TryGetValue(par, out Rect pInner))
            {
                parentInnerX = pInner.X;
                parentInnerY = pInner.Y;
            }
            int[] m = NormalizeInsets(node.MarginPx);
            localRefRect = new Rect(
                (r.X - parentInnerX - Sx(m[0])) / sx,
                (r.Y - parentInnerY - Sy(m[1])) / sy,
                r.Width / sx,
                r.Height / sy);
            return true;
        }
        localRefRect = default;
        return false;
    }

    public int GetPagerPageIndex(string pagerId) => pagerActiveIndex.TryGetValue(pagerId, out int idx) ? idx : 0;

    public void SetPagerPageIndex(string pagerId, int idx)
    {
        pagerActiveIndex[pagerId] = Math.Max(0, idx);
        RebuildScene();
    }

    public string GetActivePageLabel()
    {
        var pager = FindFirstPager(pack?.Root);
        if (pager?.Children == null || pager.Children.Count == 0)
            return "Main";
        int idx = Math.Clamp(GetPagerPageIndex(pager.Id), 0, pager.Children.Count - 1);
        var page = pager.Children[idx];
        if (!string.IsNullOrWhiteSpace(page.PageTitle)) return page.PageTitle.Trim();
        if (!string.IsNullOrWhiteSpace(page.Title)) return page.Title.Trim();
        if (!string.IsNullOrWhiteSpace(page.Id)) return page.Id.Trim();
        return $"Page {idx + 1}";
    }

    public byte[] CaptureThumbnailPng(int targetWidth = 960, int targetHeight = 360)
    {
        int w = Math.Max(320, targetWidth);
        int h = Math.Max(120, targetHeight);
        bool prevVis = selectionOverlay.IsVisible;
        selectionOverlay.IsVisible = false;
        try
        {
            stageHost.Measure(new Size(1920, 720));
            stageHost.Arrange(new Rect(0, 0, 1920, 720));
            stageHost.UpdateLayout();

            using var fullBmp = new RenderTargetBitmap(new PixelSize(1920, 720), new Vector(96, 96));
            fullBmp.Render(stageHost);

            using var rawMs = new MemoryStream();
            fullBmp.Save(rawMs);
            if (w == 1920 && h == 720) return rawMs.ToArray();

            rawMs.Position = 0;
            using var skFull = SKBitmap.Decode(rawMs);
            using var skScaled = skFull.Resize(new SKImageInfo(w, h), SKFilterQuality.High);
            using var img = SKImage.FromBitmap(skScaled ?? skFull);
            using var data = img.Encode(SKEncodedImageFormat.Png, 100);
            return data.ToArray();
        }
        finally
        {
            selectionOverlay.IsVisible = prevVis;
        }
    }

    public void RebuildScene()
    {
        layoutLayer.Children.Clear();
        nodeRects.Clear();
        panelInnerRects.Clear();
        parentMap.Clear();
        hiddenByRuleNodes.Clear();
        selectionOverlay.Children.Clear();
        if (pack == null) return;

        bool showBar = pack.Tokens.ShowSystemBar;
        double usableH = showBar ? 630.0 : 720.0;
        windowTopOffset = showBar ? 90.0 : 0.0;

        scaleX = 1920.0 / Math.Max(320, pack.ReferenceWidth);
        scaleY = usableH / Math.Max(240, pack.ReferenceHeight);
        scaleMin = Math.Min(scaleX, scaleY);

        oemSystemBarMock.IsVisible = showBar;
        launcherWindowHost.Height = usableH;
        layoutLayer.Width = 1920.0;
        layoutLayer.Height = usableH;
        proceduralCanvas.Width = 1920.0;
        proceduralCanvas.Height = usableH;

        ConfigureBackdropAssets();
        DrawProceduralBackdrop(usableH);

        RenderNode(pack.Root, null, new Rect(0, 0, 1920.0, usableH));
        DrawSelectionAdorner();
    }

    private double Sx(double v) => Math.Round(v * scaleX);
    private double Sy(double v) => Math.Round(v * scaleY);
    private double Smin(double v) => Math.Round(v * scaleMin);

    private void ConfigureBackdropAssets()
    {
        if (pack == null || workspace == null) return;
        var bg = GetEffectiveBackground() ?? pack.Background;
        string bgType = (bg.Type ?? "animated_aurora").Trim().ToLowerInvariant();

        backdropImage.Source = null;
        backdropDimOverlay.IsVisible = false;

        if (bgType is "bitmap" or "image" && !string.IsNullOrWhiteSpace(bg.BitmapAsset))
        {
            string p = workspace.ResolveAssetFullPath(bg.BitmapAsset);
            if (File.Exists(p) && LoadFrozenBitmap(p) is Bitmap bgBmp)
            {
                backdropImage.Source = bgBmp;
                backdropDimOverlay.Background = new SolidColorBrush(ParseColor(bg.DimColor, Color.FromArgb(72, 6, 11, 18)));
                backdropDimOverlay.IsVisible = true;
            }
            backdropFrames.Clear();
            loadedFramesDir = "";
        }
        else if (bgType is "animated_gif" or "gif" && !string.IsNullOrWhiteSpace(bg.GifAsset))
        {
            string p = workspace.ResolveAssetFullPath(bg.GifAsset);
            if (File.Exists(p) && LoadFrozenBitmap(p) is Bitmap gifBmp)
            {
                backdropImage.Source = gifBmp;
                backdropDimOverlay.Background = new SolidColorBrush(ParseColor(bg.DimColor, Color.FromArgb(72, 6, 11, 18)));
                backdropDimOverlay.IsVisible = true;
            }
            backdropFrames.Clear();
            loadedFramesDir = "";
        }
        else if (bgType is "animated_frames" or "frames" or "frame_loop" or "sequence" && !string.IsNullOrWhiteSpace(bg.FramesDir))
        {
            string dir = workspace.ResolveAssetFullPath(bg.FramesDir);
            if (!string.Equals(dir, loadedFramesDir, StringComparison.OrdinalIgnoreCase))
            {
                loadedFramesDir = dir;
                backdropFrames = LoadFramesSequence(dir, out double fps);
                backdropFps = bg.Fps ?? fps;
                backdropFrameIdx = 0;
            }
            if (backdropFrames.Count > 0)
            {
                backdropImage.Source = backdropFrames[backdropFrameIdx % backdropFrames.Count];
                backdropDimOverlay.Background = new SolidColorBrush(ParseColor(bg.DimColor, Color.FromArgb(72, 6, 11, 18)));
                backdropDimOverlay.IsVisible = true;
            }
        }
        else
        {
            backdropFrames.Clear();
            loadedFramesDir = "";
        }
    }

    private void TickAnimation()
    {
        if (pack == null) return;
        var bg = GetEffectiveBackground() ?? pack.Background;
        animPhase += 0.045 * (bg.Speed ?? 1.0);
        if (animPhase > Math.PI * 2) animPhase -= Math.PI * 2;

        if (bg.Type == "animated_frames" && backdropFrames.Count > 0)
        {
            double effFps = backdropFps;
            if (!string.IsNullOrWhiteSpace(bg.AnimSpeedKey) && bg.AnimSpeedRange is { Length: 2 })
            {
                double simVal = ParseSimNumeric(bg.AnimSpeedKey, "", out bool valid);
                effFps = ClockFormatHelper.ComputeSpeedLinkedFps(
                    bg.AnimSpeedKey, valid ? simVal : null, bg.AnimMinFps, bg.AnimMaxFps, bg.AnimSpeedRange, backdropFps);
            }
            if (effFps > 0.05)
            {
                double msPerFrame = 1000.0 / Math.Max(0.1, effFps);
                if ((DateTime.UtcNow - lastFrameSwap).TotalMilliseconds >= msPerFrame)
                {
                    lastFrameSwap = DateTime.UtcNow;
                    backdropFrameIdx = (backdropFrameIdx + 1) % backdropFrames.Count;
                    backdropImage.Source = backdropFrames[backdropFrameIdx];
                }
            }
        }
        else if (bg.Type is "animated_aurora" or "animated_grid" or "animated_mesh" or "gradient" or "solid")
        {
            DrawProceduralBackdrop(launcherWindowHost.Height);
        }
    }

    private void DrawProceduralBackdrop(double vh)
    {
        proceduralCanvas.Children.Clear();
        if (pack == null || vh <= 0) return;
        var bg = GetEffectiveBackground() ?? pack.Background;
        if (bg.Type is "bitmap" or "image" or "animated_frames" or "animated_gif" or "gif") return;

        Color pCol = ParseColor(bg.PrimaryColor, Color.FromRgb(6, 11, 18));
        Color sCol = ParseColor(bg.SecondaryColor, Color.FromRgb(13, 30, 52));
        Color aCol = ParseColor(bg.AccentColor, Color.FromRgb(25, 95, 145));
        Color a2Col = ParseColor(bg.SecondaryAccentColor, Color.FromRgb(14, 90, 104));

        var baseRect = new Rectangle { Width = 1920, Height = vh };
        baseRect.Fill = bg.Type == "solid"
            ? new SolidColorBrush(pCol)
            : new LinearGradientBrush
            {
                StartPoint = new RelativePoint(0, 0, RelativeUnit.Relative),
                EndPoint = new RelativePoint(1, 1, RelativeUnit.Relative),
                GradientStops = new GradientStops { new GradientStop(pCol, 0), new GradientStop(sCol, 1) }
            };
        proceduralCanvas.Children.Add(baseRect);

        if (bg.Type is "animated_aurora" or "animated_mesh")
        {
            AddGlowOrb(1920 * (0.28 + 0.12 * Math.Sin(animPhase)), vh * (0.35 + 0.1 * Math.Cos(animPhase * 0.7)), 540, aCol, 115);
            AddGlowOrb(1920 * (0.75 + 0.1 * Math.Cos(animPhase + 1.2)), vh * (0.68 + 0.12 * Math.Sin(animPhase * 0.8)), 460, a2Col, 100);
            if (bg.Type == "animated_mesh")
                AddGlowOrb(1920 * (0.5 + 0.2 * Math.Sin(animPhase * 1.3)), vh * (0.25 + 0.18 * Math.Cos(animPhase)), 380, aCol, 85);
        }
        else if (bg.Type == "animated_grid")
        {
            var gridPen = new SolidColorBrush(Color.FromArgb(45, aCol.R, aCol.G, aCol.B));
            double offset = (animPhase / (Math.PI * 2)) * 80.0;
            for (double x = -80 + offset; x < 1920; x += 80)
                proceduralCanvas.Children.Add(new Line { StartPoint = new Point(x, 0), EndPoint = new Point(x, vh), Stroke = gridPen, StrokeThickness = 1.5 });
            for (double y = 0; y < vh; y += 80)
                proceduralCanvas.Children.Add(new Line { StartPoint = new Point(0, y), EndPoint = new Point(1920, y), Stroke = gridPen, StrokeThickness = 1.5 });
        }
    }

    private void AddGlowOrb(double cx, double cy, double r, Color c, byte alpha)
    {
        var rg = new RadialGradientBrush
        {
            GradientStops = new GradientStops
            {
                new GradientStop(Color.FromArgb(alpha, c.R, c.G, c.B), 0),
                new GradientStop(Color.FromArgb(0, c.R, c.G, c.B), 1)
            }
        };
        var ell = new Ellipse { Width = r * 2, Height = r * 2, Fill = rg };
        Canvas.SetLeft(ell, cx - r);
        Canvas.SetTop(ell, cy - r);
        proceduralCanvas.Children.Add(ell);
    }

    private void RenderNode(LayoutNodeModel node, LayoutNodeModel? parent, Rect rect, bool ancestorHidden = false)
    {
        nodeRects[node] = rect;
        parentMap[node] = parent;

        bool selfVisible = ReferenceEquals(node, pack?.Root) || EvaluateNodeVisibility(node);
        if (!selfVisible) hiddenByRuleNodes.Add(node);
        bool effectiveHidden = ancestorHidden || !selfVisible;

        if (effectiveHidden && !IsSelectedOrContainsSelected(node))
            return;

        double ghostScale = effectiveHidden ? 0.32 : 1.0;
        if (node.IsPanel) RenderPanel(node, rect, effectiveHidden, ghostScale);
        else RenderWidget(node, rect, ghostScale);
    }

    private void RenderPanel(LayoutNodeModel panel, Rect rect, bool effectiveHidden = false, double ghostScale = 1.0)
    {
        var effStyle = GetEffectiveStyle(panel);
        if (effStyle?.Transparent != true)
        {
            var card = BuildStyledBorder(panel, rect, effStyle);
            card.Cursor = new Cursor(StandardCursorType.Hand);
            if (!string.IsNullOrWhiteSpace(effStyle?.BgBitmapAsset) || !string.IsNullOrWhiteSpace(effStyle?.BgAnimAsset))
            {
                string? imgPath = !string.IsNullOrWhiteSpace(effStyle.BgBitmapAsset)
                    ? workspace?.ResolveAssetFullPath(effStyle.BgBitmapAsset)
                    : FindFirstFrameInDir(workspace?.ResolveAssetFullPath(effStyle.BgAnimAsset));
                if (!string.IsNullOrEmpty(imgPath) && File.Exists(imgPath) && LoadFrozenBitmap(imgPath) is Bitmap panelBmp)
                {
                    var mediaGrid = new Grid { ClipToBounds = true };
                    mediaGrid.Children.Add(new Image { Source = panelBmp, Stretch = Stretch.UniformToFill });
                    byte dimA = (byte)Math.Clamp(effStyle?.BgDimAlpha ?? 95, 0, 230);
                    if (dimA > 0)
                        mediaGrid.Children.Add(new Border { Background = new SolidColorBrush(Color.FromArgb(dimA, 6, 11, 18)) });
                    card.ClipToBounds = true;
                    card.Child = mediaGrid;
                }
            }
            ApplyOpacity(card, effStyle, ghostScale);
            Canvas.SetLeft(card, rect.X);
            Canvas.SetTop(card, rect.Y);
            layoutLayer.Children.Add(card);
        }
        else if (parentMap.TryGetValue(panel, out var par) && par != null)
        {
            var hit = new Border
            {
                Width = rect.Width,
                Height = rect.Height,
                Background = Brushes.Transparent,
                Tag = panel,
                Cursor = new Cursor(StandardCursorType.Hand)
            };
            Canvas.SetLeft(hit, rect.X);
            Canvas.SetTop(hit, rect.Y);
            layoutLayer.Children.Add(hit);
        }

        int[] pad = NormalizeInsets(panel.PaddingPx ?? panel.Style?.PaddingPx);
        double pL = Sx(pad[0]), pT = Sy(pad[1]), pR = Sx(pad[2]), pB = Sy(pad[3]);
        var inner = new Rect(
            rect.X + pL,
            rect.Y + pT,
            Math.Max(1, rect.Width - pL - pR),
            Math.Max(1, rect.Height - pT - pB));
        panelInnerRects[panel] = inner;

        var children = panel.Children ?? new List<LayoutNodeModel>();
        if (children.Count == 0) return;

        string layout = panel.Layout ?? "flex_col";
        double gap = Sx(panel.GapPx ?? 16);

        if (layout == "pager")
        {
            var ind = ResolveEffectiveIndicator(panel);
            int swipeableCount = 0;
            for (int i = 0; i < children.Count; i++)
            {
                if (children[i].SwipeEnabled != false) swipeableCount++;
            }
            bool showBar = (panel.ShowDots ?? true) && !IsIndicatorDisabled(ind.Mode) && swipeableCount > 1;
            double dotsH = showBar ? EstimateIndicatorStripHeight(ind) : 0;
            var pageArea = new Rect(inner.X, inner.Y, inner.Width, Math.Max(1, inner.Height - dotsH));
            int activeIdx = Math.Clamp(GetPagerPageIndex(panel.Id), 0, children.Count - 1);
            RenderNode(children[activeIdx], panel, pageArea, effectiveHidden);

            if (showBar)
            {
                var indTarget = panel.GetOrCreateVirtualIndicatorNode() ?? panel;
                var stripRect = new Rect(inner.X, inner.Bottom - dotsH, inner.Width, dotsH);
                nodeRects[indTarget] = stripRect;
                parentMap[indTarget] = panel;

                if (BuildIndicatorStrip(panel, panel, ind, out HorizontalAlignment stripAlign, selectTarget: indTarget) is StackPanel sp)
                {
                    sp.HorizontalAlignment = stripAlign;
                    sp.VerticalAlignment = VerticalAlignment.Center;
                    var host = new Grid { Width = stripRect.Width, Height = stripRect.Height, Children = { sp } };
                    Canvas.SetLeft(host, stripRect.X);
                    Canvas.SetTop(host, stripRect.Y);
                    layoutLayer.Children.Add(host);
                }
            }
            return;
        }

        if (layout == "freeform")
        {
            double curY = 20;
            foreach (var child in children)
            {
                int[] m = NormalizeInsets(child.MarginPx);
                double mL = Sx(m[0]), mT = Sy(m[1]);
                double cx, cy, cw, ch;
                if (child.Bounds is { Length: >= 4 })
                {
                    cx = inner.X + Sx(child.Bounds[0]) + mL;
                    cy = inner.Y + Sy(child.Bounds[1]) + mT;
                    cw = Math.Max(20, Sx(child.Bounds[2]));
                    ch = Math.Max(20, Sy(child.Bounds[3]));
                }
                else
                {
                    cx = inner.X + Sx(40) + mL;
                    cy = inner.Y + Sy(curY) + mT;
                    cw = child.Width is > 0 ? Sx(child.Width.Value) : Math.Min(360, inner.Width - 40);
                    ch = child.Height is > 0 ? Sy(child.Height.Value) : 140;
                    curY += 160;
                }
                RenderNode(child, panel, new Rect(cx, cy, cw, ch), effectiveHidden);
            }
            return;
        }

        var layoutChildren = new List<LayoutNodeModel>(children.Count);
        foreach (var child in children)
        {
            if (!EvaluateNodeVisibility(child) && IsCollapseHideMode(child) && !IsSelectedOrContainsSelected(child))
            {
                hiddenByRuleNodes.Add(child);
                parentMap[child] = panel;
                continue;
            }
            layoutChildren.Add(child);
        }
        if (layoutChildren.Count == 0) return;

        if (layout == "grid")
        {
            int cols = Math.Max(1, panel.Columns ?? 3);
            int rows = Math.Max(1, panel.Rows ?? 2);
            double cellW = Math.Max(10, (inner.Width - gap * (cols - 1)) / cols);
            double cellH = Math.Max(10, (inner.Height - gap * (rows - 1)) / rows);
            bool[,] occ = new bool[rows, cols];
            int cursor = 0;

            foreach (var child in layoutChildren)
            {
                int cs = Math.Clamp(child.ColSpan ?? 1, 1, cols);
                int rs = Math.Clamp(child.RowSpan ?? 1, 1, rows);
                while (cursor < rows * cols && occ[cursor / cols, cursor % cols]) cursor++;
                int r = Math.Min(rows - 1, cursor / cols);
                int c = Math.Min(cols - 1, cursor % cols);
                if (c + cs > cols) { c = 0; if (r + 1 < rows) r++; }
                for (int rr = r; rr < Math.Min(rows, r + rs); rr++)
                    for (int cc = c; cc < Math.Min(cols, c + cs); cc++)
                        occ[rr, cc] = true;
                cursor = r * cols + c + cs;

                int[] m = NormalizeInsets(child.MarginPx);
                double mL = Sx(m[0]), mT = Sy(m[1]), mR = Sx(m[2]), mB = Sy(m[3]);
                double x = inner.X + c * (cellW + gap) + mL;
                double y = inner.Y + r * (cellH + gap) + mT;
                double w = Math.Max(8, cellW * cs + gap * (cs - 1) - mL - mR);
                double h = Math.Max(8, cellH * rs + gap * (rs - 1) - mT - mB);
                if (child.Width is > 0) w = Math.Min(w, Sx(child.Width.Value));
                if (child.Height is > 0) h = Math.Min(h, Sy(child.Height.Value));
                RenderNode(child, panel, new Rect(x, y, w, h), effectiveHidden);
            }
            return;
        }

        bool isRow = layout == "flex_row";
        double mainAvail = (isRow ? inner.Width : inner.Height) - gap * Math.Max(0, layoutChildren.Count - 1);
        double fixedUsed = 0, weightSum = 0;
        foreach (var child in layoutChildren)
        {
            int[] m = NormalizeInsets(child.MarginPx);
            fixedUsed += isRow ? (Sx(m[0]) + Sx(m[2])) : (Sy(m[1]) + Sy(m[3]));
            double wt = child.FlexWeight ?? 0;
            if (wt > 0) weightSum += wt;
            else fixedUsed += isRow
                ? (child.Width is > 0 ? Sx(child.Width.Value) : EstimateIntrinsicMain(child, true))
                : (child.Height is > 0 ? Sy(child.Height.Value) : EstimateIntrinsicMain(child, false));
        }
        double rem = Math.Max(0, mainAvail - fixedUsed);
        double pos = isRow ? inner.X : inner.Y;

        foreach (var child in layoutChildren)
        {
            int[] m = NormalizeInsets(child.MarginPx);
            double mL = Sx(m[0]), mT = Sy(m[1]), mR = Sx(m[2]), mB = Sy(m[3]);
            double wt = child.FlexWeight ?? 0;
            double mainLen = wt > 0 && weightSum > 0
                ? rem * (wt / weightSum)
                : (isRow
                    ? (child.Width is > 0 ? Sx(child.Width.Value) : EstimateIntrinsicMain(child, true))
                    : (child.Height is > 0 ? Sy(child.Height.Value) : EstimateIntrinsicMain(child, false)));

            double x, y, w, h;
            if (isRow)
            {
                x = pos + mL; w = Math.Max(8, mainLen);
                h = child.Height is > 0 ? Math.Min(inner.Height - mT - mB, Sy(child.Height.Value)) : Math.Max(8, inner.Height - mT - mB);
                y = inner.Y + mT;
                if (child.Height is > 0 && string.Equals(child.VerticalAlign, "center", StringComparison.OrdinalIgnoreCase))
                    y = inner.Y + (inner.Height - h) * 0.5;
                else if (child.Height is > 0 && string.Equals(child.VerticalAlign, "bottom", StringComparison.OrdinalIgnoreCase))
                    y = inner.Bottom - h - mB;
                pos += mL + mainLen + mR + gap;
            }
            else
            {
                y = pos + mT; h = Math.Max(8, mainLen);
                w = child.Width is > 0 ? Math.Min(inner.Width - mL - mR, Sx(child.Width.Value)) : Math.Max(8, inner.Width - mL - mR);
                x = inner.X + mL;
                if (child.Width is > 0 && string.Equals(child.HorizontalAlign, "center", StringComparison.OrdinalIgnoreCase))
                    x = inner.X + (inner.Width - w) * 0.5;
                else if (child.Width is > 0 && string.Equals(child.HorizontalAlign, "right", StringComparison.OrdinalIgnoreCase))
                    x = inner.Right - w - mR;
                pos += mT + mainLen + mB + gap;
            }
            RenderNode(child, panel, new Rect(x, y, w, h), effectiveHidden);
        }
    }

    private double EstimateIntrinsicMain(LayoutNodeModel n, bool row)
    {
        if (row) return n.Kind is "live_map" ? Sx(420) : (n.Kind is "clock" ? 210 : (n.Kind is "telemetry_badge" ? 130 : (n.Kind is "progress_bar" ? 220 : 180)));
        if (n.Kind is "divider") return 2;
        if (n.Kind is "progress_bar") return Sy(22);
        if (n.Kind is "live_map") return Sy(260);
        if (n.Kind is "page_indicator")
        {
            var pager = FindFirstPager(pack?.Root);
            return pager != null ? EstimateIndicatorStripHeight(ResolveEffectiveIndicator(n)) : Sy(38);
        }
        return n.Kind is "text" or "label" or "sensor" ? Sy(54) : Sy(80);
    }

    private void RenderWidget(LayoutNodeModel w, Rect rect, double ghostScale = 1.0)
    {
        string kind = (w.Kind ?? "tile").ToLowerInvariant();
        if (kind == "spacer")
        {
            var spHit = new Border { Width = rect.Width, Height = rect.Height, Background = Brushes.Transparent, Tag = w };
            Canvas.SetLeft(spHit, rect.X);
            Canvas.SetTop(spHit, rect.Y);
            layoutLayer.Children.Add(spHit);
            return;
        }
        var effStyle = GetEffectiveStyle(w);
        if (kind == "divider")
        {
            var div = new Border
            {
                Width = rect.Width,
                Height = Math.Max(2, rect.Height),
                Background = new SolidColorBrush(ParseColor(effStyle?.BorderColor, Color.FromArgb(60, 100, 116, 139))),
                Tag = w
            };
            ApplyOpacity(div, effStyle, ghostScale);
            Canvas.SetLeft(div, rect.X);
            Canvas.SetTop(div, rect.Y);
            layoutLayer.Children.Add(div);
            return;
        }

        Border container;
        if (kind == "progress_bar")
        {
            container = new Border { Width = rect.Width, Height = rect.Height, Background = Brushes.Transparent, Tag = w, Cursor = new Cursor(StandardCursorType.Hand) };
        }
        else if (effStyle?.Transparent == true)
        {
            container = new Border { Width = rect.Width, Height = rect.Height, Background = Brushes.Transparent, Tag = w, ClipToBounds = true, Cursor = new Cursor(StandardCursorType.Hand) };
        }
        else
        {
            container = BuildStyledBorder(w, rect, effStyle);
            container.ClipToBounds = true;
            container.Cursor = new Cursor(StandardCursorType.Hand);
        }

        ApplyOpacity(container, effStyle, ghostScale);
        container.Child = BuildWidgetContent(w, kind, rect, effStyle);
        Canvas.SetLeft(container, rect.X);
        Canvas.SetTop(container, rect.Y);
        layoutLayer.Children.Add(container);
    }

    private Control BuildWidgetContent(LayoutNodeModel w, string kind, Rect rect, WidgetStyleModel? effStyle = null)
    {
        effStyle ??= GetEffectiveStyle(w);
        Color accent = ParseColor(effStyle?.AccentColor, ParseColor(pack?.Tokens.AccentColor, Color.FromRgb(56, 189, 248)));
        Color txtCol = ParseColor(effStyle?.TextColor, Colors.White);
        Color subCol = ParseColor(effStyle?.SubTextColor, Color.FromRgb(148, 163, 184));
        FontFamily fontFam = FontResolver.ResolveFontFamily(workspace, effStyle?.FontFamily);
        FontStyle fontStyle = effStyle?.FontItalic == true ? FontStyle.Italic : FontStyle.Normal;
        FontWeight titleWeight = ResolveFontWeight(effStyle?.FontWeight, defaultBold: true);
        FontWeight subWeight = ResolveFontWeight(effStyle?.FontWeight, defaultBold: false);

        if (kind == "live_map")
        {
            return BuildLiveMapVisual(w, effStyle, rect, accent, txtCol, subCol, fontFam);
        }

        if (kind is "text" or "sensor" or "label")
        {
            bool isAtomic = kind is "text" or "sensor";
            var hAlign = ResolveTextAlignment(w.Style?.TextAlign, HorizontalAlignment.Left);
            var vAlign = ResolveVerticalAlignment(w.Style?.VerticalAlign, VerticalAlignment.Center);
            int[] pad = w.Style?.PaddingPx is { Length: >= 4 } ? w.Style.PaddingPx
                      : (w.Style?.Transparent == true ? new[] { 2, 2, 2, 2 } : new[] { 12, 6, 12, 6 });

            var sp = new StackPanel
            {
                HorizontalAlignment = hAlign,
                VerticalAlignment = vAlign,
                Margin = new Thickness(Sx(pad[0]), Sy(pad[1]), Sx(pad[2]), Sy(pad[3]))
            };

            string renderedTitle = (!string.IsNullOrWhiteSpace(w.TelemetryKey) || ContainsToken(w.Title))
                ? FormatDynamicText(w.Title, w.TelemetryKey, w.Unit, isAtomic)
                : (w.Title ?? "");

            sp.Children.Add(new TextBlock
            {
                Text = renderedTitle,
                Foreground = new SolidColorBrush(txtCol),
                FontFamily = fontFam,
                FontStyle = fontStyle,
                FontWeight = titleWeight,
                FontSize = Smin(w.Style?.TitleSizePx ?? 22),
                TextWrapping = w.WrapText == true ? TextWrapping.Wrap : TextWrapping.NoWrap,
                TextTrimming = w.WrapText == true ? TextTrimming.None : TextTrimming.CharacterEllipsis,
                TextAlignment = ToTextAlignment(w.Style?.TextAlign)
            });

            if (!string.IsNullOrWhiteSpace(w.Subtitle))
            {
                string renderedSub = ContainsToken(w.Subtitle)
                    ? FormatDynamicText(w.Subtitle, w.TelemetryKey, w.Unit, false)
                    : w.Subtitle!;
                sp.Children.Add(new TextBlock
                {
                    Text = renderedSub,
                    Foreground = new SolidColorBrush(subCol),
                    FontFamily = fontFam,
                    FontStyle = fontStyle,
                    FontWeight = subWeight,
                    FontSize = Smin(w.Style?.SubtitleSizePx ?? 15),
                    TextWrapping = w.WrapText == true ? TextWrapping.Wrap : TextWrapping.NoWrap,
                    TextAlignment = ToTextAlignment(w.Style?.TextAlign)
                });
            }
            return sp;
        }

        if (kind == "progress_bar")
        {
            bool vertical = string.Equals(w.Orientation, "vertical", StringComparison.OrdinalIgnoreCase);
            string k = w.TelemetryKey ?? "hv.soc";
            string u = w.Unit ?? "";
            double rawVal = ParseSimNumeric(k, u, out bool valid);
            double minV = w.MinValue ?? DefaultSensorMin(k, u);
            double maxV = w.MaxValue ?? DefaultSensorMax(k, u);
            (minV, maxV) = AlignTempBounds(CanonicalSensorKey(k), minV, maxV, PreferCelsius);
            double frac = (!valid || maxV <= minV) ? 0.0 : Math.Clamp((rawVal - minV) / (maxV - minV), 0.0, 1.0);

            Color trackColor = effStyle?.Transparent == true ? Color.FromArgb(85, 41, 59, 82)
                             : ParseColor(effStyle?.BgColor, Color.FromArgb(85, 41, 59, 82));
            Color borderColor = ParseColor(effStyle?.BorderColor, Colors.Transparent);
            double borderW = effStyle?.BorderWidthPx is > 0 ? Math.Max(1, Smin(effStyle.BorderWidthPx.Value)) : 0;
            double cornerR = effStyle?.CornerRadiusPx is >= 0 ? Math.Min(Smin(effStyle.CornerRadiusPx.Value), Math.Min(rect.Width, rect.Height) * 0.5)
                                                             : Math.Min(rect.Width, rect.Height) * 0.5;

            IBrush fillBrush = !string.IsNullOrWhiteSpace(effStyle?.BgEndColor)
                ? new LinearGradientBrush
                {
                    StartPoint = vertical ? new RelativePoint(0, 1, RelativeUnit.Relative) : new RelativePoint(0, 0, RelativeUnit.Relative),
                    EndPoint = vertical ? new RelativePoint(0, 0, RelativeUnit.Relative) : new RelativePoint(1, 0, RelativeUnit.Relative),
                    GradientStops = new GradientStops { new GradientStop(accent, 0), new GradientStop(ParseColor(effStyle!.BgEndColor, accent), 1) }
                }
                : new SolidColorBrush(accent);

            var grid = new Grid { Width = rect.Width, Height = rect.Height, ClipToBounds = true };
            grid.Children.Add(new Border
            {
                Background = new SolidColorBrush(trackColor),
                CornerRadius = new CornerRadius(cornerR),
                BorderBrush = borderW > 0 ? new SolidColorBrush(borderColor) : null,
                BorderThickness = new Thickness(borderW)
            });

            if (frac > 0.001)
            {
                grid.Children.Add(vertical
                    ? new Border { VerticalAlignment = VerticalAlignment.Bottom, Height = Math.Max(rect.Width * 0.4, rect.Height * frac), CornerRadius = new CornerRadius(cornerR), Background = fillBrush }
                    : new Border { HorizontalAlignment = HorizontalAlignment.Left, Width = Math.Max(rect.Height * 0.4, rect.Width * frac), CornerRadius = new CornerRadius(cornerR), Background = fillBrush });
            }

            if (w.ShowText == true)
            {
                string txt = !string.IsNullOrWhiteSpace(w.Title) ? FormatDynamicText(w.Title, k, u, true) : ResolveSimValue(k, u);
                grid.Children.Add(new TextBlock
                {
                    Text = txt,
                    Foreground = new SolidColorBrush(txtCol),
                    FontFamily = fontFam,
                    FontStyle = fontStyle,
                    FontWeight = titleWeight,
                    FontSize = Smin(w.Style?.TitleSizePx ?? 14),
                    HorizontalAlignment = HorizontalAlignment.Center,
                    VerticalAlignment = VerticalAlignment.Center
                });
            }
            return grid;
        }

        if (kind is "icon" or "image" or "album_art")
        {
            bool cover = string.Equals(w.ScaleType, "cover", StringComparison.OrdinalIgnoreCase);
            bool explicitStretch = (w.Width is > 0 && w.Height is > 0) || (w.FlexWeight ?? 0) > 0 || w.Bounds != null;
            double imgSize = Smin(w.Style?.IconSizePx ?? 64);
            string canonKey = CanonicalSensorKey(w.TelemetryKey);
            bool isAlbumArt = canonKey == "media.art" || kind == "album_art";
            string? effBitmap = GetEffectiveBitmapAsset(w);
            string? effIcon = GetEffectiveIcon(w);
            string? assetRef = !string.IsNullOrWhiteSpace(w.AnimIcon) ? w.AnimIcon
                             : (!string.IsNullOrWhiteSpace(effBitmap) ? effBitmap
                             : (!string.IsNullOrWhiteSpace(effIcon) ? effIcon : effStyle?.BgBitmapAsset));

            if (isAlbumArt && sim.MediaPlaying)
            {
                double artR = Smin(effStyle?.CornerRadiusPx ?? pack?.Tokens?.CornerRadiusPx ?? 16);
                return BuildSimulatedAlbumArtAvalonia(explicitStretch ? double.NaN : imgSize, artR, accent);
            }
            if (isAlbumArt && string.IsNullOrWhiteSpace(assetRef))
            {
                assetRef = "icons/disc.svg";
            }
            else
            {
                assetRef = ResolvePlayPauseIconRef(w, assetRef);
            }

            Control? media = LoadAssetVisual(assetRef, effStyle?.IconTint, explicitStretch && !isAlbumArt ? double.NaN : imgSize, cover && !isAlbumArt);
            if (media == null)
            {
                return new TextBlock
                {
                    Text = "[Image]",
                    Foreground = new SolidColorBrush(subCol),
                    FontSize = Smin(14),
                    HorizontalAlignment = HorizontalAlignment.Center,
                    VerticalAlignment = VerticalAlignment.Center
                };
            }
            if (explicitStretch && !isAlbumArt) return media;
            media.HorizontalAlignment = isAlbumArt ? HorizontalAlignment.Center : ResolveTextAlignment(w.HorizontalAlign ?? w.Style?.TextAlign, HorizontalAlignment.Center);
            media.VerticalAlignment = isAlbumArt ? VerticalAlignment.Center : ResolveVerticalAlignment(w.VerticalAlign ?? w.Style?.VerticalAlign, VerticalAlignment.Center);
            return new Grid { Children = { media } };
        }

        if (kind == "clock")
        {
            var sp = new StackPanel
            {
                VerticalAlignment = ResolveVerticalAlignment(w.Style?.VerticalAlign, VerticalAlignment.Center),
                HorizontalAlignment = ResolveTextAlignment(w.Style?.TextAlign, HorizontalAlignment.Left),
                Margin = new Thickness(Sx(6), 0, Sx(6), 0)
            };
            if (!string.IsNullOrWhiteSpace(w.ClockFormat))
            {
                string formatted = ClockFormatHelper.FormatJavaSimpleDate(DateTime.Now, w.ClockFormat, w.ClockUppercase);
                sp.Children.Add(new TextBlock
                {
                    Text = formatted,
                    Foreground = new SolidColorBrush(txtCol),
                    FontFamily = fontFam,
                    FontStyle = fontStyle,
                    FontSize = Smin(w.Style?.TitleSizePx ?? 30),
                    FontWeight = titleWeight,
                    TextAlignment = ToTextAlignment(w.Style?.TextAlign)
                });
            }
            else
            {
                string timeText = DateTime.Now.ToString("h:mm tt", CultureInfo.InvariantCulture);
                if (w.ClockUppercase) timeText = timeText.ToUpperInvariant();
                sp.Children.Add(new TextBlock { Text = timeText, Foreground = new SolidColorBrush(txtCol), FontFamily = fontFam, FontStyle = fontStyle, FontSize = Smin(w.Style?.TitleSizePx ?? 30), FontWeight = titleWeight });
                sp.Children.Add(new TextBlock { Text = DateTime.Now.ToString("ddd, MMM d", CultureInfo.InvariantCulture).ToUpperInvariant(), Foreground = new SolidColorBrush(accent), FontFamily = fontFam, FontStyle = fontStyle, FontSize = Smin(w.Style?.SubtitleSizePx ?? 15) });
            }
            return sp;
        }
        if (kind == "telemetry_badge")
        {
            var sp = new StackPanel { VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Center };
            sp.Children.Add(new TextBlock { Text = w.Title ?? w.TelemetryKey ?? "SENSOR", Foreground = new SolidColorBrush(subCol), FontFamily = fontFam, FontStyle = fontStyle, FontSize = Smin(w.Style?.SubtitleSizePx ?? 13), HorizontalAlignment = HorizontalAlignment.Center });
            sp.Children.Add(new TextBlock { Text = ResolveSimValue(w.TelemetryKey, w.Unit), Foreground = new SolidColorBrush(txtCol), FontFamily = fontFam, FontStyle = fontStyle, FontSize = Smin(w.Style?.TitleSizePx ?? 22), FontWeight = titleWeight, HorizontalAlignment = HorizontalAlignment.Center });
            return sp;
        }
        if (kind == "switcher_status")
        {
            var sp = new StackPanel { VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Center };
            sp.Children.Add(new TextBlock { Text = "DEFAULT HOME", Foreground = Brushes.White, FontFamily = fontFam, FontSize = Smin(w.Style?.TitleSizePx ?? 18), FontWeight = FontWeight.Bold, HorizontalAlignment = HorizontalAlignment.Center });
            sp.Children.Add(new TextBlock { Text = "5-Layer Failsafe Armed \u2022 v0.5.0", Foreground = new SolidColorBrush(subCol), FontFamily = fontFam, FontSize = Smin(w.Style?.SubtitleSizePx ?? 13), HorizontalAlignment = HorizontalAlignment.Center });
            return sp;
        }
        if (kind == "page_indicator")
        {
            var pager = FindFirstPager(pack?.Root);
            var ind = ResolveEffectiveIndicator(w);
            if (pager?.Children == null || IsIndicatorDisabled(ind.Mode)) return new Grid();
            var sp = BuildIndicatorStrip(w, pager, ind, out HorizontalAlignment hAlign, selectTarget: w);
            if (sp == null) return new Grid();
            sp.HorizontalAlignment = hAlign;
            sp.VerticalAlignment = ResolveVerticalAlignment(w.Style?.VerticalAlign, VerticalAlignment.Center);
            return new Grid { Children = { sp } };
        }
        if (kind is "soc_ring" or "ring_gauge" or "telemetry_gauge")
        {
            string k = string.IsNullOrWhiteSpace(w.TelemetryKey) ? "hv.soc" : w.TelemetryKey!;
            string u = w.Unit ?? "";
            double rawVal = ParseSimNumeric(k, u, out bool valid);
            double minV = w.MinValue ?? DefaultSensorMin(k, u);
            double maxV = w.MaxValue ?? DefaultSensorMax(k, u);
            (minV, maxV) = AlignTempBounds(CanonicalSensorKey(k), minV, maxV, PreferCelsius);
            double pct = (!valid || maxV <= minV) ? 0.0 : Math.Clamp((rawVal - minV) * 100.0 / (maxV - minV), 0.0, 100.0);
            bool isHv = k is "hv.soc" or "hv_soc";
            Color ringCol = (isHv && sim.Charging) ? Color.FromRgb(16, 185, 129) : accent;
            Color defaultTrackCol = Color.FromArgb(68, 51, 65, 85);
            Color? parsedBorder = ParseNullableColor(effStyle?.BorderColor);
            Color trackCol = effStyle?.Transparent == true
                ? defaultTrackCol
                : (parsedBorder.HasValue && (parsedBorder.Value.A != 0 || parsedBorder.Value.R != 0 || parsedBorder.Value.G != 0 || parsedBorder.Value.B != 0)
                    ? parsedBorder.Value
                    : defaultTrackCol);
            double sz = Smin(effStyle?.IconSizePx ?? 88);
            string centerTxt = ResolveSimValue(k, u);

            var sp = new StackPanel { VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Center };
            sp.Children.Add(BuildRingVisual(sz, pct, centerTxt, ringCol, txtCol, trackCol, fontFam));
            if (!string.IsNullOrWhiteSpace(w.Title))
                sp.Children.Add(new TextBlock { Text = w.Title, Foreground = new SolidColorBrush(txtCol), FontFamily = fontFam, FontStyle = fontStyle, FontSize = Smin(w.Style?.TitleSizePx ?? 17), FontWeight = titleWeight, HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, Sy(8), 0, 0) });
            if (!string.IsNullOrWhiteSpace(w.Subtitle))
                sp.Children.Add(new TextBlock { Text = w.Subtitle, Foreground = new SolidColorBrush(subCol), FontFamily = fontFam, FontStyle = fontStyle, FontSize = Smin(w.Style?.SubtitleSizePx ?? 13), HorizontalAlignment = HorizontalAlignment.Center });
            return sp;
        }
        if (kind == "ev_hero")
        {
            var sp = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(Sx(28), Sy(24), Sx(28), Sy(24)) };
            var hdr = new StackPanel { Orientation = Orientation.Horizontal };
            if (LoadIconElement(w, Smin(w.Style?.IconSizePx ?? 44)) is Control ic)
            {
                ic.Margin = new Thickness(0, 0, Sx(14), 0);
                hdr.Children.Add(ic);
            }
            var tCol = new StackPanel();
            tCol.Children.Add(new TextBlock { Text = w.Title ?? "IONIQ 5 TELEMETRY", Foreground = new SolidColorBrush(txtCol), FontFamily = fontFam, FontStyle = fontStyle, FontSize = Smin(w.Style?.TitleSizePx ?? 22), FontWeight = titleWeight });
            tCol.Children.Add(new TextBlock { Text = sim.Charging ? "CHARGING ACTIVE" : (sim.Ready ? "EV READY" : "STANDBY"), Foreground = new SolidColorBrush(accent), FontFamily = fontFam, FontStyle = fontStyle, FontSize = Smin(w.Style?.SubtitleSizePx ?? 15) });
            hdr.Children.Add(tCol);
            sp.Children.Add(hdr);
            sp.Children.Add(new TextBlock { Text = $"{sim.HvSoc:0}%", Foreground = Brushes.White, FontFamily = fontFam, FontSize = Smin(86), FontWeight = FontWeight.Bold, Margin = new Thickness(0, Sy(16), 0, Sy(10)) });
            sp.Children.Add(new Border
            {
                Height = Sy(22),
                CornerRadius = new CornerRadius(Sy(11)),
                Background = new SolidColorBrush(Color.FromArgb(90, 41, 59, 82)),
                Margin = new Thickness(0, 0, 0, Sy(18)),
                Child = new Border
                {
                    HorizontalAlignment = HorizontalAlignment.Left,
                    Width = Math.Max(16, (rect.Width - Sx(60)) * Math.Clamp(sim.HvSoc, 0, 100) / 100.0),
                    CornerRadius = new CornerRadius(Sy(11)),
                    Background = new SolidColorBrush(sim.Charging ? Color.FromRgb(16, 185, 129) : accent)
                }
            });
            string extHeroStr = PreferCelsius ? $"{(sim.OutsideTempF - 32.0) * 5.0 / 9.0:0}\u00B0C" : $"{sim.OutsideTempF:0}\u00B0F";
            string odoHeroStr = PreferMph ? $"{Math.Round(sim.OdometerKm * 0.621371):0} mi" : $"{sim.OdometerKm} km";
            sp.Children.Add(new TextBlock { Text = $"12V AUX {sim.Aux12vSoc:0}%   \u2022   EXT {extHeroStr}   \u2022   ODO {odoHeroStr}", Foreground = new SolidColorBrush(subCol), FontSize = Smin(17) });
            return sp;
        }
        if (kind == "action_pill")
        {
            var sp = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(Sx(14), Sy(6), Sx(14), Sy(6)) };
            if (LoadIconElement(w, Smin(w.Style?.IconSizePx ?? 32)) is Control ic)
            {
                ic.Margin = new Thickness(0, 0, Sx(10), 0);
                sp.Children.Add(ic);
            }
            var tCol = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            bool hasTitleBind = ContainsToken(w.Title) || (string.IsNullOrWhiteSpace(w.Title) && !string.IsNullOrWhiteSpace(w.TelemetryKey));
            string pillTitle = hasTitleBind ? FormatDynamicText(w.Title, w.TelemetryKey, w.Unit, true) : (w.Title ?? "");
            tCol.Children.Add(new TextBlock { Text = pillTitle, Foreground = new SolidColorBrush(txtCol), FontFamily = fontFam, FontStyle = fontStyle, FontSize = Smin(w.Style?.TitleSizePx ?? 20), FontWeight = titleWeight });
            string? subTxt = w.Subtitle;
            bool autoSub = !string.IsNullOrWhiteSpace(w.TelemetryKey) && string.IsNullOrWhiteSpace(subTxt) && !hasTitleBind;
            if (ContainsToken(subTxt) || autoSub) subTxt = FormatDynamicText(subTxt, w.TelemetryKey, w.Unit, autoSub);
            if (!string.IsNullOrWhiteSpace(subTxt))
                tCol.Children.Add(new TextBlock { Text = subTxt, Foreground = new SolidColorBrush(accent), FontFamily = fontFam, FontStyle = fontStyle, FontSize = Smin(w.Style?.SubtitleSizePx ?? 13) });
            sp.Children.Add(tCol);
            return sp;
        }

        // Default Tile
        var tileGrid = new Grid();
        if (!string.IsNullOrWhiteSpace(effStyle?.BgAnimAsset) || !string.IsNullOrWhiteSpace(effStyle?.BgBitmapAsset))
        {
            string? imgPath = !string.IsNullOrWhiteSpace(effStyle.BgBitmapAsset)
                ? workspace?.ResolveAssetFullPath(effStyle.BgBitmapAsset)
                : FindFirstFrameInDir(workspace?.ResolveAssetFullPath(effStyle.BgAnimAsset));
            if (!string.IsNullOrEmpty(imgPath) && File.Exists(imgPath) && LoadFrozenBitmap(imgPath) is Bitmap tileBmp)
            {
                tileGrid.Children.Add(new Image { Source = tileBmp, Stretch = Stretch.UniformToFill });
                byte dimA = (byte)Math.Clamp(effStyle?.BgDimAlpha ?? 95, 0, 230);
                tileGrid.Children.Add(new Border { Background = new SolidColorBrush(Color.FromArgb(dimA, 6, 11, 18)) });
            }
        }
        var tileHAlign = ResolveTextAlignment(w.Style?.TextAlign, HorizontalAlignment.Left);
        var tileTxtAlign = ToTextAlignment(w.Style?.TextAlign);
        int[] tilePad = w.Style?.PaddingPx is { Length: >= 4 } ? w.Style.PaddingPx : new[] { 24, 18, 24, 18 };
        var innerSp = new StackPanel
        {
            VerticalAlignment = ResolveVerticalAlignment(w.Style?.VerticalAlign, VerticalAlignment.Center),
            HorizontalAlignment = tileHAlign,
            Margin = new Thickness(Sx(tilePad[0]), Sy(tilePad[1]), Sx(tilePad[2]), Sy(tilePad[3]))
        };
        if (LoadIconElement(w, Smin(w.Style?.IconSizePx ?? 54)) is Control tileIc)
        {
            tileIc.HorizontalAlignment = tileHAlign;
            tileIc.Margin = new Thickness(0, 0, 0, Sy(14));
            innerSp.Children.Add(tileIc);
        }
        bool tileTitleBind = ContainsToken(w.Title) || (string.IsNullOrWhiteSpace(w.Title) && !string.IsNullOrWhiteSpace(w.TelemetryKey));
        string tileTitle = tileTitleBind ? FormatDynamicText(w.Title, w.TelemetryKey, w.Unit, true) : (w.Title ?? w.Id);
        innerSp.Children.Add(new TextBlock
        {
            Text = tileTitle,
            Foreground = new SolidColorBrush(txtCol),
            FontFamily = fontFam,
            FontStyle = fontStyle,
            FontSize = Smin(w.Style?.TitleSizePx ?? 26),
            FontWeight = titleWeight,
            TextWrapping = w.WrapText == true ? TextWrapping.Wrap : TextWrapping.NoWrap,
            TextTrimming = w.WrapText == true ? TextTrimming.None : TextTrimming.CharacterEllipsis,
            TextAlignment = tileTxtAlign,
            HorizontalAlignment = tileHAlign
        });
        string? tileSub = w.Subtitle;
        bool tileAutoSub = !string.IsNullOrWhiteSpace(w.TelemetryKey) && string.IsNullOrWhiteSpace(tileSub) && !tileTitleBind;
        if (ContainsToken(tileSub) || tileAutoSub) tileSub = FormatDynamicText(tileSub, w.TelemetryKey, w.Unit, tileAutoSub);
        if (!string.IsNullOrWhiteSpace(tileSub))
        {
            innerSp.Children.Add(new TextBlock
            {
                Text = tileSub,
                Foreground = new SolidColorBrush(subCol),
                FontFamily = fontFam,
                FontStyle = fontStyle,
                FontWeight = subWeight,
                FontSize = Smin(w.Style?.SubtitleSizePx ?? 16),
                Margin = new Thickness(0, Sy(4), 0, 0),
                TextWrapping = w.WrapText == true ? TextWrapping.Wrap : TextWrapping.NoWrap,
                TextTrimming = w.WrapText == true ? TextTrimming.None : TextTrimming.CharacterEllipsis,
                TextAlignment = tileTxtAlign,
                HorizontalAlignment = tileHAlign
            });
        }
        tileGrid.Children.Add(innerSp);
        if (!string.IsNullOrWhiteSpace(w.BadgeText))
        {
            string badgeTxt = ContainsToken(w.BadgeText) ? FormatDynamicText(w.BadgeText, w.TelemetryKey, w.Unit, false) : w.BadgeText!;
            tileGrid.Children.Add(new Border
            {
                HorizontalAlignment = HorizontalAlignment.Right,
                VerticalAlignment = VerticalAlignment.Top,
                Margin = new Thickness(0, Sy(14), Sx(14), 0),
                Padding = new Thickness(Sx(10), Sy(3), Sx(10), Sy(3)),
                CornerRadius = new CornerRadius(Smin(999)),
                Background = new SolidColorBrush(Color.FromArgb(52, accent.R, accent.G, accent.B)),
                BorderBrush = new SolidColorBrush(Color.FromArgb(140, accent.R, accent.G, accent.B)),
                BorderThickness = new Thickness(Math.Max(1, Smin(1))),
                Child = new TextBlock { Text = badgeTxt, Foreground = new SolidColorBrush(accent), FontFamily = fontFam, FontWeight = FontWeight.Bold, FontSize = Smin(12) }
            });
        }
        return tileGrid;
    }

    private string? ResolvePlayPauseIconRef(LayoutNodeModel w, string? iconRef)
    {
        if (string.IsNullOrWhiteSpace(iconRef)) return iconRef;
        bool isPlayPause = CanonicalSensorKey(w.TelemetryKey) == "media.playing"
                           || (w.Action?.Cmd != null && w.Action.Cmd.Contains("media_play_pause", StringComparison.OrdinalIgnoreCase));
        if (isPlayPause && iconRef.Contains("play", StringComparison.OrdinalIgnoreCase))
        {
            return sim.MediaPlaying ? "icons/pause.svg" : iconRef;
        }
        return iconRef;
    }

    private static Control BuildSimulatedAlbumArtAvalonia(double fixedSizePx, double cornerRadius, Color accent)
    {
        var bgGrad = new LinearGradientBrush
        {
            StartPoint = new RelativePoint(0, 0, RelativeUnit.Relative),
            EndPoint = new RelativePoint(1, 1, RelativeUnit.Relative),
            GradientStops = new GradientStops
            {
                new GradientStop(Color.FromRgb(18, 28, 56), 0.0),
                new GradientStop(Color.FromRgb(49, 27, 92), 0.52),
                new GradientStop(Color.FromRgb(14, 96, 138), 1.0)
            }
        };
        var card = new Border
        {
            CornerRadius = new CornerRadius(cornerRadius),
            Background = bgGrad,
            ClipToBounds = true
        };
        if (!double.IsNaN(fixedSizePx))
        {
            card.Width = fixedSizePx;
            card.Height = fixedSizePx;
        }
        var inner = new Grid();
        inner.Children.Add(new Ellipse
        {
            Margin = new Thickness(12),
            Stroke = new SolidColorBrush(Color.FromArgb(65, 255, 255, 255)),
            StrokeThickness = 1.5
        });
        inner.Children.Add(new Ellipse
        {
            Margin = new Thickness(24),
            Stroke = new SolidColorBrush(Color.FromArgb(95, accent.R, accent.G, accent.B)),
            StrokeThickness = 2
        });
        inner.Children.Add(new Ellipse
        {
            Width = 14,
            Height = 14,
            Fill = new SolidColorBrush(Color.FromArgb(220, accent.R, accent.G, accent.B)),
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center
        });
        card.Child = inner;
        return card;
    }

    private Control? LoadIconElement(LayoutNodeModel w, double sizePx)
    {
        var effStyle = GetEffectiveStyle(w);
        string? effBitmap = GetEffectiveBitmapAsset(w);
        string? effIcon = GetEffectiveIcon(w);
        string? iconRef = !string.IsNullOrWhiteSpace(w.AnimIcon) ? w.AnimIcon
                        : (!string.IsNullOrWhiteSpace(effBitmap) ? effBitmap : ResolvePlayPauseIconRef(w, effIcon));
        return LoadAssetVisual(iconRef, effStyle?.IconTint, sizePx, cover: false);
    }

    private Control BuildLiveMapVisual(
        LayoutNodeModel w,
        WidgetStyleModel? effStyle,
        Rect rect,
        Color accent,
        Color txtCol,
        Color subCol,
        FontFamily fontFam)
    {
        double bw = Math.Max(1, rect.Width);
        double bh = Math.Max(1, rect.Height);
        string? activeSource = ResolveActiveLiveMapSource(w);
        double cornerR = Math.Min(
            Smin(effStyle?.CornerRadiusPx ?? pack?.Tokens?.CornerRadiusPx ?? 20),
            Math.Min(bw, bh) * 0.5);

        if (activeSource == null)
        {
            string? effBitmap = GetEffectiveBitmapAsset(w);
            string? effIcon = GetEffectiveIcon(w);
            string? fbRef = !string.IsNullOrWhiteSpace(effBitmap) ? effBitmap : effIcon;
            bool cover = !string.Equals(w.ScaleType, "fit", StringComparison.OrdinalIgnoreCase);

            var fbHost = new Grid { Width = bw, Height = bh, ClipToBounds = true };
            if (!string.IsNullOrWhiteSpace(fbRef) && LoadAssetVisual(fbRef, effStyle?.IconTint, double.NaN, cover) is Control fbVisual)
            {
                fbHost.Children.Add(fbVisual);
                return fbHost;
            }

            string nodeSrc = (w.MapSource ?? "auto").Trim().ToLowerInvariant();
            string reason = EffectiveSimMapSource == "none"
                ? "Map Off \u2022 Fallback Active"
                : (nodeSrc == "phone" ? "Phone AA Only (Car Active)" : "Car Nav Only (Phone Active)");
            var sp = new StackPanel
            {
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(Sx(16), Sy(12), Sx(16), Sy(12))
            };
            if (LoadAssetVisual("icons/navi.svg", effStyle?.IconTint ?? "#FF64748B", Smin(42), cover: false) is Control ic)
            {
                ic.HorizontalAlignment = HorizontalAlignment.Center;
                ic.Margin = new Thickness(0, 0, 0, Sy(8));
                sp.Children.Add(ic);
            }
            sp.Children.Add(new TextBlock
            {
                Text = !string.IsNullOrWhiteSpace(w.Title) ? w.Title! : "Live Map",
                Foreground = new SolidColorBrush(txtCol),
                FontFamily = fontFam,
                FontWeight = FontWeight.Bold,
                FontSize = Smin(effStyle?.TitleSizePx ?? 20),
                HorizontalAlignment = HorizontalAlignment.Center
            });
            sp.Children.Add(new TextBlock
            {
                Text = reason,
                Foreground = new SolidColorBrush(subCol),
                FontFamily = fontFam,
                FontSize = Smin(effStyle?.SubtitleSizePx ?? 13),
                HorizontalAlignment = HorizontalAlignment.Center,
                Margin = new Thickness(0, Sy(4), 0, 0)
            });
            fbHost.Children.Add(sp);
            return fbHost;
        }

        double[]? activeMatrix = activeSource == "phone"
            ? (sim.DayMode ? effStyle?.PhoneDayColorMatrix : effStyle?.PhoneColorMatrix)
            : (sim.DayMode ? effStyle?.CarDayColorMatrix : effStyle?.CarColorMatrix);

        Color M(Color baseCol) => ApplyColorMatrix(baseCol, activeMatrix);

        bool dayBase = sim.DayMode;
        Color landCol = M(dayBase ? Color.FromRgb(234, 238, 242) : Color.FromRgb(20, 31, 46));
        Color waterCol = M(dayBase ? Color.FromRgb(173, 214, 242) : Color.FromRgb(14, 42, 74));
        Color parkCol = M(dayBase ? Color.FromRgb(196, 229, 200) : Color.FromRgb(21, 52, 44));
        Color minorRoadCol = M(dayBase ? Color.FromRgb(255, 255, 255) : Color.FromRgb(42, 60, 84));
        Color arterialCol = M(dayBase ? Color.FromRgb(248, 226, 154) : Color.FromRgb(64, 88, 120));
        Color hwyCasingCol = M(dayBase ? Color.FromRgb(218, 148, 38) : Color.FromRgb(120, 74, 22));
        Color hwyCoreCol = M(dayBase ? Color.FromRgb(249, 180, 56) : Color.FromRgb(214, 138, 42));
        Color routeGlowCol = M(dayBase ? Color.FromArgb(95, 37, 99, 235) : Color.FromArgb(100, 56, 189, 248));
        Color routeCoreCol = M(dayBase ? Color.FromRgb(37, 99, 235) : Color.FromRgb(56, 189, 248));
        Color puckHaloCol = M(dayBase ? Color.FromArgb(75, 37, 99, 235) : Color.FromArgb(80, 56, 189, 248));
        Color puckFillCol = M(dayBase ? Color.FromRgb(29, 78, 216) : Color.FromRgb(248, 250, 252));

        var mapCanvas = new Canvas
        {
            Width = bw,
            Height = bh,
            Background = new SolidColorBrush(landCol),
            ClipToBounds = true
        };

        mapCanvas.Children.Add(new Polygon
        {
            Fill = new SolidColorBrush(waterCol),
            Points = new Avalonia.Points
            {
                new Point(bw * 0.68, 0),
                new Point(bw, 0),
                new Point(bw, bh * 0.44),
                new Point(bw * 0.84, bh * 0.38),
                new Point(bw * 0.74, bh * 0.22)
            }
        });

        var park1 = new Rectangle
        {
            Width = Math.Max(20, bw * 0.22),
            Height = Math.Max(16, bh * 0.24),
            RadiusX = 14,
            RadiusY = 14,
            Fill = new SolidColorBrush(parkCol)
        };
        Canvas.SetLeft(park1, bw * 0.08);
        Canvas.SetTop(park1, bh * 0.14);
        mapCanvas.Children.Add(park1);

        var park2 = new Rectangle
        {
            Width = Math.Max(18, bw * 0.18),
            Height = Math.Max(16, bh * 0.22),
            RadiusX = 12,
            RadiusY = 12,
            Fill = new SolidColorBrush(parkCol)
        };
        Canvas.SetLeft(park2, bw * 0.66);
        Canvas.SetTop(park2, bh * 0.62);
        mapCanvas.Children.Add(park2);

        var minorBrush = new SolidColorBrush(minorRoadCol);
        double minorThick = Math.Max(1.5, Math.Min(bw, bh) * 0.011);
        foreach (double ry in new[] { 0.22, 0.46, 0.70, 0.88 })
            mapCanvas.Children.Add(new Line { StartPoint = new Point(0, bh * ry), EndPoint = new Point(bw, bh * (ry + 0.03)), Stroke = minorBrush, StrokeThickness = minorThick });
        foreach (double rx in new[] { 0.16, 0.34, 0.56, 0.78 })
            mapCanvas.Children.Add(new Line { StartPoint = new Point(bw * rx, 0), EndPoint = new Point(bw * (rx - 0.04), bh), Stroke = minorBrush, StrokeThickness = minorThick });

        double artThick = Math.Max(3.0, Math.Min(bw, bh) * 0.022);
        mapCanvas.Children.Add(new Polyline
        {
            Stroke = new SolidColorBrush(arterialCol),
            StrokeThickness = artThick,
            StrokeJoin = PenLineJoin.Round,
            Points = new Avalonia.Points
            {
                new Point(0, bh * 0.62),
                new Point(bw * 0.36, bh * 0.54),
                new Point(bw * 0.68, bh * 0.48),
                new Point(bw, bh * 0.56)
            }
        });

        var hwyPts = new Avalonia.Points
        {
            new Point(bw * 0.06, bh),
            new Point(bw * 0.28, bh * 0.64),
            new Point(bw * 0.52, bh * 0.36),
            new Point(bw * 0.86, 0)
        };
        double hwyW = Math.Max(5.0, Math.Min(bw, bh) * 0.036);
        mapCanvas.Children.Add(new Polyline { Stroke = new SolidColorBrush(hwyCasingCol), StrokeThickness = hwyW + 2.5, StrokeJoin = PenLineJoin.Round, Points = hwyPts });
        mapCanvas.Children.Add(new Polyline { Stroke = new SolidColorBrush(hwyCoreCol), StrokeThickness = hwyW, StrokeJoin = PenLineJoin.Round, Points = hwyPts });

        var routePts = new Avalonia.Points
        {
            new Point(bw * 0.50, bh * 0.96),
            new Point(bw * 0.50, bh * 0.56),
            new Point(bw * 0.54, bh * 0.36),
            new Point(bw * 0.74, bh * 0.24),
            new Point(bw * 0.94, bh * 0.14)
        };
        double routeW = Math.Max(4.5, Math.Min(bw, bh) * 0.028);
        mapCanvas.Children.Add(new Polyline { Stroke = new SolidColorBrush(routeGlowCol), StrokeThickness = routeW * 2.2, StrokeJoin = PenLineJoin.Round, StrokeLineCap = PenLineCap.Round, Points = routePts });
        mapCanvas.Children.Add(new Polyline { Stroke = new SolidColorBrush(routeCoreCol), StrokeThickness = routeW, StrokeJoin = PenLineJoin.Round, StrokeLineCap = PenLineCap.Round, Points = routePts });

        double cx = bw * 0.50;
        double cy = bh * 0.60;
        double haloR = Math.Clamp(Math.Min(bw, bh) * 0.085, 14, 34);
        var halo = new Ellipse { Width = haloR * 2, Height = haloR * 2, Fill = new SolidColorBrush(puckHaloCol) };
        Canvas.SetLeft(halo, cx - haloR);
        Canvas.SetTop(halo, cy - haloR);
        mapCanvas.Children.Add(halo);

        double arrowS = haloR * 0.65;
        mapCanvas.Children.Add(new Polygon
        {
            Fill = new SolidColorBrush(puckFillCol),
            Stroke = new SolidColorBrush(routeCoreCol),
            StrokeThickness = 2,
            Points = new Avalonia.Points
            {
                new Point(cx, cy - arrowS),
                new Point(cx + arrowS * 0.78, cy + arrowS * 0.78),
                new Point(cx, cy + arrowS * 0.36),
                new Point(cx - arrowS * 0.78, cy + arrowS * 0.78)
            }
        });

        var rootGrid = new Grid { Width = bw, Height = bh, ClipToBounds = true };
        rootGrid.Children.Add(mapCanvas);

        if (activeSource == "phone" && bw >= 160 && bh >= 100)
        {
            var bannerBg = dayBase ? Color.FromArgb(228, 15, 76, 58) : Color.FromArgb(228, 12, 86, 62);
            var row = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            row.Children.Add(new TextBlock
            {
                Text = "\u21B1",
                Foreground = Brushes.White,
                FontWeight = FontWeight.Bold,
                FontSize = Math.Clamp(Smin(20), 12, 24),
                VerticalAlignment = VerticalAlignment.Center,
                Margin = new Thickness(0, 0, Sx(8), 0)
            });
            var col = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            col.Children.Add(new TextBlock
            {
                Text = PreferMph ? "0.4 mi \u2022 Main St" : "600 m \u2022 Main St",
                Foreground = Brushes.White,
                FontFamily = fontFam,
                FontWeight = FontWeight.Bold,
                FontSize = Math.Clamp(Smin(14), 10, 16)
            });
            col.Children.Add(new TextBlock
            {
                Text = "AA Live Map",
                Foreground = new SolidColorBrush(Color.FromArgb(200, 209, 250, 229)),
                FontFamily = fontFam,
                FontSize = Math.Clamp(Smin(11), 9, 12)
            });
            row.Children.Add(col);
            rootGrid.Children.Add(new Border
            {
                HorizontalAlignment = HorizontalAlignment.Left,
                VerticalAlignment = VerticalAlignment.Top,
                Margin = new Thickness(Sx(12), Sy(12), Sx(12), 0),
                Padding = new Thickness(Sx(12), Sy(6), Sx(12), Sy(6)),
                CornerRadius = new CornerRadius(Math.Min(12, Math.Max(6, cornerR * 0.5))),
                Background = new SolidColorBrush(M(bannerBg)),
                BorderBrush = new SolidColorBrush(Color.FromArgb(90, 255, 255, 255)),
                BorderThickness = new Thickness(1),
                Child = row
            });
        }
        else if (activeSource == "car" && bw >= 120 && bh >= 70)
        {
            rootGrid.Children.Add(new Border
            {
                HorizontalAlignment = HorizontalAlignment.Right,
                VerticalAlignment = VerticalAlignment.Bottom,
                Margin = new Thickness(0, 0, Sx(10), Sy(10)),
                Padding = new Thickness(Sx(9), Sy(3), Sx(9), Sy(3)),
                CornerRadius = new CornerRadius(8),
                Background = new SolidColorBrush(Color.FromArgb(190, 11, 18, 32)),
                BorderBrush = new SolidColorBrush(Color.FromArgb(120, accent.R, accent.G, accent.B)),
                BorderThickness = new Thickness(1),
                Child = new TextBlock
                {
                    Text = "CAR NAV",
                    Foreground = Brushes.White,
                    FontFamily = fontFam,
                    FontWeight = FontWeight.Bold,
                    FontSize = Math.Clamp(Smin(11), 9, 13)
                }
            });
        }

        string? maskRef = activeSource == "car"
            ? (!string.IsNullOrWhiteSpace(effStyle?.MapMaskCar) ? effStyle!.MapMaskCar : effStyle?.MapMask)
            : effStyle?.MapMask;
        if (workspace != null && !string.IsNullOrWhiteSpace(maskRef))
        {
            string maskPath = workspace.ResolveAssetFullPath(maskRef);
            if (File.Exists(maskPath) && LoadFrozenBitmap(maskPath) is Bitmap maskBmp)
            {
                rootGrid.OpacityMask = new ImageBrush(maskBmp) { Stretch = Stretch.Fill };
            }
        }

        return rootGrid;
    }

    private Control? LoadAssetVisual(string? relRef, string? tintHex, double fixedSizePx, bool cover)
    {
        if (workspace == null || string.IsNullOrWhiteSpace(relRef)) return null;
        string path = workspace.ResolveAssetFullPath(relRef);
        string? imgFile = Directory.Exists(path) ? FindFirstFrameInDir(path) : (File.Exists(path) ? path : null);
        if (string.IsNullOrEmpty(imgFile)) return null;

        Color? tint = ParseNullableColor(tintHex);
        Bitmap? src = imgFile.EndsWith(".svg", StringComparison.OrdinalIgnoreCase)
            ? SvgPreviewRenderer.RenderSvgFile(imgFile, tint)
            : LoadFrozenBitmap(imgFile);
        if (src == null) return null;

        var img = new Image { Source = src, Stretch = cover ? Stretch.UniformToFill : Stretch.Uniform };
        if (!double.IsNaN(fixedSizePx))
        {
            img.Width = fixedSizePx;
            img.Height = fixedSizePx;
        }
        return img;
    }

    private static Control BuildRingVisual(double size, double pct, string centerText, Color ringColor, Color textColor, Color trackColor, FontFamily fontFam)
    {
        var grid = new Grid { Width = size, Height = size };
        double stroke = Math.Max(6, size * 0.11);
        double pad = stroke * 0.6;
        double r = size * 0.5 - pad;
        grid.Children.Add(new Ellipse { Stroke = new SolidColorBrush(trackColor), StrokeThickness = stroke, Margin = new Thickness(pad * 0.5) });

        double sweepDeg = Math.Clamp(pct, 0, 100) * 3.599;
        if (sweepDeg > 1)
        {
            double rad = (sweepDeg - 90.0) * Math.PI / 180.0;
            double cx = size * 0.5, cy = size * 0.5;
            var start = new Point(cx, cy - r);
            var end = new Point(cx + r * Math.Cos(rad), cy + r * Math.Sin(rad));
            var seg = new ArcSegment
            {
                Point = end,
                Size = new Size(r, r),
                IsLargeArc = sweepDeg > 180.0,
                SweepDirection = SweepDirection.Clockwise
            };
            var fig = new PathFigure { StartPoint = start, IsClosed = false, Segments = new PathSegments { seg } };
            grid.Children.Add(new Avalonia.Controls.Shapes.Path
            {
                Data = new PathGeometry { Figures = new PathFigures { fig } },
                Stroke = new SolidColorBrush(ringColor),
                StrokeThickness = stroke,
                StrokeLineCap = PenLineCap.Round
            });
        }

        double valSize = Math.Max(11, Math.Round(size * (centerText.Length <= 4 ? 0.24 : centerText.Length <= 7 ? 0.18 : 0.145)));
        grid.Children.Add(new TextBlock
        {
            Text = centerText,
            Foreground = new SolidColorBrush(textColor),
            FontFamily = fontFam,
            FontWeight = FontWeight.Bold,
            FontSize = valSize,
            TextTrimming = TextTrimming.CharacterEllipsis,
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center,
            Margin = new Thickness(stroke * 0.85, 0, stroke * 0.85, 0)
        });
        return grid;
    }

    private bool PreferMph => string.Equals(pack?.Tokens?.SpeedUnit, "mph", StringComparison.OrdinalIgnoreCase);
    private bool PreferCelsius => string.Equals(pack?.Tokens?.TempUnit, "c", StringComparison.OrdinalIgnoreCase);

    private bool ShouldUseMph(string rawKey, string unitOverride)
    {
        if (rawKey is "speed_mph" or "odometer_mi" or "hv.range_mi") return true;
        if (rawKey is "speed_kmh" or "odometer_km" or "hv.range_km") return false;
        if (!string.IsNullOrWhiteSpace(unitOverride))
        {
            string u = unitOverride.Trim().ToLowerInvariant();
            if (u.Contains("mph") || u == "mi") return true;
            if (u.Contains("km")) return false;
        }
        return PreferMph;
    }

    private bool ShouldPackTempUseFahrenheit(string rawKey, string unitOverride) => !PreferCelsius;

    private static bool IsTemperatureKey(string canonicalKey) => canonicalKey is
        "outside_temp" or "outside_temp_f" or "hv.battery_temp_min" or "engine.oil_temp" or "engine.coolant_temp" or "climate.driver_temp" or "climate.passenger_temp";

    private static string NormalizeTempUnitSuffix(string? unitOverride, bool useC)
    {
        string targetDeg = useC ? "\u00B0C" : "\u00B0F";
        string targetLetter = useC ? "C" : "F";
        if (string.IsNullOrWhiteSpace(unitOverride)) return targetDeg;
        string lead = unitOverride.StartsWith(" ", StringComparison.Ordinal) ? " " : "";
        string t = unitOverride.Trim();
        if (t == "\u00B0") return lead + "\u00B0";
        if (t.Equals("\u00B0F", StringComparison.OrdinalIgnoreCase) || t.Equals("\u00B0C", StringComparison.OrdinalIgnoreCase))
            return lead + targetDeg;
        if (t.Equals("F", StringComparison.OrdinalIgnoreCase) || t.Equals("C", StringComparison.OrdinalIgnoreCase))
            return lead + targetLetter;
        if (t.Contains("\u00B0F", StringComparison.OrdinalIgnoreCase) || t.Contains("\u00B0C", StringComparison.OrdinalIgnoreCase))
        {
            string replaced = t.Replace("\u00B0F", targetDeg).Replace("\u00B0f", targetDeg)
                               .Replace("\u00B0C", targetDeg).Replace("\u00B0c", targetDeg);
            return lead + replaced;
        }
        if (!t.Contains('C', StringComparison.OrdinalIgnoreCase) && !t.Contains('F', StringComparison.OrdinalIgnoreCase))
            return lead + t;
        return lead + targetDeg;
    }

    private static string NormalizeTempTemplateOutput(string rendered, bool useC)
    {
        string targetDeg = useC ? "\u00B0C" : "\u00B0F";
        string output = useC
            ? rendered.Replace("\u00B0F", "\u00B0C").Replace("\u00B0f", "\u00B0C").Replace("\u00B0c", "\u00B0C")
            : rendered.Replace("\u00B0C", "\u00B0F").Replace("\u00B0c", "\u00B0F").Replace("\u00B0f", "\u00B0F");
        string dup = targetDeg + targetDeg;
        while (output.Contains(dup, StringComparison.Ordinal))
            output = output.Replace(dup, targetDeg, StringComparison.Ordinal);
        return output;
    }

    private static (double Min, double Max) AlignTempBounds(string canonicalKey, double minV, double maxV, bool useC)
    {
        if (!IsTemperatureKey(canonicalKey) || maxV <= minV) return (minV, maxV);
        double fThreshold = canonicalKey is "climate.driver_temp" or "climate.passenger_temp" ? 42.0
                          : canonicalKey is "engine.oil_temp" or "engine.coolant_temp" ? 180.0
                          : 75.0;
        bool boundsAreF = maxV > fThreshold;
        if (useC && boundsAreF)
            return ((minV - 32.0) * 5.0 / 9.0, (maxV - 32.0) * 5.0 / 9.0);
        if (!useC && !boundsAreF)
            return (minV * 9.0 / 5.0 + 32.0, maxV * 9.0 / 5.0 + 32.0);
        return (minV, maxV);
    }

    private static bool ContainsToken(string? s) =>
        !string.IsNullOrEmpty(s) && s.IndexOf('{') >= 0 && s.IndexOf('}') > s.IndexOf('{');

    private string FormatDynamicText(string? template, string? primaryKey, string? unitOverride, bool blankUsesPrimary)
    {
        string tpl = template ?? "";
        bool hasTemp = !string.IsNullOrWhiteSpace(primaryKey) && IsTemperatureKey(CanonicalSensorKey(primaryKey));
        if (string.IsNullOrWhiteSpace(tpl))
            return blankUsesPrimary && !string.IsNullOrWhiteSpace(primaryKey) ? ResolveSimValue(primaryKey, unitOverride) : "";

        string working = tpl;
        if (working.Contains("{value}", StringComparison.Ordinal) && !string.IsNullOrWhiteSpace(primaryKey))
            working = working.Replace("{value}", ResolveSimValue(primaryKey, unitOverride), StringComparison.Ordinal);

        string result;
        if (!working.Contains('{'))
        {
            result = working;
        }
        else
        {
            var sb = new System.Text.StringBuilder(working.Length + 16);
            int pos = 0;
            while (pos < working.Length)
            {
                int open = working.IndexOf('{', pos);
                if (open < 0) { sb.Append(working, pos, working.Length - pos); break; }
                int close = working.IndexOf('}', open + 1);
                if (close < 0) { sb.Append(working, pos, working.Length - pos); break; }
                sb.Append(working, pos, open - pos);
                string token = working.Substring(open + 1, close - open - 1).Trim();
                if (!string.IsNullOrEmpty(token))
                {
                    string canonTok = CanonicalSensorKey(token);
                    if (IsTemperatureKey(canonTok)) hasTemp = true;
                    bool samePrimary = !string.IsNullOrWhiteSpace(primaryKey)
                        && canonTok == CanonicalSensorKey(primaryKey);
                    sb.Append(ResolveSimValue(token, samePrimary ? unitOverride : null));
                }
                pos = close + 1;
            }
            result = sb.ToString();
        }
        return (hasTemp && !string.IsNullOrEmpty(result)) ? NormalizeTempTemplateOutput(result, PreferCelsius) : result;
    }

    private double DefaultSensorMin(string? key, string? unitOverride)
    {
        string raw = (key ?? "").Trim();
        string k = CanonicalSensorKey(raw);
        if (k == "hv.battery_temp_min") return PreferCelsius ? -20 : 0;
        if (k is "outside_temp" or "outside_temp_f") return PreferCelsius ? -30 : -20;
        if (k is "engine.oil_temp" or "engine.coolant_temp") return PreferCelsius ? 0 : 32;
        if (k is "climate.driver_temp" or "climate.passenger_temp") return PreferCelsius ? 17 : 62;
        if (k is "engine.g_long" or "engine.g_lat") return -2;
        if (k == "steering.angle") return -540;
        return 0;
    }

    private double DefaultSensorMax(string? key, string? unitOverride)
    {
        string raw = (key ?? "").Trim();
        string k = CanonicalSensorKey(raw);
        string u = (unitOverride ?? "").Trim().ToUpperInvariant();
        if (k == "hv.battery_temp_min") return PreferCelsius ? 60 : 140;
        if (k is "outside_temp" or "outside_temp_f") return PreferCelsius ? 50 : 120;
        if (k is "engine.oil_temp" or "engine.coolant_temp") return PreferCelsius ? 150 : 302;
        if (k == "engine.rpm") return 8000;
        if (k == "engine.boost_psi")
        {
            if (u.Contains("BAR", StringComparison.OrdinalIgnoreCase)) return 2.0;
            if (u.Contains("KPA", StringComparison.OrdinalIgnoreCase)) return 180;
            return 25;
        }
        if (k is "engine.power_hp" or "engine.torque_lbft") return 350;
        if (k is "engine.g_long" or "engine.g_lat") return 2;
        if (k == "engine.drive_mode") return 13;
        if (k == "engine.oil_status") return 3;
        if (k == "gear.position") return 7;
        if (k == "fuel.range") return ShouldUseMph(raw, u) ? 600 : 960;
        if (k == "speed") return ShouldUseMph(raw, u) ? 120 : 180;
        if (k == "hv.range") return ShouldUseMph(raw, u) ? 350 : 550;
        if (k == "odometer") return ShouldUseMph(raw, u) ? 100000 : 160000;
        if (k == "charging.remain_min") return 600;
        if (k == "climate.fan_speed") return 8;
        if (k == "climate.auto_level") return 3;
        if (k is "climate.driver_temp" or "climate.passenger_temp") return PreferCelsius ? 27 : 82;
        if (k == "climate.vent_mode") return 10;
        if (k == "audio.volume") return 45;
        if (k == "steering.angle") return 540;
        if (k == "energy.drivetrain_kw") return 250;
        if (k is "energy.climate_kw" or "energy.care_kw") return 10;
        if (k == "energy.electronics_w") return 1500;
        if (k is "hev.average" or "hev.secondary" or "fuel.avg_economy")
        {
            if (u.Contains("L/100", StringComparison.OrdinalIgnoreCase) || u.Contains("L100", StringComparison.OrdinalIgnoreCase)) return 20;
            if (u.Contains("KM/L", StringComparison.OrdinalIgnoreCase) || u.Contains("KML", StringComparison.OrdinalIgnoreCase)) return 30;
            if (u.Contains("MPG", StringComparison.OrdinalIgnoreCase)) return 60;
            return PreferMph ? 60 : 30;
        }
        if (k.StartsWith("tyre.") && k.EndsWith("_psi")) return 60;
        if (k.StartsWith("seat_heat.") || k.StartsWith("seat_vent.")) return 3;
        if (k is "hv.conditioning" or "hv.plug_state" or "map.source") return 2;
        if (k is "media.playing" or "media.has_art" or "audio.muted" or "hv.utility_mode" or "hv.v2l_active" or "engine.running" or "engine.mil" or "fuel.low_warn" or "map.active" or "car.day_mode") return 1;
        if (k.StartsWith("door.") || k.StartsWith("window.") || k.StartsWith("tyre.")) return 1;
        return 100;
    }

    private static string CanonicalSensorKey(string? key) => (key ?? "").Trim() switch
    {
        "hv_soc" => "hv.soc",
        "hv_range" => "hv.range",
        "hv.range_mi" => "hv.range",
        "hv.range_km" => "hv.range",
        "aux12v_soc" => "battery12v.soc",
        "outside_temp_c" => "outside_temp",
        "hv_ready" => "hv.ready",
        "hv_utility_mode" => "hv.utility_mode",
        "gear_park" => "gear.park",
        "driving_restricted" => "driving.restricted",
        "hv.battery_temp_min_f" => "hv.battery_temp_min",
        "hv.battery_temp_min_c" => "hv.battery_temp_min",
        "climate_temp_driver" => "climate.driver_temp",
        "climate_temp_passenger" => "climate.passenger_temp",
        "climate_fan" => "climate.fan_speed",
        "volume" => "audio.volume",
        "speed_mph" => "speed",
        "speed_kmh" => "speed",
        "car.speed" => "speed",
        "odometer_mi" => "odometer",
        "odometer_km" => "odometer",
        "media_title" => "media.title",
        "media_artist" => "media.artist",
        "media_album" => "media.album",
        "media_source" => "media.source",
        "media_state" => "media.state",
        "media_playing" => "media.playing",
        "media_progress" => "media.progress",
        "media_elapsed" => "media.elapsed",
        "media_duration" => "media.duration",
        "media_art" => "media.art",
        var other => other
    };

    private double ParseSimNumeric(string? rawKey, string? unitOverride, out bool valid)
    {
        valid = true;
        string raw = (rawKey ?? "").Trim();
        string k = CanonicalSensorKey(raw);
        string u = (unitOverride ?? "").Trim();
        switch (k)
        {
            case "hv.soc": return sim.HvSoc;
            case "hv.range": return ShouldUseMph(raw, u) ? Math.Round(sim.HvRangeKm * 0.621371) : sim.HvRangeKm;
            case "charging.remain_min": return sim.ChargingRemainMin;
            case "battery12v.soc": return sim.Aux12vSoc;
            case "hv.health": return sim.HvHealth;
            case "hv.battery_temp_min": return PreferCelsius ? sim.HvPackTempC : (sim.HvPackTempC * 9.0 / 5.0 + 32.0);
            case "outside_temp_f":
            case "outside_temp": return PreferCelsius ? (sim.OutsideTempF - 32.0) * 5.0 / 9.0 : sim.OutsideTempF;
            case "gear_speed":
            case "speed": return ShouldUseMph(raw, u) ? sim.SpeedKmh * 0.621371 : sim.SpeedKmh;
            case "odometer": return ShouldUseMph(raw, u) ? sim.OdometerKm * 0.621371 : sim.OdometerKm;
            case "steering.angle": return sim.SteeringAngleDeg;
            case "pedal.accel": return sim.AccelPedal;
            case "brake.pressure": return sim.BrakePressure;
            case "climate.driver_temp": return PreferCelsius ? (sim.ClimateDriverTempF - 32.0) * 5.0 / 9.0 : sim.ClimateDriverTempF;
            case "climate.passenger_temp": return PreferCelsius ? (sim.ClimatePassTempF - 32.0) * 5.0 / 9.0 : sim.ClimatePassTempF;
            case "climate.fan_speed": return sim.ClimateOn ? sim.ClimateFanSpeed : 0;
            case "climate.auto_level": return sim.ClimateAuto ? 1 : 0;
            case "climate.vent_mode": return sim.ClimateVentMode;
            case "climate.on": return sim.ClimateOn ? 1 : 0;
            case "climate.auto": return sim.ClimateAuto ? 1 : 0;
            case "climate.ac": return sim.ClimateAc ? 1 : 0;
            case "climate.heat": return sim.ClimateHeat ? 1 : 0;
            case "climate.recirc": return sim.ClimateRecirc ? 1 : 0;
            case "climate.sync": return sim.ClimateSync ? 1 : 0;
            case "climate.driver_only": return sim.ClimateDriverOnly ? 1 : 0;
            case "climate.front_defrost": return sim.ClimateFrontDefrost ? 1 : 0;
            case "climate.rear_on": return sim.ClimateRearOn ? 1 : 0;
            case "climate.rear_lock": return 0;
            case "climate.air_clean": return 0;
            case "climate.temp_unit": return PreferCelsius ? 0 : 1;
            case "climate.smart_vent": return sim.ClimateSmartVent ? 1 : 0;
            case "climate.auto_defog": return sim.ClimateAutoDefog ? 1 : 0;
            case "climate.after_blow": return sim.ClimateAfterBlow ? 1 : 0;
            case "audio.volume": return sim.AudioVolume;
            case "audio.muted": return sim.AudioMuted ? 1 : 0;
            case "media.playing":
            case "media.has_art": return sim.MediaPlaying ? 1 : 0;
            case "media.progress": return sim.MediaPlaying ? sim.MediaProgress : 0;
            case "door.lock_state":
            case "door.lock.fl":
            case "door.lock.fr":
            case "door.lock.rl":
            case "door.lock.rr": return sim.DoorsLocked ? 1 : 0;
            case "door.any_open": return sim.AnyDoorOpen ? 1 : 0;
            case "door.fl":
            case "door.fr":
            case "door.rl":
            case "door.rr":
            case "window.fl":
            case "window.fr":
            case "window.rl":
            case "window.rr": return 0;
            case "trunk.open":
            case "trunk.ptg_state": return sim.TrunkOpen ? 1 : 0;
            case "charge_door.open": return 0;
            case "hood.open": return sim.HoodOpen ? 1 : 0;
            case "sunroof.open": return sim.SunroofOpen ? 1 : 0;
            case "tyre.fl_status":
            case "tyre.fr_status":
            case "tyre.rl_status":
            case "tyre.rr_status": return 0;
            case "tyre.fl_psi":
            case "tyre.fr_psi":
            case "tyre.rl_psi":
            case "tyre.rr_psi": return 36;
            case "energy.drivetrain_kw": return 12.4;
            case "energy.climate_kw": return 1.1;
            case "energy.electronics_w": return 340;
            case "energy.care_kw": return 0.0;
            case "hev.average": return ConvertHevSimValue(sim.HevAverageMpg, u);
            case "hev.secondary": return ConvertHevSimValue(sim.HevSecondaryMpg, u);
            case "engine.rpm": return !sim.EngineRunning ? 0 : (sim.InPark ? 850 : 2450);
            case "engine.oil_temp": return PreferCelsius ? sim.EngineOilTempC : (sim.EngineOilTempC * 9.0 / 5.0 + 32.0);
            case "engine.coolant_temp": return PreferCelsius ? sim.EngineCoolantTempC : (sim.EngineCoolantTempC * 9.0 / 5.0 + 32.0);
            case "engine.boost_psi": return ConvertBoostSimValue(!sim.EngineRunning ? 0.0 : (sim.InPark ? 0.0 : 11.4), u);
            case "engine.power_hp": return !sim.EngineRunning ? 0 : (sim.InPark ? 18 : 165);
            case "engine.torque_lbft": return !sim.EngineRunning ? 0 : (sim.InPark ? 22 : 215);
            case "engine.g_long": return sim.InPark ? 0.0 : 0.24;
            case "engine.g_lat": return sim.InPark ? 0.0 : 0.24;
            case "engine.drive_mode": return ResolveDriveModeId(sim.EngineDriveMode);
            case "engine.running": return sim.EngineRunning ? 1 : 0;
            case "engine.mil": return sim.EngineMil ? 1 : 0;
            case "engine.oil_status": return sim.EngineOilStatus;
            case "fuel.level": return sim.FuelLevelPct;
            case "fuel.disp_level": return sim.FuelLevelPct;
            case "fuel.range": return ShouldUseMph(raw, u) ? Math.Round(sim.FuelRangeKm * 0.621371) : sim.FuelRangeKm;
            case "fuel.avg_economy": return ConvertHevSimValue(sim.FuelAvgEconomyMpg, u);
            case "fuel.low_warn": return sim.FuelLowWarn ? 1 : 0;
            case "gear.position": return sim.InPark ? 0 : 5;
            case "seat_heat.driver": return sim.DriverSeatHeat;
            case "seat_heat.passenger": return sim.PassengerSeatHeat;
            case "seat_heat.rear_left": return sim.RearLeftSeatHeat;
            case "seat_heat.rear_right": return sim.RearRightSeatHeat;
            case "seat_vent.driver": return sim.DriverSeatVent;
            case "seat_vent.passenger": return sim.PassengerSeatVent;
            case "seat_state.driver": return sim.DriverSeatHeat > 0 ? (sim.DriverSeatHeat + 5) : (sim.DriverSeatVent > 0 ? (sim.DriverSeatVent + 2) : 2);
            case "seat_state.passenger": return sim.PassengerSeatHeat > 0 ? (sim.PassengerSeatHeat + 5) : (sim.PassengerSeatVent > 0 ? (sim.PassengerSeatVent + 2) : 2);
            case "seat_state.rear_left": return sim.RearLeftSeatHeat > 0 ? (sim.RearLeftSeatHeat + 5) : 2;
            case "seat_state.rear_right": return sim.RearRightSeatHeat > 0 ? (sim.RearRightSeatHeat + 5) : 2;
            case "wheel_heat": return sim.WheelHeat ? 1 : 0;
            case "defogger": return sim.Defogger ? 1 : 0;
            case "charging": return sim.Charging ? 1 : 0;
            case "hv.plug_state": return sim.Charging ? 1 : 0;
            case "hv.v2l_active": return 0;
            case "hv.utility_mode": return sim.UtilityMode ? 1 : 0;
            case "hv.ready": return sim.Ready ? 1 : 0;
            case "hv.conditioning": return 2;
            case "hv.conditioning_active": return sim.ConditioningActive ? 1 : 0;
            case "gear.park": return sim.InPark ? 1 : 0;
            case "parking_brake": return sim.ParkingBrake ? 1 : 0;
            case "guide_lines": return 1;
            case "moving": return !sim.InPark && sim.SpeedKmh > 0 ? 1 : 0;
            case "driving.restricted": return sim.DrivingRestricted ? 1 : 0;
            case "battery12v.saver": return sim.Battery12vSaver;
            case "map.active": return IsSimMapActive ? 1 : 0;
            case "car.day_mode": return sim.DayMode ? 1 : 0;
            default: valid = false; return 0;
        }
    }

    private static int ResolveDriveModeId(string? mode) => (mode ?? "").Trim().ToUpperInvariant() switch
    {
        "NORMAL" => 0,
        "SPORT" => 1,
        "ECO" => 2,
        "SMART" => 3,
        "CUSTOM 1" or "CUSTOM" or "N CUSTOM" => 4,
        "MY DRIVE" => 5,
        "N" => 6,
        "CUSTOM 2" or "N CUSTOM 2" => 13,
        _ => 0
    };

    private static double ConvertBoostSimValue(double boostPsi, string? unitOverride)
    {
        string u = (unitOverride ?? "").Trim();
        if (u.Contains("bar", StringComparison.OrdinalIgnoreCase)) return boostPsi * 0.0689476;
        if (u.Contains("kpa", StringComparison.OrdinalIgnoreCase)) return boostPsi * 6.894757;
        return boostPsi;
    }

    private static string FormatBoostSimValue(double boostPsi, string? unitOverride)
    {
        string u = (unitOverride ?? "").Trim();
        if (u.Contains("bar", StringComparison.OrdinalIgnoreCase))
            return $"{(boostPsi * 0.0689476).ToString("0.00", CultureInfo.InvariantCulture)} bar";
        if (u.Contains("kpa", StringComparison.OrdinalIgnoreCase))
            return $"{(boostPsi * 6.894757).ToString("0.0", CultureInfo.InvariantCulture)} kPa";
        return $"{boostPsi.ToString("0.0", CultureInfo.InvariantCulture)} {(string.IsNullOrEmpty(u) ? "psi" : u)}";
    }

    private double ConvertHevSimValue(double baseMpg, string? unitOverride)
    {
        string u = (unitOverride ?? "").Trim();
        if (u.Contains("l/100", StringComparison.OrdinalIgnoreCase) || u.Contains("l100", StringComparison.OrdinalIgnoreCase))
            return baseMpg > 0.01 ? 235.21458 / baseMpg : 0;
        if (u.Contains("km/l", StringComparison.OrdinalIgnoreCase) || u.Contains("kml", StringComparison.OrdinalIgnoreCase))
            return baseMpg * 0.425144;
        if (u.Contains("mpg", StringComparison.OrdinalIgnoreCase))
            return baseMpg;
        return PreferMph ? baseMpg : baseMpg * 0.425144;
    }

    private string FormatHevSimValue(double baseMpg, string? unitOverride)
    {
        string u = (unitOverride ?? "").Trim();
        if (u.Contains("l/100", StringComparison.OrdinalIgnoreCase) || u.Contains("l100", StringComparison.OrdinalIgnoreCase))
            return baseMpg > 0.01 ? $"{235.21458 / baseMpg:0.0} L/100km" : "--";
        if (u.Contains("km/l", StringComparison.OrdinalIgnoreCase) || u.Contains("kml", StringComparison.OrdinalIgnoreCase))
            return $"{baseMpg * 0.425144:0.0} km/L";
        if (u.Contains("mpg", StringComparison.OrdinalIgnoreCase))
            return $"{baseMpg:0.0} MPG";
        if (!string.IsNullOrEmpty(u))
            return $"{baseMpg:0.0} {u}";
        return PreferMph ? $"{baseMpg:0.0} MPG" : $"{baseMpg * 0.425144:0.0} km/L";
    }

    private static string FormatLevel(int level) => level <= 0 ? "OFF" : level == 1 ? "LOW" : level == 2 ? "MED" : "HIGH";

    private string FormatSimClimateTemp(double tempF, string? unitOverride)
    {
        bool useC = PreferCelsius;
        string suffix = NormalizeTempUnitSuffix(unitOverride, useC);
        return useC ? $"{Math.Round((tempF - 32.0) * 5.0 / 9.0):0}{suffix}" : $"{Math.Round(tempF):0}{suffix}";
    }

    private string ResolveSimValue(string? key, string? unitOverride = null)
    {
        string rawKey = (key ?? "").Trim();
        string k = CanonicalSensorKey(rawKey);
        string u = (unitOverride ?? "").Trim();
        return k switch
        {
            "hv.soc" => $"{sim.HvSoc:0}{(string.IsNullOrEmpty(u) ? "%" : u)}",
            "hv.range" => ShouldUseMph(rawKey, u)
                ? $"{Math.Round(sim.HvRangeKm * 0.621371):0} {(string.IsNullOrEmpty(u) ? "mi" : u)}"
                : $"{sim.HvRangeKm:0} {(string.IsNullOrEmpty(u) ? "km" : u)}",
            "charging.remain_min" => sim.ChargingRemainMin > 0 ? $"{sim.ChargingRemainMin}{(string.IsNullOrEmpty(u) ? "m" : u)}" : "--",
            "battery12v.soc" => $"{sim.Aux12vSoc:0}{(string.IsNullOrEmpty(u) ? "%" : u)}",
            "hv.health" => $"{sim.HvHealth}{u}",
            "hv.battery_temp_min" => PreferCelsius
                ? $"{sim.HvPackTempC:0}{NormalizeTempUnitSuffix(unitOverride, true)}"
                : $"{sim.HvPackTempC * 9.0 / 5.0 + 32.0:0}{NormalizeTempUnitSuffix(unitOverride, false)}",
            "outside_temp_f" or "outside_temp" => PreferCelsius
                ? $"{(sim.OutsideTempF - 32.0) * 5.0 / 9.0:0}{NormalizeTempUnitSuffix(unitOverride, true)}"
                : $"{sim.OutsideTempF:0}{NormalizeTempUnitSuffix(unitOverride, false)}",
            "speed" => ShouldUseMph(rawKey, u)
                ? $"{sim.SpeedKmh * 0.621371:0} {(string.IsNullOrEmpty(u) ? "mph" : u)}"
                : $"{sim.SpeedKmh} {(string.IsNullOrEmpty(u) ? "km/h" : u)}",
            "odometer" => ShouldUseMph(rawKey, u)
                ? $"{sim.OdometerKm * 0.621371:0} {(string.IsNullOrEmpty(u) ? "mi" : u)}"
                : $"{sim.OdometerKm} {(string.IsNullOrEmpty(u) ? "km" : u)}",
            "gear_speed" => sim.InPark ? "PARK" : (sim.SpeedKmh > 0 ? (ShouldUseMph(rawKey, u) ? $"{sim.SpeedKmh * 0.621371:0} mph" : $"{sim.SpeedKmh} km/h") : "DRIVE"),
            "gear.park" => sim.InPark ? "PARK" : "DRIVE",
            "parking_brake" => sim.ParkingBrake ? "EPB ON" : "RELEASED",
            "moving" => (!sim.InPark && sim.SpeedKmh > 0) ? "MOVING" : "STOPPED",
            "charging" => sim.Charging ? "CHARGING" : "IDLE",
            "hv.plug_state" => sim.Charging ? "PLUGGED" : "UNPLUGGED",
            "hv.v2l_active" => "OFF",
            "hv.utility_mode" => sim.UtilityMode ? "ON" : "OFF",
            "hv.ready" => sim.Ready ? "READY" : "STANDBY",
            "hv.conditioning" => "ON",
            "hv.conditioning_active" => sim.ConditioningActive ? "HEATING" : "IDLE",
            "conditioning.state" => sim.ConditioningState,
            "driving.restricted" => sim.DrivingRestricted ? "LOCKED" : "OPEN",
            "wheel_heat" => sim.WheelHeat ? "ON" : "OFF",
            "defogger" => sim.Defogger ? "ON" : "OFF",
            "climate.on" => sim.ClimateOn ? "ON" : "OFF",
            "climate.auto" => sim.ClimateAuto ? "ON" : "OFF",
            "climate.ac" => sim.ClimateAc ? "ON" : "OFF",
            "climate.heat" => sim.ClimateHeat ? "ON" : "OFF",
            "climate.temp_unit" => PreferCelsius ? "C" : "F",
            "climate.driver_temp" => FormatSimClimateTemp(sim.ClimateDriverTempF, unitOverride),
            "climate.passenger_temp" => FormatSimClimateTemp(sim.ClimatePassTempF, unitOverride),
            "climate.fan_speed" => string.IsNullOrEmpty(u) ? (sim.ClimateFanSpeed <= 0 ? "OFF" : $"LVL {sim.ClimateFanSpeed}") : $"{sim.ClimateFanSpeed}{u}",
            "audio.volume" => $"{sim.AudioVolume}{u}",
            "audio.muted" => sim.AudioMuted ? "MUTED" : "ACTIVE",
            "media.playing" => sim.MediaPlaying ? "PLAYING" : "PAUSED",
            "media.state" => sim.MediaPlaying ? "PLAYING" : "PAUSED",
            "media.title" => sim.MediaPlaying ? sim.MediaTitle : "Not Playing",
            "media.artist" => sim.MediaPlaying ? sim.MediaArtist : "Tap to open media",
            "media.album" => sim.MediaPlaying ? sim.MediaAlbum : "",
            "media.source" => sim.MediaPlaying ? sim.MediaSource : "Media",
            "media.progress" => $"{(sim.MediaPlaying ? sim.MediaProgress : 0):0}{(string.IsNullOrEmpty(u) ? "%" : u)}",
            "media.elapsed" => sim.MediaPlaying ? sim.MediaElapsed : "0:00",
            "media.duration" => sim.MediaPlaying ? sim.MediaDuration : "--:--",
            "media.has_art" => sim.MediaPlaying ? "1" : "0",
            "door.lock_state" or "door.lock.fl" or "door.lock.fr" or "door.lock.rl" or "door.lock.rr" => sim.DoorsLocked ? "LOCKED" : "UNLOCKED",
            "door.any_open" => sim.AnyDoorOpen ? "DOOR OPEN" : "ALL CLOSED",
            "trunk.open" or "trunk.ptg_state" => sim.TrunkOpen ? "OPEN" : "CLOSED",
            "charge_door.open" => "CLOSED",
            "hood.open" => sim.HoodOpen ? "OPEN" : "CLOSED",
            "sunroof.open" => sim.SunroofOpen ? "OPEN" : "CLOSED",
            "tyre.fl_status" or "tyre.fr_status" or "tyre.rl_status" or "tyre.rr_status" => "OK",
            "tyre.fl_psi" or "tyre.fr_psi" or "tyre.rl_psi" or "tyre.rr_psi" => $"36 {(string.IsNullOrEmpty(u) ? "psi" : u)}",
            "energy.drivetrain_kw" => $"12.4 {(string.IsNullOrEmpty(u) ? "kW" : u)}",
            "energy.climate_kw" => $"1.1 {(string.IsNullOrEmpty(u) ? "kW" : u)}",
            "energy.electronics_w" => $"340 {(string.IsNullOrEmpty(u) ? "W" : u)}",
            "energy.care_kw" => $"0 {(string.IsNullOrEmpty(u) ? "kW" : u)}",
            "hev.average" => FormatHevSimValue(sim.HevAverageMpg, unitOverride),
            "hev.secondary" => FormatHevSimValue(sim.HevSecondaryMpg, unitOverride),
            "hev.secondary_label" => sim.HevSecondaryLabel,
            "hev.unit" => PreferMph ? "MPG_US" : "km/L",
            "engine.rpm" => $"{(!sim.EngineRunning ? 0 : (sim.InPark ? 850 : 2450)):0} {(string.IsNullOrEmpty(u) ? "rpm" : u)}",
            "engine.oil_temp" => PreferCelsius
                ? $"{sim.EngineOilTempC:0}{NormalizeTempUnitSuffix(unitOverride, true)}"
                : $"{sim.EngineOilTempC * 9.0 / 5.0 + 32.0:0}{NormalizeTempUnitSuffix(unitOverride, false)}",
            "engine.coolant_temp" => PreferCelsius
                ? $"{sim.EngineCoolantTempC:0}{NormalizeTempUnitSuffix(unitOverride, true)}"
                : $"{sim.EngineCoolantTempC * 9.0 / 5.0 + 32.0:0}{NormalizeTempUnitSuffix(unitOverride, false)}",
            "engine.boost_psi" => FormatBoostSimValue(!sim.EngineRunning ? 0.0 : (sim.InPark ? 0.0 : 11.4), unitOverride),
            "engine.power_hp" => $"{(!sim.EngineRunning ? 0 : (sim.InPark ? 18 : 165)):0} {(string.IsNullOrEmpty(u) ? "hp" : u)}",
            "engine.torque_lbft" => $"{(!sim.EngineRunning ? 0 : (sim.InPark ? 22 : 215)):0} {(string.IsNullOrEmpty(u) ? "lb-ft" : u)}",
            "engine.g_long" => $"{(sim.InPark ? 0.0 : 0.24).ToString("0.00", CultureInfo.InvariantCulture)} {(string.IsNullOrEmpty(u) ? "G" : u)}",
            "engine.g_lat" => $"{(sim.InPark ? 0.0 : 0.24).ToString("0.00", CultureInfo.InvariantCulture)} {(string.IsNullOrEmpty(u) ? "G" : u)}",
            "engine.drive_mode" => string.IsNullOrEmpty(u) ? sim.EngineDriveMode : $"{sim.EngineDriveMode} {u}",
            "engine.running" => sim.EngineRunning ? "RUNNING" : "OFF",
            "engine.mil" => sim.EngineMil ? "CHECK ENG" : "OK",
            "engine.oil_status" => $"{sim.EngineOilStatus}{u}",
            "fuel.level" => $"{sim.FuelLevelPct:0}{(string.IsNullOrEmpty(u) ? "%" : u)}",
            "fuel.disp_level" => $"{sim.FuelLevelPct:0}{u}",
            "fuel.range" => ShouldUseMph(rawKey, u)
                ? $"{Math.Round(sim.FuelRangeKm * 0.621371):0} {(string.IsNullOrEmpty(u) ? "mi" : u)}"
                : $"{sim.FuelRangeKm:0} {(string.IsNullOrEmpty(u) ? "km" : u)}",
            "fuel.avg_economy" => FormatHevSimValue(sim.FuelAvgEconomyMpg, unitOverride),
            "fuel.low_warn" => sim.FuelLowWarn ? "LOW" : "OK",
            "gear.position" => sim.InPark ? "P" : "D",
            "profile.name" => "Driver 1",
            "seat_heat.driver" => string.IsNullOrEmpty(u) ? FormatLevel(sim.DriverSeatHeat) : $"{sim.DriverSeatHeat}{u}",
            "seat_heat.passenger" => string.IsNullOrEmpty(u) ? FormatLevel(sim.PassengerSeatHeat) : $"{sim.PassengerSeatHeat}{u}",
            "seat_heat.rear_left" => string.IsNullOrEmpty(u) ? FormatLevel(sim.RearLeftSeatHeat) : $"{sim.RearLeftSeatHeat}{u}",
            "seat_heat.rear_right" => string.IsNullOrEmpty(u) ? FormatLevel(sim.RearRightSeatHeat) : $"{sim.RearRightSeatHeat}{u}",
            "seat_vent.driver" => string.IsNullOrEmpty(u) ? FormatLevel(sim.DriverSeatVent) : $"{sim.DriverSeatVent}{u}",
            "seat_vent.passenger" => string.IsNullOrEmpty(u) ? FormatLevel(sim.PassengerSeatVent) : $"{sim.PassengerSeatVent}{u}",
            "seat_state.driver" => $"{(sim.DriverSeatHeat > 0 ? sim.DriverSeatHeat + 5 : sim.DriverSeatVent > 0 ? sim.DriverSeatVent + 2 : 2)}{u}",
            "seat_state.passenger" => $"{(sim.PassengerSeatHeat > 0 ? sim.PassengerSeatHeat + 5 : sim.PassengerSeatVent > 0 ? sim.PassengerSeatVent + 2 : 2)}{u}",
            "seat_state.rear_left" => $"{(sim.RearLeftSeatHeat > 0 ? sim.RearLeftSeatHeat + 5 : 2)}{u}",
            "seat_state.rear_right" => $"{(sim.RearRightSeatHeat > 0 ? sim.RearRightSeatHeat + 5 : 2)}{u}",
            "map.active" => IsSimMapActive ? "ACTIVE" : "OFF",
            "map.source" => EffectiveSimMapSource,
            "car.day_mode" => sim.DayMode ? "DAY" : "NIGHT",
            _ => "OK"
        };
    }

    private static void ApplyOpacity(Control el, WidgetStyleModel? st, double multiplier = 1.0)
    {
        double baseOp = (st?.Opacity is >= 0 and < 1) ? Math.Clamp(st.Opacity.Value, 0.0, 1.0) : 1.0;
        double finalOp = Math.Clamp(baseOp * multiplier, 0.0, 1.0);
        if (finalOp < 0.999) el.Opacity = finalOp;
    }

    private static FontWeight ResolveFontWeight(string? fw, bool defaultBold)
    {
        if (string.Equals(fw, "normal", StringComparison.OrdinalIgnoreCase)) return FontWeight.Normal;
        if (string.Equals(fw, "bold", StringComparison.OrdinalIgnoreCase)) return FontWeight.Bold;
        return defaultBold ? FontWeight.Bold : FontWeight.Normal;
    }

    private static HorizontalAlignment ResolveTextAlignment(string? align, HorizontalAlignment fallback) => (align ?? "").ToLowerInvariant() switch
    {
        "center" => HorizontalAlignment.Center,
        "right" => HorizontalAlignment.Right,
        "left" => HorizontalAlignment.Left,
        _ => fallback
    };

    private static TextAlignment ToTextAlignment(string? align) => (align ?? "").ToLowerInvariant() switch
    {
        "center" => TextAlignment.Center,
        "right" => TextAlignment.Right,
        _ => TextAlignment.Left
    };

    private static VerticalAlignment ResolveVerticalAlignment(string? align, VerticalAlignment fallback) => (align ?? "").ToLowerInvariant() switch
    {
        "top" => VerticalAlignment.Top,
        "bottom" => VerticalAlignment.Bottom,
        "center" => VerticalAlignment.Center,
        _ => fallback
    };

    public static LinearGradientBrush CreateAndroidMatchedGradient(Color startColor, Color endColor, int angleDeg)
    {
        int norm = ((angleDeg % 360) + 360) % 360;
        Point startPt, endPt;
        if (norm < 23 || norm >= 338) { startPt = new Point(0, 0.5); endPt = new Point(1, 0.5); }
        else if (norm < 68)           { startPt = new Point(0, 1);   endPt = new Point(1, 0); }
        else if (norm < 113)          { startPt = new Point(0.5, 1); endPt = new Point(0.5, 0); }
        else if (norm < 158)          { startPt = new Point(1, 1);   endPt = new Point(0, 0); }
        else if (norm < 203)          { startPt = new Point(1, 0.5); endPt = new Point(0, 0.5); }
        else if (norm < 248)          { startPt = new Point(1, 0);   endPt = new Point(0, 1); }
        else if (norm < 293)          { startPt = new Point(0.5, 0); endPt = new Point(0.5, 1); }
        else                          { startPt = new Point(0, 0);   endPt = new Point(1, 1); }
        return new LinearGradientBrush
        {
            StartPoint = new RelativePoint(startPt, RelativeUnit.Relative),
            EndPoint = new RelativePoint(endPt, RelativeUnit.Relative),
            GradientStops = new GradientStops { new GradientStop(startColor, 0), new GradientStop(endColor, 1) }
        };
    }

    private Border BuildStyledBorder(LayoutNodeModel node, Rect rect, WidgetStyleModel? styleOverride = null)
    {
        var s = styleOverride ?? GetEffectiveStyle(node);
        Color bgStart = ParseColor(s?.BgColor, Color.FromArgb(208, 18, 26, 38));
        IBrush bgBrush = bgStart != Colors.Transparent && !string.IsNullOrWhiteSpace(s?.BgEndColor)
            ? CreateAndroidMatchedGradient(bgStart, ParseColor(s!.BgEndColor, bgStart), s.GradientAngle ?? 135)
            : new SolidColorBrush(bgStart);
        int bWidth = (s?.BorderWidthPx ?? 2) > 0 ? Math.Max(1, (int)Smin(s?.BorderWidthPx ?? 2)) : 0;
        int defaultRadius = (!node.IsPanel && string.Equals(node.Kind, "action_pill", StringComparison.OrdinalIgnoreCase))
            ? 999
            : (pack?.Tokens?.CornerRadiusPx ?? 20);
        double resolvedRadius = Math.Min(Smin(s?.CornerRadiusPx ?? defaultRadius), Math.Min(rect.Width, rect.Height) * 0.5);
        return new Border
        {
            Width = rect.Width,
            Height = rect.Height,
            Background = bgBrush,
            BorderBrush = new SolidColorBrush(ParseColor(s?.BorderColor, Color.FromArgb(70, 86, 139, 181))),
            BorderThickness = new Thickness(bWidth),
            CornerRadius = new CornerRadius(resolvedRadius),
            Tag = node
        };
    }

    private bool IsNodeOrAncestorHiddenByRule(LayoutNodeModel? node)
    {
        var cur = node;
        while (cur != null)
        {
            if (hiddenByRuleNodes.Contains(cur)) return true;
            parentMap.TryGetValue(cur, out cur);
        }
        return false;
    }

    private void DrawSelectionAdorner()
    {
        selectionOverlay.Children.Clear();
        if (selectedNode == null || !nodeRects.TryGetValue(selectedNode, out Rect r)) return;

        bool isGhostHidden = IsNodeOrAncestorHiddenByRule(selectedNode);
        Color strokeColor = isGhostHidden ? Color.FromRgb(245, 158, 11) : Color.FromRgb(56, 189, 248);

        var box = new Rectangle
        {
            Width = r.Width,
            Height = r.Height,
            Stroke = new SolidColorBrush(strokeColor),
            StrokeThickness = 3,
            StrokeDashArray = isGhostHidden
                ? new Avalonia.Collections.AvaloniaList<double> { 8, 5 }
                : new Avalonia.Collections.AvaloniaList<double> { 6, 4 },
            Fill = isGhostHidden ? new SolidColorBrush(Color.FromArgb(24, 245, 158, 11)) : null,
            IsHitTestVisible = false
        };
        Canvas.SetLeft(box, r.X);
        Canvas.SetTop(box, r.Y + windowTopOffset);
        selectionOverlay.Children.Add(box);

        if (isGhostHidden)
        {
            string tagLabel = IsCollapseHideMode(selectedNode) ? "[Collapsed by rule]" : "[Hidden by rule]";
            var badge = new Border
            {
                Background = new SolidColorBrush(Color.FromArgb(230, 120, 53, 15)),
                BorderBrush = new SolidColorBrush(Color.FromRgb(245, 158, 11)),
                BorderThickness = new Thickness(1.5),
                CornerRadius = new CornerRadius(6),
                Padding = new Thickness(8, 2),
                IsHitTestVisible = false,
                Child = new TextBlock
                {
                    Text = tagLabel,
                    Foreground = new SolidColorBrush(Color.FromRgb(254, 243, 199)),
                    FontSize = 14,
                    FontWeight = FontWeight.Bold
                }
            };
            Canvas.SetLeft(badge, Math.Max(4, r.X + 6));
            Canvas.SetTop(badge, Math.Max(windowTopOffset + 4, r.Y + windowTopOffset + 6));
            selectionOverlay.Children.Add(badge);
        }

        if (parentMap.TryGetValue(selectedNode, out var par) && par?.Layout == "freeform")
        {
            var handle = new Rectangle
            {
                Width = 18,
                Height = 18,
                Fill = new SolidColorBrush(Color.FromRgb(56, 189, 248)),
                Stroke = Brushes.White,
                StrokeThickness = 2,
                Cursor = new Cursor(StandardCursorType.BottomRightCorner)
            };
            Canvas.SetLeft(handle, r.Right - 9);
            Canvas.SetTop(handle, r.Bottom + windowTopOffset - 9);
            handle.PointerPressed += (_, e) =>
            {
                e.Handled = true;
                var targetNode = selectedNode;
                if (!IsFocused) Focus();
                if (targetNode != null) BeginFreeformDrag(targetNode, 1, e.GetPosition(layoutLayer), e.Pointer);
            };
            selectionOverlay.Children.Add(handle);
        }
    }

    private void OnLayoutPointerPressed(object? sender, PointerPressedEventArgs e)
    {
        if (!e.GetCurrentPoint(layoutLayer).Properties.IsLeftButtonPressed) return;
        LayoutNodeModel? hit = (e.Source is Control c) ? FindNodeTag(c) : null;
        if (!IsFocused) Focus();
        if (hit != null)
        {
            selectedNode = hit;
            NodeSelected?.Invoke(hit);
            DrawSelectionAdorner();
            if (parentMap.TryGetValue(hit, out var par) && par?.Layout == "freeform")
                BeginFreeformDrag(hit, 0, e.GetPosition(layoutLayer), e.Pointer);
        }
    }

    private void BeginFreeformDrag(LayoutNodeModel node, int mode, Point pos, IPointer? pointer)
    {
        if (!nodeRects.TryGetValue(node, out Rect r)) return;
        if (!parentMap.TryGetValue(node, out var par) || par?.Layout != "freeform") return;

        double sx = Math.Max(0.1, scaleX);
        double sy = Math.Max(0.1, scaleY);
        Rect pInner = panelInnerRects.TryGetValue(par, out Rect pi)
            ? pi
            : new Rect(0, 0, (pack?.ReferenceWidth ?? 1920) * sx, (pack?.ReferenceHeight ?? 720) * sy);

        double startRefX, startRefY, startRefW, startRefH;
        if (node.Bounds is { Length: >= 4 })
        {
            startRefX = node.Bounds[0];
            startRefY = node.Bounds[1];
            startRefW = Math.Max(20, node.Bounds[2]);
            startRefH = Math.Max(20, node.Bounds[3]);
        }
        else
        {
            int[] m = NormalizeInsets(node.MarginPx);
            startRefX = (r.X - pInner.X - Sx(m[0])) / sx;
            startRefY = (r.Y - pInner.Y - Sy(m[1])) / sy;
            startRefW = Math.Max(20, r.Width / sx);
            startRefH = Math.Max(20, r.Height / sy);
        }

        dragNode = node;
        dragParent = par;
        dragMode = mode;
        dragThresholdMet = false;
        dragStartCanvas = pos;
        dragStartLocalRefRect = new Rect(startRefX, startRefY, startRefW, startRefH);
        dragParentInnerRefSize = new Size(Math.Max(20, pInner.Width / sx), Math.Max(20, pInner.Height / sy));
        pointer?.Capture(stageHost);
    }

    private void OnStagePointerMoved(object? sender, PointerEventArgs e)
    {
        if (dragNode == null) return;
        ApplyFreeformDragMove(e.GetPosition(layoutLayer));
    }

    private void ApplyFreeformDragMove(Point cur)
    {
        if (dragNode == null) return;
        double rawDx = cur.X - dragStartCanvas.X;
        double rawDy = cur.Y - dragStartCanvas.Y;
        if (!dragThresholdMet)
        {
            if (Math.Abs(rawDx) < DragStartDeadzonePx && Math.Abs(rawDy) < DragStartDeadzonePx) return;
            dragThresholdMet = true;
        }

        double dx = rawDx / Math.Max(0.1, scaleX);
        double dy = rawDy / Math.Max(0.1, scaleY);
        double startRefX = dragStartLocalRefRect.X, startRefY = dragStartLocalRefRect.Y;
        double startRefW = dragStartLocalRefRect.Width, startRefH = dragStartLocalRefRect.Height;

        int[] m = NormalizeInsets(dragNode.MarginPx);
        double maxRefX = Math.Max(0, dragParentInnerRefSize.Width - startRefW - m[0] - m[2]);
        double maxRefY = Math.Max(0, dragParentInnerRefSize.Height - startRefH - m[1] - m[3]);

        dragNode.Bounds ??= new double[] { startRefX, startRefY, startRefW, startRefH };
        if (dragMode == 0)
        {
            dragNode.Bounds[0] = Math.Round(Math.Clamp(startRefX + dx, 0, maxRefX));
            dragNode.Bounds[1] = Math.Round(Math.Clamp(startRefY + dy, 0, maxRefY));
        }
        else
        {
            double newW = Math.Round(Math.Max(20, startRefW + dx));
            double newH = Math.Round(Math.Max(20, startRefH + dy));
            dragNode.Bounds[2] = newW;
            dragNode.Bounds[3] = newH;
            if (dragNode.Width.HasValue) dragNode.Width = (int)newW;
            if (dragNode.Height.HasValue) dragNode.Height = (int)newH;
        }
        RebuildScene();
    }

    private void OnStagePointerReleased(object? sender, PointerReleasedEventArgs e)
    {
        e.Pointer.Capture(null);
        EndFreeformDrag();
    }

    private bool EndFreeformDrag()
    {
        if (dragNode == null) return false;
        bool mutated = dragThresholdMet;
        dragNode = null;
        dragParent = null;
        dragThresholdMet = false;
        if (mutated) PackMutated?.Invoke();
        return mutated;
    }

    public bool SimulateFreeformInteractionForTest(LayoutNodeModel node, int mode, double stageDeltaX, double stageDeltaY)
    {
        if (!nodeRects.TryGetValue(node, out Rect r)) return false;
        Point start = new(r.X + r.Width * 0.5, r.Y + r.Height * 0.5);
        BeginFreeformDrag(node, mode, start, null);
        ApplyFreeformDragMove(new Point(start.X + stageDeltaX, start.Y + stageDeltaY));
        return EndFreeformDrag();
    }

    private static LayoutNodeModel? FindNodeTag(Control? c)
    {
        StyledElement? cur = c;
        while (cur != null)
        {
            if (cur is Control ctrl && ctrl.Tag is LayoutNodeModel m) return m;
            cur = cur.Parent;
        }
        return null;
    }

    private static LayoutNodeModel? FindFirstPager(LayoutNodeModel? root)
    {
        if (root == null) return null;
        if (root.Layout == "pager") return root;
        if (root.Children == null) return null;
        foreach (var ch in root.Children)
        {
            var found = FindFirstPager(ch);
            if (found != null) return found;
        }
        return null;
    }

    private static bool IsIndicatorDisabled(string? mode) =>
        string.Equals(mode, "none", StringComparison.OrdinalIgnoreCase)
        || string.Equals(mode, "hidden", StringComparison.OrdinalIgnoreCase)
        || string.Equals(mode, "off", StringComparison.OrdinalIgnoreCase);

    private static IndicatorStyleModel ResolveEffectiveIndicator(LayoutNodeModel node)
    {
        var raw = node.Indicator;
        var st = node.Style;
        var resolved = new IndicatorStyleModel
        {
            Mode = !string.IsNullOrWhiteSpace(raw?.Mode) ? raw!.Mode!.Trim().ToLowerInvariant() : "pills",
            Align = !string.IsNullOrWhiteSpace(raw?.Align) ? raw!.Align!.Trim().ToLowerInvariant()
                  : (!string.IsNullOrWhiteSpace(st?.TextAlign) ? st!.TextAlign!.Trim().ToLowerInvariant() : "center"),
            ActiveFillColor = raw?.ActiveFillColor,
            InactiveFillColor = raw?.InactiveFillColor,
            ActiveBorderColor = raw?.ActiveBorderColor,
            InactiveBorderColor = raw?.InactiveBorderColor,
            ActiveTextColor = raw?.ActiveTextColor,
            InactiveTextColor = raw?.InactiveTextColor,
            FontFamily = !string.IsNullOrWhiteSpace(raw?.FontFamily) ? raw!.FontFamily : st?.FontFamily,
            FontWeight = !string.IsNullOrWhiteSpace(raw?.FontWeight) ? raw!.FontWeight : "bold",
            FontItalic = raw?.FontItalic ?? false,
            TextSizePx = raw?.TextSizePx is > 0 ? raw.TextSizePx.Value : 13,
            CornerRadiusPx = raw?.CornerRadiusPx is >= 0 ? raw.CornerRadiusPx.Value : 12,
            BorderWidthPx = raw?.BorderWidthPx is >= 0 ? raw.BorderWidthPx.Value : 1,
            GapPx = raw?.GapPx is >= 0 ? raw.GapPx.Value : 10,
            PadXPx = raw?.PadXPx is >= 0 ? raw.PadXPx.Value : 14,
            PadYPx = raw?.PadYPx is >= 0 ? raw.PadYPx.Value : 4,
            DotWidthPx = raw?.DotWidthPx is > 0 ? raw.DotWidthPx.Value : 28,
            DotHeightPx = raw?.DotHeightPx is > 0 ? raw.DotHeightPx.Value : 10,
            ActiveDotWidthPx = raw?.ActiveDotWidthPx is >= 0 ? raw.ActiveDotWidthPx.Value : 0
        };
        return resolved;
    }

    private double EstimateIndicatorStripHeight(IndicatorStyleModel ind)
    {
        if (string.Equals(ind.Mode, "dots", StringComparison.OrdinalIgnoreCase))
            return Math.Max(Sy(22), Sy((ind.DotHeightPx ?? 10) + 14));
        return Math.Max(Sy(32), Smin((ind.TextSizePx ?? 13) * 1.45) + Sy((ind.PadYPx ?? 4) * 2 + 12));
    }

    private StackPanel? BuildIndicatorStrip(LayoutNodeModel styleSource, LayoutNodeModel pagerNode, IndicatorStyleModel ind, out HorizontalAlignment align, LayoutNodeModel? selectTarget = null)
    {
        align = ResolveTextAlignment(ind.Align, HorizontalAlignment.Center);
        var pages = pagerNode.Children;
        if (pages == null || pages.Count == 0 || IsIndicatorDisabled(ind.Mode)) return null;

        bool dotsMode = string.Equals(ind.Mode, "dots", StringComparison.OrdinalIgnoreCase);
        bool numbersMode = string.Equals(ind.Mode, "numbers", StringComparison.OrdinalIgnoreCase);

        Color fallbackAccent = ParseColor(styleSource.Style?.AccentColor, Color.FromRgb(56, 189, 248));
        Color activeBorder = ParseColor(ind.ActiveBorderColor, fallbackAccent);
        Color activeFill = !string.IsNullOrWhiteSpace(ind.ActiveFillColor)
            ? ParseColor(ind.ActiveFillColor, activeBorder)
            : (dotsMode ? activeBorder : Color.FromArgb(100, activeBorder.R, activeBorder.G, activeBorder.B));
        Color inactiveFill = ParseColor(ind.InactiveFillColor, Color.FromArgb(60, 30, 41, 59));
        Color inactiveBorder = ParseColor(ind.InactiveBorderColor, Color.FromArgb(90, 100, 116, 139));
        Color activeText = ParseColor(ind.ActiveTextColor, Colors.White);
        Color inactiveText = ParseColor(ind.InactiveTextColor, Color.FromRgb(203, 213, 225));

        FontFamily fontFam = FontResolver.ResolveFontFamily(workspace, ind.FontFamily);
        FontWeight fontWeight = ResolveFontWeight(ind.FontWeight, defaultBold: true);
        FontStyle fontStyle = ind.FontItalic == true ? FontStyle.Italic : FontStyle.Normal;
        double textSize = Smin(ind.TextSizePx ?? 13);
        double cornerR = Smin(ind.CornerRadiusPx ?? 12);
        double borderPx = (ind.BorderWidthPx ?? 1) > 0 ? Math.Max(1, Smin(ind.BorderWidthPx ?? 1)) : 0;
        double gap = Sx(ind.GapPx ?? 10);
        double padX = Sx(ind.PadXPx ?? 14);
        double padY = Sy(ind.PadYPx ?? 4);
        double dotW = Sx(ind.DotWidthPx ?? 28);
        double dotH = Sy(ind.DotHeightPx ?? 10);
        double activeDotW = (ind.ActiveDotWidthPx is > 0) ? Sx(ind.ActiveDotWidthPx.Value) : dotW;

        var visiblePages = new List<(int RealIndex, LayoutNodeModel Page)>(pages.Count);
        for (int i = 0; i < pages.Count; i++)
        {
            if (pages[i].SwipeEnabled != false)
                visiblePages.Add((i, pages[i]));
        }
        if (visiblePages.Count == 0) return null;

        int activeIdx = Math.Clamp(GetPagerPageIndex(pagerNode.Id), 0, pages.Count - 1);
        var sp = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };

        for (int v = 0; v < visiblePages.Count; v++)
        {
            int targetIdx = visiblePages[v].RealIndex;
            var page = visiblePages[v].Page;
            bool isActive = (targetIdx == activeIdx);
            var chip = new Border
            {
                Margin = new Thickness(0, 0, v < visiblePages.Count - 1 ? gap : 0, 0),
                CornerRadius = new CornerRadius(cornerR),
                Cursor = new Cursor(StandardCursorType.Hand),
                Background = new SolidColorBrush(isActive ? activeFill : inactiveFill),
                BorderBrush = new SolidColorBrush(isActive ? activeBorder : inactiveBorder),
                BorderThickness = new Thickness(borderPx)
            };

            if (dotsMode)
            {
                chip.Width = Math.Max(2, isActive ? activeDotW : dotW);
                chip.Height = Math.Max(2, dotH);
            }
            else
            {
                string label = numbersMode ? (v + 1).ToString() : (!string.IsNullOrWhiteSpace(page.PageTitle) ? page.PageTitle! : $"Page {v + 1}");
                chip.Padding = new Thickness(padX, padY, padX, padY);
                chip.Child = new TextBlock
                {
                    Text = label,
                    Foreground = new SolidColorBrush(isActive ? activeText : inactiveText),
                    FontFamily = fontFam,
                    FontWeight = fontWeight,
                    FontStyle = fontStyle,
                    FontSize = textSize,
                    VerticalAlignment = VerticalAlignment.Center
                };
            }

            chip.PointerPressed += (_, e) =>
            {
                e.Handled = true;
                if (selectTarget != null) { selectedNode = selectTarget; NodeSelected?.Invoke(selectTarget); }
                SetPagerPageIndex(pagerNode.Id, targetIdx);
            };
            sp.Children.Add(chip);
        }
        return sp;
    }

    private static string? FindFirstFrameInDir(string? dir)
    {
        if (string.IsNullOrEmpty(dir) || !Directory.Exists(dir)) return null;
        foreach (string f in Directory.GetFiles(dir))
        {
            string ext = System.IO.Path.GetExtension(f).ToLowerInvariant();
            if (ext is ".jpg" or ".jpeg" or ".png" or ".webp") return f;
        }
        return null;
    }

    private static List<Bitmap> LoadFramesSequence(string dir, out double fps)
    {
        fps = 16;
        var list = new List<Bitmap>();
        if (!Directory.Exists(dir)) return list;
        string mf = System.IO.Path.Combine(dir, "frames.json");
        var names = new List<string>();
        if (File.Exists(mf))
        {
            try
            {
                using var doc = JsonDocument.Parse(File.ReadAllText(mf));
                if (doc.RootElement.TryGetProperty("fps", out var fpsEl)) fps = fpsEl.GetDouble();
                if (doc.RootElement.TryGetProperty("frames", out var arrEl))
                {
                    foreach (var el in arrEl.EnumerateArray())
                        if (el.GetString() is string s) names.Add(System.IO.Path.Combine(dir, s));
                }
            }
            catch { }
        }
        if (names.Count == 0)
        {
            foreach (string f in Directory.GetFiles(dir))
            {
                string ext = System.IO.Path.GetExtension(f).ToLowerInvariant();
                if (ext is ".jpg" or ".jpeg" or ".png" or ".webp") names.Add(f);
            }
            names.Sort(StringComparer.OrdinalIgnoreCase);
        }
        foreach (string p in names)
        {
            if (File.Exists(p) && LoadFrozenBitmap(p) is Bitmap frameBmp) list.Add(frameBmp);
        }
        return list;
    }

    private static Bitmap? LoadFrozenBitmap(string path)
    {
        try
        {
            using var fs = File.OpenRead(path);
            return new Bitmap(fs);
        }
        catch
        {
            return null;
        }
    }

    private static int[] NormalizeInsets(int[]? p)
    {
        if (p == null || p.Length == 0) return new[] { 0, 0, 0, 0 };
        if (p.Length == 1) return new[] { p[0], p[0], p[0], p[0] };
        if (p.Length == 2) return new[] { p[0], p[1], p[0], p[1] };
        return p.Length >= 4 ? p : new[] { 0, 0, 0, 0 };
    }

    private static Color ParseColor(string? hex, Color def) => ParseNullableColor(hex) ?? def;

    private static Color? ParseNullableColor(string? hex)
    {
        if (string.IsNullOrWhiteSpace(hex)) return null;
        try
        {
            string h = hex.Trim();
            if (!h.StartsWith('#')) h = "#" + h;
            return Color.Parse(h);
        }
        catch { return null; }
    }
}
