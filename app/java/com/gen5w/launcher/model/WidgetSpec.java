package com.gen5w.launcher.model;

import org.json.JSONObject;

import java.util.Locale;

/**
 * Leaf node representing a visual or interactive widget in a ThemePack.
 */
public final class WidgetSpec extends LayoutNode {
    public String kind = "tile"; // tile | ev_hero | soc_ring | ring_gauge | progress_bar | text | sensor | icon | image | telemetry_badge | clock | switcher_status | action_pill | page_indicator | live_map | label | divider | spacer
    public String title = "";
    public String subtitle = "";
    public String icon = "";
    private String otherIcon;
    public String bitmapAsset = "";
    private String otherBitmapAsset;
    public String animIcon = "";
    public String badgeText = "";
    public String telemetryKey = "";
    public String unit = "";
    public Double minValue;
    public Double maxValue;
    public String orientation = "horizontal"; // horizontal | vertical
    public boolean showText = false;
    public boolean wrapText = false;
    public int maxLines = 1;
    public String scaleType = "fit"; // fit | cover
    public String mapSource = "auto"; // auto | car | phone (for live_map)
    public String clockFormat = ""; // optional SimpleDateFormat pattern for kind=="clock" (single-line mode)
    public boolean clockUppercase = false; // uppercase rendered clock text (and default date line)
    public boolean showDate = true; // default clock secondary date line (always hidden when clockFormat is non-empty)

    public static WidgetSpec fromJson(JSONObject obj) {
        WidgetSpec w = new WidgetSpec();
        if (obj == null) {
            return w;
        }
        w.parseCommon(obj);
        w.kind = obj.optString("kind", obj.optString("type", w.kind));
        w.title = obj.optString("title", "");
        w.subtitle = obj.optString("subtitle", "");
        w.icon = obj.optString("icon", "");
        w.bitmapAsset = obj.optString("bitmapAsset", "");
        JSONObject day = obj.optJSONObject("day");
        if (day != null) {
            if (day.has("bitmapAsset") && !day.isNull("bitmapAsset")) {
                String dayBmp = day.optString("bitmapAsset", "").trim();
                if (!dayBmp.isEmpty()) {
                    w.otherBitmapAsset = dayBmp;
                }
            }
            if (day.has("icon") && !day.isNull("icon")) {
                String dayIcon = day.optString("icon", "").trim();
                if (!dayIcon.isEmpty()) {
                    w.otherIcon = dayIcon;
                }
            }
        }
        w.animIcon = obj.optString("animIcon", "");
        w.badgeText = obj.optString("badgeText", "");
        w.telemetryKey = obj.optString("telemetryKey", "");
        w.unit = obj.optString("unit", "");
        if (obj.has("minValue") && !obj.isNull("minValue")) {
            w.minValue = Double.valueOf(obj.optDouble("minValue", 0.0));
        }
        if (obj.has("maxValue") && !obj.isNull("maxValue")) {
            w.maxValue = Double.valueOf(obj.optDouble("maxValue", 100.0));
        }
        w.orientation = obj.optString("orientation", w.orientation);
        w.showText = obj.optBoolean("showText", false);
        w.wrapText = obj.optBoolean("wrapText", false);
        w.maxLines = Math.max(1, obj.optInt("maxLines", w.wrapText ? 4 : 1));
        String defaultScale = "live_map".equals(w.kind) ? "cover" : w.scaleType;
        if (!obj.isNull("scaleType")) {
            String rawScale = obj.optString("scaleType", defaultScale);
            w.scaleType = (rawScale == null || rawScale.trim().isEmpty()) ? defaultScale : rawScale.trim();
        } else {
            w.scaleType = defaultScale;
        }
        if (!obj.isNull("mapSource")) {
            w.mapSource = normalizeMapSource(obj.optString("mapSource", "auto"));
        }
        String rawClockFmt = "";
        if (!obj.isNull("clockFormat")) {
            rawClockFmt = obj.optString("clockFormat", "");
        }
        if ((rawClockFmt == null || rawClockFmt.trim().isEmpty()) && !obj.isNull("format")) {
            rawClockFmt = obj.optString("format", "");
        }
        w.clockFormat = rawClockFmt == null ? "" : rawClockFmt.trim();
        if (!obj.isNull("clockUppercase")) {
            w.clockUppercase = obj.optBoolean("clockUppercase", false);
        } else if (!obj.isNull("uppercase")) {
            w.clockUppercase = obj.optBoolean("uppercase", false);
        }
        if (!obj.isNull("showDate")) {
            w.showDate = obj.optBoolean("showDate", true);
        }
        return w;
    }

    public static String normalizeMapSource(String raw) {
        if (raw == null) {
            return "auto";
        }
        String low = raw.trim().toLowerCase(Locale.US);
        if ("car".equals(low) || "phone".equals(low)) {
            return low;
        }
        return "auto";
    }

    @Override
    public boolean hasDayLook() {
        return otherBitmapAsset != null || otherIcon != null || super.hasDayLook();
    }

    /** The picture of the look that is not shown now, or null. */
    public String otherBitmapAsset() {
        return otherBitmapAsset;
    }

    /** The icon of the look that is not shown now, or null. */
    public String otherIcon() {
        return otherIcon;
    }

    @Override
    void swapLook() {
        super.swapLook();
        if (otherBitmapAsset != null) {
            String next = otherBitmapAsset;
            otherBitmapAsset = bitmapAsset;
            bitmapAsset = next;
        }
        if (otherIcon != null) {
            String next = otherIcon;
            otherIcon = icon;
            icon = next;
        }
    }
}
