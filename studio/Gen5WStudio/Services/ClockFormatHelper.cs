using System;
using System.Globalization;
using System.Text;

namespace Gen5WStudio.Services;

/// <summary>
/// Shared platform-neutral helpers for:
/// 1. Formatting <see cref="DateTime"/> using Java <c>SimpleDateFormat</c> patterns
///    (matching Android launcher <c>clockFormat</c> / <c>clockUppercase</c> behavior).
/// 2. Computing &amp; normalizing speed-linked animation FPS (<c>animSpeedKey</c>,
///    <c>animMinFps</c>, <c>animMaxFps</c>, <c>animSpeedRange</c>).
/// </summary>
public static class ClockFormatHelper
{
    public const string DefaultFallbackPattern = "h:mm tt";

    public static string FormatFallback(DateTime dt, bool uppercase = false)
    {
        string s = dt.ToString(DefaultFallbackPattern, CultureInfo.InvariantCulture);
        return uppercase ? s.ToUpperInvariant() : s;
    }

    /// <summary>
    /// Formats <paramref name="dt"/> using a Java <c>SimpleDateFormat</c> pattern
    /// (supporting <c>yyyy</c>, <c>yy</c>, <c>MMMM</c>, <c>MMM</c>, <c>MM</c>, <c>M</c>,
    /// <c>dd</c>, <c>d</c>, <c>EEEE</c>, <c>EEE</c>, <c>HH</c>, <c>H</c>, <c>hh</c>, <c>h</c>,
    /// <c>mm</c>, <c>ss</c>, <c>a</c>, and literal <c>'...'</c> / <c>''</c>).
    /// Never throws; degrades safely to <c>h:mm tt</c> on invalid patterns.
    /// </summary>
    public static string FormatJavaSimpleDate(DateTime dt, string? javaPattern, bool uppercase = false)
    {
        TryFormatJavaSimpleDate(dt, javaPattern, uppercase, out string formatted);
        return formatted;
    }

    /// <summary>
    /// Attempts to format <paramref name="dt"/> with a Java <c>SimpleDateFormat</c> pattern.
    /// Returns <c>true</c> if <paramref name="javaPattern"/> is valid, or <c>false</c>
    /// (with <paramref name="formatted"/> set to the safe fallback <c>h:mm tt</c>) if blank or invalid.
    /// </summary>
    public static bool TryFormatJavaSimpleDate(DateTime dt, string? javaPattern, bool uppercase, out string formatted)
    {
        if (string.IsNullOrWhiteSpace(javaPattern))
        {
            formatted = FormatFallback(dt, uppercase);
            return false;
        }

        string pat = javaPattern.Trim();
        var inv = CultureInfo.InvariantCulture;
        var sb = new StringBuilder(pat.Length + 16);
        int i = 0;

        while (i < pat.Length)
        {
            char ch = pat[i];
            if (ch == '\'')
            {
                if (i + 1 < pat.Length && pat[i + 1] == '\'')
                {
                    sb.Append('\'');
                    i += 2;
                    continue;
                }

                i++; // skip opening quote
                bool closed = false;
                while (i < pat.Length)
                {
                    if (pat[i] == '\'')
                    {
                        if (i + 1 < pat.Length && pat[i + 1] == '\'')
                        {
                            sb.Append('\'');
                            i += 2;
                            continue;
                        }
                        closed = true;
                        i++;
                        break;
                    }
                    sb.Append(pat[i]);
                    i++;
                }

                if (!closed)
                {
                    formatted = FormatFallback(dt, uppercase);
                    return false;
                }
                continue;
            }

            if (IsAsciiLetter(ch))
            {
                int start = i;
                while (i < pat.Length && pat[i] == ch) i++;
                int count = i - start;

                switch (ch)
                {
                    case 'y':
                        sb.Append(count == 2
                            ? dt.ToString("yy", inv)
                            : (count <= 4
                                ? dt.ToString("yyyy", inv)
                                : dt.Year.ToString("D" + count, inv)));
                        break;

                    case 'M':
                        sb.Append(count switch
                        {
                            1 => dt.Month.ToString(inv),
                            2 => dt.ToString("MM", inv),
                            3 => dt.ToString("MMM", inv),
                            _ => dt.ToString("MMMM", inv)
                        });
                        break;

                    case 'd':
                        sb.Append(count == 1
                            ? dt.Day.ToString(inv)
                            : dt.Day.ToString("D" + count, inv));
                        break;

                    case 'E':
                        sb.Append(count <= 3
                            ? dt.ToString("ddd", inv)
                            : dt.ToString("dddd", inv));
                        break;

                    case 'H':
                        sb.Append(count == 1
                            ? dt.Hour.ToString(inv)
                            : dt.Hour.ToString("D" + count, inv));
                        break;

                    case 'h':
                        {
                            int h12 = dt.Hour % 12;
                            if (h12 == 0) h12 = 12;
                            sb.Append(count == 1
                                ? h12.ToString(inv)
                                : h12.ToString("D" + count, inv));
                            break;
                        }

                    case 'K':
                        {
                            int h011 = dt.Hour % 12;
                            sb.Append(count == 1
                                ? h011.ToString(inv)
                                : h011.ToString("D" + count, inv));
                            break;
                        }

                    case 'k':
                        {
                            int h124 = dt.Hour == 0 ? 24 : dt.Hour;
                            sb.Append(count == 1
                                ? h124.ToString(inv)
                                : h124.ToString("D" + count, inv));
                            break;
                        }

                    case 'm':
                        sb.Append(count == 1
                            ? dt.Minute.ToString(inv)
                            : dt.Minute.ToString("D" + count, inv));
                        break;

                    case 's':
                        sb.Append(count == 1
                            ? dt.Second.ToString(inv)
                            : dt.Second.ToString("D" + count, inv));
                        break;

                    case 'S':
                        {
                            string ms = dt.Millisecond.ToString("D3", inv);
                            sb.Append(count <= 3 ? ms[..count] : ms.PadRight(count, '0'));
                            break;
                        }

                    case 'a':
                        sb.Append(dt.ToString("tt", inv));
                        break;

                    case 'D':
                        sb.Append(count == 1
                            ? dt.DayOfYear.ToString(inv)
                            : dt.DayOfYear.ToString("D" + count, inv));
                        break;

                    case 'u':
                        {
                            int dow = dt.DayOfWeek == DayOfWeek.Sunday ? 7 : (int)dt.DayOfWeek;
                            sb.Append(dow.ToString(inv));
                            break;
                        }

                    case 'z':
                    case 'Z':
                        sb.Append(dt.ToString("zzz", inv));
                        break;

                    default:
                        // Unquoted non-SimpleDateFormat ASCII letter -> invalid pattern (matches Java IllegalArgumentException)
                        formatted = FormatFallback(dt, uppercase);
                        return false;
                }
                continue;
            }

            sb.Append(ch);
            i++;
        }

        string result = sb.ToString();
        if (string.IsNullOrEmpty(result))
        {
            formatted = FormatFallback(dt, uppercase);
            return false;
        }

        formatted = uppercase ? result.ToUpperInvariant() : result;
        return true;
    }

    public static double? NormalizeAnimMinFps(double? raw)
    {
        if (!raw.HasValue || double.IsNaN(raw.Value) || double.IsInfinity(raw.Value)) return null;
        return Math.Clamp(raw.Value, 0.0, 30.0);
    }

    public static double? NormalizeAnimMaxFps(double? raw)
    {
        if (!raw.HasValue || double.IsNaN(raw.Value) || double.IsInfinity(raw.Value)) return null;
        return Math.Clamp(raw.Value, 1.0, 30.0);
    }

    public static double[]? NormalizeAnimSpeedRange(double[]? raw)
    {
        if (raw is not { Length: 2 }) return null;
        if (double.IsNaN(raw[0]) || double.IsInfinity(raw[0])
            || double.IsNaN(raw[1]) || double.IsInfinity(raw[1]))
            return null;
        return new[] { raw[0], raw[1] };
    }

    public static double[]? BuildAnimSpeedRange(double? minVal, double? maxVal)
    {
        if (minVal.HasValue && maxVal.HasValue)
            return NormalizeAnimSpeedRange(new[] { minVal.Value, maxVal.Value });
        if (!minVal.HasValue && maxVal.HasValue && maxVal.Value > 0)
            return NormalizeAnimSpeedRange(new[] { 0.0, maxVal.Value });
        return null;
    }

    /// <summary>
    /// Computes the effective playback FPS for a speed-linked frame sequence.
    /// Mirrors Android <c>AnimatedMediaLayer</c> linear interpolation and 0..30 FPS clamping:
    /// returns <c>&lt;= 0.05</c> when paused, or falls back to <paramref name="staticFps"/> when
    /// speed range is missing or invalid (<c>max &lt;= min</c>).
    /// </summary>
    public static double ComputeSpeedLinkedFps(
        string? animSpeedKey,
        double? telemetryValue,
        double? animMinFps,
        double? animMaxFps,
        double[]? animSpeedRange,
        double staticFps)
    {
        if (string.IsNullOrWhiteSpace(animSpeedKey)
            || animSpeedRange is not { Length: 2 }
            || animSpeedRange[1] <= animSpeedRange[0])
        {
            return Math.Clamp(staticFps, 1.0, 30.0);
        }

        double minFps = Math.Clamp(animMinFps ?? 0.0, 0.0, 30.0);
        double maxFps = Math.Max(minFps, Math.Clamp(animMaxFps ?? 30.0, 1.0, 30.0));
        double t = telemetryValue.HasValue
            ? Math.Clamp((telemetryValue.Value - animSpeedRange[0]) / (animSpeedRange[1] - animSpeedRange[0]), 0.0, 1.0)
            : 0.0;
        return minFps + t * (maxFps - minFps);
    }

    private static bool IsAsciiLetter(char c) => (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
}
