package com.gen5w.launcher.model;

import org.json.JSONObject;

import java.util.Iterator;

/**
 * Animated or static backdrop definition for the home screen.
 */
public final class BackgroundSpec {
    public String type = "animated_aurora"; // solid | gradient | bitmap | animated_aurora | animated_grid | animated_mesh | animated_frames | animated_gif | video
    public int primaryColor = 0xFF070C14;
    public int secondaryColor = 0xFF0F2038;
    public int accentColor = 0xFF1E6B9E;
    public int secondaryAccentColor = 0xFF164E63;
    public int dimColor = 0x48060B12;
    public String bitmapAsset = "";
    public String framesDir = "";
    public String gifAsset = "";
    public String videoAsset = "";
    public int fps = 16;
    public float speed = 1.0f;
    public AnimSpeedSpec animSpeed = new AnimSpeedSpec();

    private static final String[] DAY_KEYS = {
            "primaryColor", "secondaryColor", "accentColor", "secondaryAccentColor", "dimColor",
            "bitmapAsset", "posterAsset", "framesDir", "animAsset", "gifAsset", "videoAsset"
    };

    public static BackgroundSpec fromJson(JSONObject obj) {
        BackgroundSpec bg = new BackgroundSpec();
        if (obj == null) {
            return bg;
        }
        bg.type = obj.optString("type", bg.type);
        bg.primaryColor = WidgetStyle.parseColor(obj.optString("primaryColor", null), bg.primaryColor);
        bg.secondaryColor = WidgetStyle.parseColor(obj.optString("secondaryColor", null), bg.secondaryColor);
        bg.accentColor = WidgetStyle.parseColor(obj.optString("accentColor", null), bg.accentColor);
        bg.secondaryAccentColor = WidgetStyle.parseColor(obj.optString("secondaryAccentColor", null), bg.secondaryAccentColor);
        bg.dimColor = WidgetStyle.parseColor(obj.optString("dimColor", null), bg.dimColor);
        bg.bitmapAsset = obj.optString("bitmapAsset", obj.optString("posterAsset", ""));
        bg.framesDir = obj.optString("framesDir", obj.optString("animAsset", ""));
        bg.gifAsset = obj.optString("gifAsset", "");
        bg.videoAsset = obj.optString("videoAsset", "");
        bg.fps = Math.max(1, Math.min(30, obj.optInt("fps", bg.fps)));
        bg.speed = (float) obj.optDouble("speed", 1.0);
        bg.animSpeed = AnimSpeedSpec.fromJson(obj);
        return bg;
    }

    static boolean hasAnyDayOverride(JSONObject day) {
        if (day == null) {
            return false;
        }
        for (String key : DAY_KEYS) {
            if (day.has(key) && !day.isNull(key) && !day.optString(key, "").trim().isEmpty()) {
                return true;
            }
        }
        if (AnimSpeedSpec.hasAnyDayOverride(day)) {
            return true;
        }
        return false;
    }

    /** Produces a daytime BackgroundSpec by merging day visual overrides onto the base background JSON. */
    static BackgroundSpec forDay(JSONObject baseObj, JSONObject dayObj) {
        if (dayObj == null) {
            return fromJson(baseObj);
        }
        JSONObject merged = new JSONObject();
        try {
            if (baseObj != null) {
                for (Iterator<String> keys = baseObj.keys(); keys.hasNext(); ) {
                    String key = keys.next();
                    if (!"day".equals(key)) {
                        merged.put(key, baseObj.opt(key));
                    }
                }
            }
            for (String key : DAY_KEYS) {
                if (dayObj.has(key) && !dayObj.isNull(key)) {
                    String val = dayObj.optString(key, "").trim();
                    if (!val.isEmpty()) {
                        merged.put(key, val);
                    }
                }
            }
            AnimSpeedSpec.mergeDayOverrides(merged, dayObj);
        } catch (Exception e) {
            return fromJson(baseObj);
        }
        return fromJson(merged);
    }

    public boolean visualsEqual(BackgroundSpec o) {
        if (this == o) return true;
        if (o == null) return false;
        return primaryColor == o.primaryColor
                && secondaryColor == o.secondaryColor
                && accentColor == o.accentColor
                && secondaryAccentColor == o.secondaryAccentColor
                && dimColor == o.dimColor
                && fps == o.fps
                && Float.compare(speed, o.speed) == 0
                && strEq(type, o.type)
                && strEq(bitmapAsset, o.bitmapAsset)
                && strEq(framesDir, o.framesDir)
                && strEq(gifAsset, o.gifAsset)
                && strEq(videoAsset, o.videoAsset)
                && (animSpeed == null ? o.animSpeed == null : animSpeed.equalsSpec(o.animSpeed));
    }

    private static boolean strEq(String a, String b) {
        if (a == null) return b == null;
        return a.equals(b);
    }
}
