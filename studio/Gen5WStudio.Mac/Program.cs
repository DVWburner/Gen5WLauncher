using System;
using System.Linq;
using Avalonia;

namespace Gen5WStudio;

internal static class Program
{
    [STAThread]
    public static int Main(string[] args)
    {
        if (args.Any(a => a == "--self-test"))
        {
            // Headless / offscreen self-test initializes Avalonia cleanly via AppBuilder
            return BuildAvaloniaApp().StartWithClassicDesktopLifetime(args);
        }
        return BuildAvaloniaApp().StartWithClassicDesktopLifetime(args);
    }

    public static AppBuilder BuildAvaloniaApp() =>
        AppBuilder.Configure<App>()
            .UsePlatformDetect()
            .LogToTrace();
}
