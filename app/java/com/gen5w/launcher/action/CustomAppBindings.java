package com.gen5w.launcher.action;

import android.content.Context;
import android.content.SharedPreferences;

import com.gen5w.launcher.ipc.AppSearchMatcher;

import org.json.JSONObject;

/**
 * SharedPreferences store for on-car dynamic shortcut bindings (both slot:* buttons and
 * user-rebound launch_search buttons), including optional custom tile text overrides.
 */
public final class CustomAppBindings {
    private static final String PREFS_NAME = "gen5w_custom_slots_v1";
    private static final String KEY_BINDINGS_JSON = "bindings_json";
    public static final String KEEP_THEME_TITLE = "__THEME_DEFAULT__";

    public static final class Binding {
        public final String label;
        public final String packageName;
        public final String className;
        public final String stockId;
        public final String customTitle;

        public Binding(String label, String packageName, String className, String stockId, String customTitle) {
            this.label = label == null ? "" : label;
            this.packageName = packageName == null ? "" : packageName;
            this.className = className == null ? "" : className;
            this.stockId = stockId == null ? "" : stockId;
            this.customTitle = customTitle == null ? "" : customTitle;
        }

        public boolean isValid() {
            return !stockId.isEmpty() || !packageName.isEmpty();
        }

        public boolean hasAnyOverride() {
            return isValid() || !customTitle.isEmpty();
        }
    }

    private CustomAppBindings() {
    }

    public static String resolveDisplayTitle(Binding b, String themeDefaultTitle) {
        String fallback = themeDefaultTitle == null ? "" : themeDefaultTitle;
        if (b == null) {
            return fallback;
        }
        if (KEEP_THEME_TITLE.equals(b.customTitle)) {
            return fallback;
        }
        if (!b.customTitle.isEmpty()) {
            return b.customTitle;
        }
        if (!b.label.isEmpty()) {
            return b.label;
        }
        return fallback;
    }

    public static synchronized Binding get(Context context, String rawQuery) {
        String key = AppSearchMatcher.normalizeBindingKey(rawQuery);
        if (context == null || key.isEmpty()) {
            return null;
        }
        try {
            JSONObject root = loadRoot(context);
            JSONObject o = root.optJSONObject(key);
            if (o == null) {
                return null;
            }
            Binding b = new Binding(
                    o.optString("label", ""),
                    o.optString("pkg", ""),
                    o.optString("cls", ""),
                    o.optString("stockId", ""),
                    o.optString("customTitle", ""));
            return b.hasAnyOverride() ? b : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Binds a picked app to this shortcut key and defaults the tile label to match the picked app.
     */
    public static synchronized void save(Context context, String rawQuery, AppLauncher.AppEntry entry) {
        String key = AppSearchMatcher.normalizeBindingKey(rawQuery);
        if (context == null || key.isEmpty() || entry == null) {
            return;
        }
        try {
            JSONObject root = loadRoot(context);
            JSONObject o = new JSONObject();
            o.put("label", entry.label);
            o.put("pkg", entry.packageName);
            o.put("cls", entry.className);
            if (entry.stockItem != null && entry.stockItem.id != null) {
                o.put("stockId", entry.stockItem.id);
            }
            // Clear customTitle so newly picked apps automatically display their own app name by default
            root.put(key, o);
            prefs(context).edit().putString(KEY_BINDINGS_JSON, root.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    /**
     * Saves only a custom tile text override (preserving any bound app or leaving the theme's default search active).
     */
    public static synchronized void saveCustomTitle(Context context, String rawQuery, String customTitle) {
        String key = AppSearchMatcher.normalizeBindingKey(rawQuery);
        if (context == null || key.isEmpty()) {
            return;
        }
        try {
            JSONObject root = loadRoot(context);
            JSONObject o = root.optJSONObject(key);
            if (o == null) {
                o = new JSONObject();
            }
            String clean = customTitle == null ? "" : customTitle.trim();
            if (clean.isEmpty()) {
                o.remove("customTitle");
            } else {
                o.put("customTitle", clean);
            }
            if (o.length() == 0) {
                root.remove(key);
            } else {
                root.put(key, o);
            }
            prefs(context).edit().putString(KEY_BINDINGS_JSON, root.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    public static synchronized void clear(Context context, String rawQuery) {
        String key = AppSearchMatcher.normalizeBindingKey(rawQuery);
        if (context == null || key.isEmpty()) {
            return;
        }
        try {
            JSONObject root = loadRoot(context);
            if (root.remove(key) != null) {
                prefs(context).edit().putString(KEY_BINDINGS_JSON, root.toString()).apply();
            }
        } catch (Throwable ignored) {
        }
    }

    private static JSONObject loadRoot(Context context) {
        try {
            String raw = prefs(context).getString(KEY_BINDINGS_JSON, "");
            if (raw != null && !raw.isEmpty()) {
                return new JSONObject(raw);
            }
        } catch (Throwable ignored) {
        }
        return new JSONObject();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}
