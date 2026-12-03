using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Xml.Linq;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Platform;
using SkiaSharp;

namespace Gen5WStudio.Services;

/// <summary>
/// Renders ThemePack SVG icons cleanly via SkiaSharp to Avalonia Bitmaps with optional #AARRGGBB color tint,
/// mirroring KitKat MiniSvgDrawable behavior.
/// </summary>
public static class SvgPreviewRenderer
{
    public static Bitmap? RenderSvgFile(string svgFilePath, Color? tintColor, int targetPx = 128)
    {
        if (string.IsNullOrWhiteSpace(svgFilePath) || !File.Exists(svgFilePath))
            return null;
        try
        {
            return RenderSvgXml(File.ReadAllText(svgFilePath), tintColor, targetPx);
        }
        catch
        {
            return null;
        }
    }

    public static Bitmap? RenderSvgXml(string svgXml, Color? tintColor, int targetPx = 128)
    {
        if (string.IsNullOrWhiteSpace(svgXml)) return null;
        try
        {
            var doc = XDocument.Parse(svgXml);
            var root = doc.Root;
            if (root == null) return null;

            float vbX = 0, vbY = 0, vbW = 48, vbH = 48;
            var vbAttr = root.Attribute("viewBox")?.Value;
            if (!string.IsNullOrWhiteSpace(vbAttr))
            {
                var nums = ReadNumbers(vbAttr);
                if (nums.Count >= 4)
                {
                    vbX = (float)nums[0];
                    vbY = (float)nums[1];
                    vbW = Math.Max(1f, (float)nums[2]);
                    vbH = Math.Max(1f, (float)nums[3]);
                }
            }

            int px = Math.Clamp(targetPx, 24, 512);
            var info = new SKImageInfo(px, px, SKColorType.Bgra8888, SKAlphaType.Premul);
            using var surface = SKSurface.Create(info);
            if (surface == null) return null;
            var canvas = surface.Canvas;
            canvas.Clear(SKColors.Transparent);

            float scale = Math.Min(px / vbW, px / vbH);
            float dx = (px - vbW * scale) * 0.5f - vbX * scale;
            float dy = (px - vbH * scale) * 0.5f - vbY * scale;
            canvas.Translate(dx, dy);
            canvas.Scale(scale, scale);

            SKColor? skTint = tintColor.HasValue
                ? new SKColor(tintColor.Value.R, tintColor.Value.G, tintColor.Value.B, tintColor.Value.A)
                : null;
            RenderChildren(root, canvas, null, null, 2.0f, skTint);

            using var img = surface.Snapshot();
            using var data = img.PeekPixels();
            var bmp = new WriteableBitmap(
                new Avalonia.PixelSize(px, px),
                new Avalonia.Vector(96, 96),
                PixelFormat.Bgra8888,
                AlphaFormat.Premul);
            using var locked = bmp.Lock();
            unsafe
            {
                Buffer.MemoryCopy((void*)data.GetPixels(), (void*)locked.Address, (long)locked.RowBytes * px, (long)data.RowBytes * px);
            }
            return bmp;
        }
        catch
        {
            return null;
        }
    }

    private static void RenderChildren(XElement parent, SKCanvas canvas,
        string? inheritedFill, string? inheritedStroke, float inheritedStrokeWidth, SKColor? tintColor)
    {
        foreach (var el in parent.Elements())
        {
            string name = el.Name.LocalName;
            string? fillAttr = el.Attribute("fill")?.Value ?? inheritedFill;
            string? strokeAttr = el.Attribute("stroke")?.Value ?? inheritedStroke;
            float sw = (float)ParseNum(el.Attribute("stroke-width")?.Value, inheritedStrokeWidth);

            if (name == "g")
            {
                RenderChildren(el, canvas, fillAttr, strokeAttr, sw, tintColor);
                continue;
            }

            using var path = new SKPath();
            bool hasGeom = true;
            if (name == "path")
            {
                string? d = el.Attribute("d")?.Value;
                if (!string.IsNullOrWhiteSpace(d))
                {
                    using var parsed = SKPath.ParseSvgPathData(d);
                    if (parsed != null) path.AddPath(parsed);
                    else hasGeom = false;
                }
                else hasGeom = false;
            }
            else if (name == "rect")
            {
                float x = (float)ParseNum(el.Attribute("x")?.Value, 0);
                float y = (float)ParseNum(el.Attribute("y")?.Value, 0);
                float w = (float)ParseNum(el.Attribute("width")?.Value, 0);
                float h = (float)ParseNum(el.Attribute("height")?.Value, 0);
                float rx = (float)ParseNum(el.Attribute("rx")?.Value, 0);
                if (rx > 0) path.AddRoundRect(new SKRect(x, y, x + w, y + h), rx, rx);
                else path.AddRect(new SKRect(x, y, x + w, y + h));
            }
            else if (name == "circle")
            {
                float cx = (float)ParseNum(el.Attribute("cx")?.Value, 0);
                float cy = (float)ParseNum(el.Attribute("cy")?.Value, 0);
                float r = (float)ParseNum(el.Attribute("r")?.Value, 0);
                path.AddCircle(cx, cy, r);
            }
            else if (name == "ellipse")
            {
                float cx = (float)ParseNum(el.Attribute("cx")?.Value, 0);
                float cy = (float)ParseNum(el.Attribute("cy")?.Value, 0);
                float rx = (float)ParseNum(el.Attribute("rx")?.Value, 0);
                float ry = (float)ParseNum(el.Attribute("ry")?.Value, 0);
                path.AddOval(new SKRect(cx - rx, cy - ry, cx + rx, cy + ry));
            }
            else if (name == "line")
            {
                float x1 = (float)ParseNum(el.Attribute("x1")?.Value, 0);
                float y1 = (float)ParseNum(el.Attribute("y1")?.Value, 0);
                float x2 = (float)ParseNum(el.Attribute("x2")?.Value, 0);
                float y2 = (float)ParseNum(el.Attribute("y2")?.Value, 0);
                path.MoveTo(x1, y1);
                path.LineTo(x2, y2);
            }
            else if (name is "polyline" or "polygon")
            {
                var pts = ReadNumbers(el.Attribute("points")?.Value ?? "");
                if (pts.Count >= 4)
                {
                    path.MoveTo((float)pts[0], (float)pts[1]);
                    for (int i = 2; i + 1 < pts.Count; i += 2)
                        path.LineTo((float)pts[i], (float)pts[i + 1]);
                    if (name == "polygon") path.Close();
                }
                else hasGeom = false;
            }
            else hasGeom = false;

            if (!hasGeom) continue;

            SKColor? fillCol = ResolvePaintColor(fillAttr, tintColor, defaultWhenUnspecified: true);
            SKColor? strokeCol = ResolvePaintColor(strokeAttr, tintColor, defaultWhenUnspecified: false);

            if (fillCol.HasValue)
            {
                using var fillPaint = new SKPaint
                {
                    Style = SKPaintStyle.Fill,
                    Color = fillCol.Value,
                    IsAntialias = true
                };
                canvas.DrawPath(path, fillPaint);
            }
            if (strokeCol.HasValue && sw > 0)
            {
                using var strokePaint = new SKPaint
                {
                    Style = SKPaintStyle.Stroke,
                    Color = strokeCol.Value,
                    StrokeWidth = sw,
                    StrokeCap = SKStrokeCap.Round,
                    StrokeJoin = SKStrokeJoin.Round,
                    IsAntialias = true
                };
                canvas.DrawPath(path, strokePaint);
            }
        }
    }

    private static SKColor? ResolvePaintColor(string? attr, SKColor? tintColor, bool defaultWhenUnspecified)
    {
        if (string.IsNullOrWhiteSpace(attr))
        {
            return defaultWhenUnspecified ? (tintColor ?? SKColors.White) : null;
        }
        string t = attr.Trim();
        if (string.Equals(t, "none", StringComparison.OrdinalIgnoreCase)
            || string.Equals(t, "transparent", StringComparison.OrdinalIgnoreCase))
            return null;
        if (tintColor.HasValue) return tintColor.Value;
        if (string.Equals(t, "currentColor", StringComparison.OrdinalIgnoreCase)) return SKColors.White;
        if (SKColor.TryParse(t, out var parsed)) return parsed;
        return SKColors.White;
    }

    private static List<double> ReadNumbers(string s)
    {
        var list = new List<double>();
        if (string.IsNullOrWhiteSpace(s)) return list;
        string[] parts = s.Split(new[] { ' ', ',', '\t', '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries);
        foreach (string p in parts)
        {
            if (double.TryParse(p, NumberStyles.Float, CultureInfo.InvariantCulture, out double v))
                list.Add(v);
        }
        return list;
    }

    private static double ParseNum(string? s, double def) =>
        double.TryParse(s, NumberStyles.Float, CultureInfo.InvariantCulture, out double v) ? v : def;
}
