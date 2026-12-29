using System;
using System.IO;
using System.Linq;
using Avalonia;
using Avalonia.Controls.ApplicationLifetimes;
using Avalonia.Markup.Xaml;
using Avalonia.Media;
using Gen5WStudio.Models;
using Gen5WStudio.Services;
using SkiaSharp;

namespace Gen5WStudio;

public partial class App : Application
{
    public override void Initialize()
    {
        AvaloniaXamlLoader.Load(this);
    }

    public override void OnFrameworkInitializationCompleted()
    {
        if (ApplicationLifetime is IClassicDesktopStyleApplicationLifetime desktop)
        {
            if (desktop.Args != null && desktop.Args.Any(a => a == "--self-test"))
            {
                int rc = RunSelfTest();
                Console.Out.Flush();
                Console.Error.Flush();
                Environment.Exit(rc);
                return;
            }
            desktop.MainWindow = new MainWindow();
        }
        base.OnFrameworkInitializationCompleted();
    }

    private static int RunSelfTest()
    {
        try
        {
            string testRoot = Path.Combine(Path.GetTempPath(), "gen5w_mac_selftest_" + Guid.NewGuid().ToString("N")[..6]);
            Directory.CreateDirectory(testRoot);
            try
            {
                var ws = new PackWorkspaceService(Path.Combine(testRoot, "themes"));
                if (ws.HasActiveTheme || ws.ListActivePackThemes().Count != 0)
                    throw new Exception("PackWorkspaceService must start empty.");

                var pack = ws.LoadRepoDefaultStarter();
                string json = pack.ToJsonString();
                if (json.Contains('\r')) throw new Exception("CR found in serialized ThemePack JSON.");
                var rt = ThemePackModel.FromJson(json);
                if (rt.Root.Children == null || rt.Root.Children.Count == 0)
                    throw new Exception("Round-trip root children empty.");

                var win = new MainWindow(ws, Path.Combine(testRoot, "recent.json"));
                win.SelfTestTreeStateAndBlankPacks();
                win.Close();

                var svgPack = PresetCatalog.CreateNewPack("svg-test", "SVG Test", "Test", "blank_grid", true);
                ws.CreateNewCleanPackWithTheme(svgPack);
                foreach (string rel in PresetCatalog.BuiltInIcons)
                {
                    string p = ws.ResolveAssetFullPath(rel);
                    if (SvgPreviewRenderer.RenderSvgFile(p, Colors.Cyan) == null)
                        throw new Exception("Skia SVG render failed for " + rel);
                }

                // Test SkiaSharp static image resize/crop
                string srcImg = Path.Combine(testRoot, "wall_src.png");
                using (var bmp = new SKBitmap(64, 32))
                using (var img = SKImage.FromBitmap(bmp))
                using (var data = img.Encode(SKEncodedImageFormat.Png, 100))
                using (var fs = File.Create(srcImg))
                    data.SaveTo(fs);
                string relWall = MediaConverterService.ImportStaticBitmap(srcImg, ws.WorkspaceDir, 960, 360);
                if (!File.Exists(Path.Combine(ws.WorkspaceDir, relWall.Replace('/', Path.DirectorySeparatorChar))))
                    throw new Exception("Static bitmap import failed.");

                // Test legacy v0.1-v0.4.x ZIP import on macOS Studio
                const string legacyJson = """
                {
                  "formatVersion": 1,
                  "id": "mac-legacy-test",
                  "name": "Mac Legacy Test",
                  "background": { "type": "bitmap", "posterAsset": "media/old_bg.jpg" },
                  "pages": [
                    {
                      "id": "pg1", "layout": "grid", "paddingPx": 20,
                      "children": [{ "id": "clk", "type": "clock" }]
                    }
                  ]
                }
                """;
                var legacyPack = ThemePackModel.FromJson(legacyJson);
                if (legacyPack.Background.BitmapAsset != "media/old_bg.jpg" || legacyPack.Root.Layout != "pager")
                    throw new Exception("Legacy ThemePackModel normalization failed.");

                string liveSmoke = StoreMediaSelfTest.TryRunLiveProductionReadSmokeTest();
                Console.WriteLine($"OK  Gen5WStudio.Mac v{PresetCatalog.StudioVersion} self-test passed (SVGs={PresetCatalog.BuiltInIcons.Count}, sensors={PresetCatalog.TelemetrySensors.Count(s => !s.IsHeader)}, {liveSmoke})");
                return 0;
            }
            finally
            {
                try { Directory.Delete(testRoot, true); } catch { }
            }
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine("MAC SELF-TEST FAILED: " + ex);
            return 1;
        }
    }
}
