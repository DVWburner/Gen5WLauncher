package com.gen5w.launcher.ipc;

import java.util.Locale;

/**
 * Pure-Java normalizer for Gen5W OEM IUserProfileService responses.
 * Safely resolves canonical profile keys (driver1 / driver2 / guest / user_<id>) and
 * human-readable driver names while filtering HKMC unknown sentinels.
 */
public final class DriverProfileNormalizer {
    private static final String HKMC_UNKNOWN_SENTINEL = "U1N2K3N4O5W6N";

    public static final class ProfileInfo {
        public final String key;   // "driver1" | "driver2" | "guest" | "user_<n>" | ""
        public final String id;    // numeric userId string or ""
        public final String name;  // display name ("Alex", "Driver 1", "Guest", etc.)

        public ProfileInfo(String key, String id, String name) {
            this.key = key == null ? "" : key;
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
        }

        public boolean isValid() {
            return !key.isEmpty();
        }
    }

    private DriverProfileNormalizer() {
    }

    public static ProfileInfo normalize(
            Integer userId,
            Boolean isDriver1,
            Boolean isDriver2,
            Boolean isGuest,
            Boolean isNoUserState,
            String rawUserName,
            String rawDefName) {
        if (Boolean.TRUE.equals(isNoUserState)) {
            return new ProfileInfo("", "", "");
        }

        String key = "";
        String fallbackLabel = "";

        if (Boolean.TRUE.equals(isDriver1)) {
            key = "driver1";
            fallbackLabel = "Driver 1";
        } else if (Boolean.TRUE.equals(isDriver2)) {
            key = "driver2";
            fallbackLabel = "Driver 2";
        } else if (Boolean.TRUE.equals(isGuest)) {
            key = "guest";
            fallbackLabel = "Guest";
        } else if (userId != null && userId.intValue() >= 0) {
            int uid = userId.intValue();
            if (uid == 1) {
                key = "driver1";
                fallbackLabel = "Driver 1";
            } else if (uid == 2) {
                key = "driver2";
                fallbackLabel = "Driver 2";
            } else if (uid == 0 || uid == 3) {
                key = "guest";
                fallbackLabel = "Guest";
            } else {
                key = "user_" + uid;
                fallbackLabel = "Driver " + uid;
            }
        }

        if (key.isEmpty()) {
            return new ProfileInfo("", "", "");
        }

        String idStr = (userId != null && userId.intValue() >= 0) ? String.valueOf(userId.intValue()) : "";
        String name = cleanName(rawUserName);
        if (name.isEmpty()) {
            name = cleanName(rawDefName);
        }
        if (name.isEmpty()) {
            name = fallbackLabel;
        }
        return new ProfileInfo(key, idStr, name);
    }

    public static String cleanName(String raw) {
        if (raw == null) {
            return "";
        }
        String t = raw.trim();
        if (t.isEmpty()) {
            return "";
        }
        if (HKMC_UNKNOWN_SENTINEL.equalsIgnoreCase(t)) {
            return "";
        }
        String lower = t.toLowerCase(Locale.US);
        if ("null".equals(lower) || "unknown".equals(lower) || "none".equals(lower) || "--".equals(lower)) {
            return "";
        }
        return t;
    }

    public static boolean isValidProfileKey(String key) {
        if (key == null) {
            return false;
        }
        String t = key.trim().toLowerCase(Locale.US);
        if (t.isEmpty() || "--".equals(t) || "unknown".equals(t) || "none".equals(t)) {
            return false;
        }
        return "driver1".equals(t) || "driver2".equals(t) || "guest".equals(t) || t.startsWith("user_");
    }
}
