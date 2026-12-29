package com.gen5w.launcher.model;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java specification and telemetry evaluator for Issue #16 speed-linked frame-sequence
 * animation rates ({@code animSpeedKey}, {@code animMinFps}, {@code animMaxFps}, {@code animSpeedRange}).
 */
public final class AnimSpeedSpec {
    public static final float MIN_FPS_FLOOR = 0f;
    public static final float MAX_FPS_FLOOR = 1f;
    public static final float HARD_FPS_CAP = 30f;
    public static final float DEFAULT_MIN_FPS = 0f;
    public static final float DEFAULT_MAX_FPS = 30f;
    public static final float PAUSE_FPS_THRESHOLD = 0.05f;
    public static final long MIN_FRAME_DELAY_MS = 33L; // 30 FPS hard cap for KitKat CPU/GC safety
    public static final long DELAY_CHANGE_HYSTERESIS_MS = 2L;

    public String speedKey = "";
    public float minFps = DEFAULT_MIN_FPS;
    public float maxFps = DEFAULT_MAX_FPS;
    public float[] speedRange; // optional 2-element [minVal, maxVal]
    public boolean hasMinFps = false;
    public boolean hasMaxFps = false;

    public static AnimSpeedSpec fromJson(JSONObject obj) {
        AnimSpeedSpec spec = new AnimSpeedSpec();
        if (obj == null) {
            return spec;
        }
        if (!obj.isNull("animSpeedKey")) {
            String raw = obj.optString("animSpeedKey", "");
            spec.speedKey = raw == null ? "" : raw.trim();
        }
        if (!obj.isNull("animMinFps")) {
            double d = obj.optDouble("animMinFps", Double.NaN);
            if (!Double.isNaN(d) && !Double.isInfinite(d)) {
                spec.minFps = clampFloat((float) d, MIN_FPS_FLOOR, HARD_FPS_CAP);
                spec.hasMinFps = true;
            }
        }
        if (!obj.isNull("animMaxFps")) {
            double d = obj.optDouble("animMaxFps", Double.NaN);
            if (!Double.isNaN(d) && !Double.isInfinite(d)) {
                spec.maxFps = clampFloat((float) d, MAX_FPS_FLOOR, HARD_FPS_CAP);
                spec.hasMaxFps = true;
            }
        }
        if (spec.maxFps < spec.minFps) {
            spec.maxFps = spec.minFps;
        }
        JSONArray rangeArr = obj.optJSONArray("animSpeedRange");
        if (rangeArr != null && rangeArr.length() >= 2) {
            double r0 = rangeArr.optDouble(0, Double.NaN);
            double r1 = rangeArr.optDouble(1, Double.NaN);
            if (!Double.isNaN(r0) && !Double.isInfinite(r0)
                    && !Double.isNaN(r1) && !Double.isInfinite(r1)) {
                spec.speedRange = new float[] { (float) r0, (float) r1 };
            }
        }
        return spec;
    }

    public static boolean hasAnyDayOverride(JSONObject day) {
        if (day == null) {
            return false;
        }
        if (day.has("animSpeedKey") && !day.isNull("animSpeedKey")
                && !day.optString("animSpeedKey", "").trim().isEmpty()) {
            return true;
        }
        if (day.has("animMinFps") && !day.isNull("animMinFps")) {
            return true;
        }
        if (day.has("animMaxFps") && !day.isNull("animMaxFps")) {
            return true;
        }
        return day.has("animSpeedRange") && !day.isNull("animSpeedRange")
                && day.optJSONArray("animSpeedRange") != null;
    }

    public static void mergeDayOverrides(JSONObject dst, JSONObject day) {
        if (dst == null || day == null) {
            return;
        }
        try {
            if (day.has("animSpeedKey") && !day.isNull("animSpeedKey")) {
                String val = day.optString("animSpeedKey", "").trim();
                if (!val.isEmpty()) {
                    dst.put("animSpeedKey", val);
                }
            }
            if (day.has("animMinFps") && !day.isNull("animMinFps")) {
                double d = day.optDouble("animMinFps", Double.NaN);
                if (!Double.isNaN(d) && !Double.isInfinite(d)) {
                    dst.put("animMinFps", d);
                }
            }
            if (day.has("animMaxFps") && !day.isNull("animMaxFps")) {
                double d = day.optDouble("animMaxFps", Double.NaN);
                if (!Double.isNaN(d) && !Double.isInfinite(d)) {
                    dst.put("animMaxFps", d);
                }
            }
            if (day.has("animSpeedRange") && !day.isNull("animSpeedRange")) {
                JSONArray arr = day.optJSONArray("animSpeedRange");
                if (arr != null) {
                    dst.put("animSpeedRange", arr);
                }
            }
        } catch (Exception ignored) {
        }
    }

    public boolean hasSpeedKey() {
        return speedKey != null && !speedKey.isEmpty();
    }

    public boolean hasValidRange() {
        return speedRange != null
                && speedRange.length >= 2
                && !Float.isNaN(speedRange[0])
                && !Float.isNaN(speedRange[1])
                && !Float.isInfinite(speedRange[0])
                && !Float.isInfinite(speedRange[1])
                && speedRange[1] > speedRange[0];
    }

    /** True only when both {@code animSpeedKey} and a valid {@code [min, max]} ({@code max > min}) range are set. */
    public boolean isActive() {
        return hasSpeedKey() && hasValidRange();
    }

    public boolean equalsSpec(AnimSpeedSpec o) {
        if (this == o) return true;
        if (o == null) return false;
        if (!strEq(speedKey, o.speedKey)) return false;
        if (Float.compare(minFps, o.minFps) != 0) return false;
        if (Float.compare(maxFps, o.maxFps) != 0) return false;
        if (speedRange == null) return o.speedRange == null;
        if (o.speedRange == null || speedRange.length != o.speedRange.length) return false;
        for (int i = 0; i < speedRange.length; i++) {
            if (Float.compare(speedRange[i], o.speedRange[i]) != 0) return false;
        }
        return true;
    }

    /**
     * Evaluates effective FPS from live telemetry values, returning {@code 0f} when paused
     * ({@code <= 0.05f} FPS) or falling back safely to {@code staticFallbackFps} when inactive.
     */
    public float evaluateFps(Map<String, String> telemetryValues, boolean preferMph, float staticFallbackFps) {
        if (!isActive()) {
            return clampStaticFallback(staticFallbackFps);
        }
        float val = resolveTelemetryValue(speedKey, telemetryValues, preferMph);
        return computeEffectiveFps(val, staticFallbackFps);
    }

    /**
     * Linearly interpolates FPS across {@code [minVal, maxVal]} with clamping to {@code [minFps, maxFps]}.
     * Unavailable values ({@link Float#NaN}) resolve to {@code minFps}. Effective FPS {@code <= 0.05f}
     * returns {@code 0f} to pause cleanly on the current frame.
     */
    public float computeEffectiveFps(float telemetryValue, float staticFallbackFps) {
        if (!isActive()) {
            return clampStaticFallback(staticFallbackFps);
        }
        float effMin = clampFloat(minFps, MIN_FPS_FLOOR, HARD_FPS_CAP);
        float effMax = Math.max(effMin, clampFloat(maxFps, MAX_FPS_FLOOR, HARD_FPS_CAP));
        if (Float.isNaN(telemetryValue) || Float.isInfinite(telemetryValue)) {
            return effMin <= PAUSE_FPS_THRESHOLD ? 0f : effMin;
        }
        float minVal = speedRange[0];
        float maxVal = speedRange[1];
        float t = (telemetryValue - minVal) / (maxVal - minVal);
        if (t <= 0f) {
            t = 0f;
        } else if (t >= 1f) {
            t = 1f;
        }
        float fps = effMin + t * (effMax - effMin);
        if (fps <= PAUSE_FPS_THRESHOLD) {
            return 0f;
        }
        return clampFloat(fps, MIN_FPS_FLOOR, HARD_FPS_CAP);
    }

    /**
     * Converts an effective FPS into frame delay milliseconds ({@code 0L} = paused on current frame,
     * otherwise clamped at {@code >= 33L} ms for the 30 FPS hard cap).
     */
    public static long fpsToDelayMs(float fps) {
        if (Float.isNaN(fps) || Float.isInfinite(fps) || fps <= PAUSE_FPS_THRESHOLD) {
            return 0L;
        }
        float clamped = clampFloat(fps, PAUSE_FPS_THRESHOLD, HARD_FPS_CAP);
        return Math.max(MIN_FRAME_DELAY_MS, Math.round(1000.0 / clamped));
    }

    /**
     * Returns {@code true} if the animation timer/worker should reschedule for {@code nextDelayMs}.
     * Skips rescheduling when both delays are active and differ by less than 2 ms; always updates
     * immediately on transitions into/out of paused ({@code 0L}) or static ({@code < 0L}) mode.
     */
    public static boolean shouldUpdateFrameDelay(long currentDelayMs, long nextDelayMs) {
        if (currentDelayMs == nextDelayMs) {
            return false;
        }
        if (currentDelayMs <= 0L || nextDelayMs <= 0L) {
            return true;
        }
        return Math.abs(nextDelayMs - currentDelayMs) >= DELAY_CHANGE_HYSTERESIS_MS;
    }

    /**
     * Resolves a numeric telemetry reading for {@code animSpeedKey}, supporting exact map keys,
     * built-in speed aliases ({@code speed_mph}, {@code speed_kmh}, {@code speed}, {@code car.speed})
     * with accurate km/h &lt;-&gt; mph conversion, and leading-number parsing from unit-suffixed strings.
     */
    public static float resolveTelemetryValue(String rawKey, Map<String, String> values, boolean preferMph) {
        if (rawKey == null || values == null || values.isEmpty()) {
            return Float.NaN;
        }
        String key = rawKey.trim();
        if (key.isEmpty()) {
            return Float.NaN;
        }

        if ("speed_mph".equals(key)) {
            return resolveSpeedInUnit(values, true);
        }
        if ("speed_kmh".equals(key)) {
            return resolveSpeedInUnit(values, false);
        }
        if ("speed".equals(key)) {
            return resolveGenericSpeed(values, preferMph, false);
        }
        if ("car.speed".equals(key)) {
            return resolveGenericSpeed(values, preferMph, true);
        }

        String raw = values.get(key);
        float num = parseLeadingNumber(raw);
        if (!Float.isNaN(num)) {
            return num;
        }

        String alias = canonicalAlias(key);
        if (!alias.equals(key)) {
            return parseLeadingNumber(values.get(alias));
        }
        return Float.NaN;
    }

    private static float resolveSpeedInUnit(Map<String, String> values, boolean wantMph) {
        // 1. Exact target key if explicitly present in map
        String exactKey = wantMph ? "speed_mph" : "speed_kmh";
        String exactRaw = values.get(exactKey);
        float exactNum = parseLeadingNumber(exactRaw);
        if (!Float.isNaN(exactNum)) {
            int suffixUnit = detectSpeedUnit(exactRaw);
            if (wantMph && suffixUnit < 0) {
                return (float) (exactNum * DistanceUnitNormalizer.KM_TO_MI);
            }
            if (!wantMph && suffixUnit > 0) {
                return (float) (exactNum * DistanceUnitNormalizer.MI_TO_KM);
            }
            return exactNum;
        }

        // 2. Native Gen5W HSCAN "speed" key (always raw km/h unless string or explicit speed unit overrides)
        String speedRaw = values.get("speed");
        float speedNum = parseLeadingNumber(speedRaw);
        if (!Float.isNaN(speedNum)) {
            boolean sourceIsMph = isSpeedSourceMph(speedRaw, values, false);
            return convertSpeed(speedNum, sourceIsMph, wantMph);
        }

        // 3. Alias "car.speed" (respects value suffix, car.speed_unit/speed_unit, or distance.unit)
        String carSpeedRaw = values.get("car.speed");
        float carSpeedNum = parseLeadingNumber(carSpeedRaw);
        if (!Float.isNaN(carSpeedNum)) {
            boolean sourceIsMph = isSpeedSourceMph(carSpeedRaw, values, true);
            return convertSpeed(carSpeedNum, sourceIsMph, wantMph);
        }

        // 4. Opposite explicit key fallback (e.g. only speed_kmh present when speed_mph requested)
        String otherKey = wantMph ? "speed_kmh" : "speed_mph";
        String otherRaw = values.get(otherKey);
        float otherNum = parseLeadingNumber(otherRaw);
        if (!Float.isNaN(otherNum)) {
            boolean sourceIsMph = !wantMph;
            int suffixUnit = detectSpeedUnit(otherRaw);
            if (suffixUnit > 0) sourceIsMph = true;
            else if (suffixUnit < 0) sourceIsMph = false;
            return convertSpeed(otherNum, sourceIsMph, wantMph);
        }

        return Float.NaN;
    }

    private static float resolveGenericSpeed(Map<String, String> values, boolean preferMph, boolean preferCarSpeedFirst) {
        if (preferCarSpeedFirst) {
            String carRaw = values.get("car.speed");
            float carNum = parseLeadingNumber(carRaw);
            if (!Float.isNaN(carNum)) {
                return carNum;
            }
        }

        String raw = values.get("speed");
        float num = parseLeadingNumber(raw);
        if (!Float.isNaN(num)) {
            // Respect explicit unit in value or speed_unit metadata without double-converting
            if (detectSpeedUnit(raw) != 0 || explicitSpeedUnitMetadata(values) != 0) {
                return num;
            }
            // Native Gen5W HSCAN "speed" is km/h; match cluster/rule unit preference
            boolean wantMph = DistanceUnitNormalizer.shouldUseMilesForRule("speed", values.get("distance.unit"), preferMph);
            return wantMph ? (float) (num * DistanceUnitNormalizer.KM_TO_MI) : num;
        }

        if (!preferCarSpeedFirst) {
            String carRaw = values.get("car.speed");
            float carNum = parseLeadingNumber(carRaw);
            if (!Float.isNaN(carNum)) {
                return carNum;
            }
        }

        float mphNum = parseLeadingNumber(values.get("speed_mph"));
        if (!Float.isNaN(mphNum)) {
            return mphNum;
        }
        return parseLeadingNumber(values.get("speed_kmh"));
    }

    private static boolean isSpeedSourceMph(String rawValue, Map<String, String> values, boolean allowDistanceUnitAsSource) {
        int valUnit = detectSpeedUnit(rawValue);
        if (valUnit != 0) {
            return valUnit > 0;
        }
        int metaUnit = explicitSpeedUnitMetadata(values);
        if (metaUnit != 0) {
            return metaUnit > 0;
        }
        if (allowDistanceUnitAsSource) {
            int distUnit = detectSpeedUnit(values.get("distance.unit"));
            if (distUnit != 0) {
                return distUnit > 0;
            }
        }
        // Gen5W HSCAN native speed is km/h
        return false;
    }

    private static int explicitSpeedUnitMetadata(Map<String, String> values) {
        int u = detectSpeedUnit(values.get("car.speed_unit"));
        if (u != 0) return u;
        u = detectSpeedUnit(values.get("speed.unit"));
        if (u != 0) return u;
        return detectSpeedUnit(values.get("speed_unit"));
    }

    private static float convertSpeed(float val, boolean sourceIsMph, boolean targetIsMph) {
        if (sourceIsMph == targetIsMph) {
            return val;
        }
        return targetIsMph
                ? (float) (val * DistanceUnitNormalizer.KM_TO_MI)
                : (float) (val * DistanceUnitNormalizer.MI_TO_KM);
    }

    /**
     * Detects explicit speed/distance unit inside a value or unit token.
     * @return {@code +1} for mph/mi, {@code -1} for km/h/km, {@code 0} if unspecified.
     */
    static int detectSpeedUnit(String raw) {
        if (raw == null) {
            return 0;
        }
        String low = raw.trim().toLowerCase(Locale.US);
        if (low.isEmpty() || "--".equals(low) || "-".equals(low)) {
            return 0;
        }
        if ("mi".equals(low) || "mile".equals(low) || "miles".equals(low)
                || "mph".equals(low) || "mi/h".equals(low) || "mi/hr".equals(low)) {
            return 1;
        }
        if ("km".equals(low) || "kms".equals(low)
                || "km/h".equals(low) || "km/hr".equals(low) || "kmh".equals(low) || "kph".equals(low)) {
            return -1;
        }
        if (containsWord(low, "km/h") || containsWord(low, "km/hr")
                || containsWord(low, "kmh") || containsWord(low, "kph")) {
            return -1;
        }
        if (containsWord(low, "mph") || containsWord(low, "mi/h") || containsWord(low, "mi/hr")) {
            return 1;
        }
        return 0;
    }

    private static boolean containsWord(String haystack, String needle) {
        int idx = haystack.indexOf(needle);
        while (idx >= 0) {
            boolean leftOk = idx == 0 || !isWordChar(haystack.charAt(idx - 1));
            int end = idx + needle.length();
            boolean rightOk = end >= haystack.length() || !isWordChar(haystack.charAt(end));
            if (leftOk && rightOk) {
                return true;
            }
            idx = haystack.indexOf(needle, idx + 1);
        }
        return false;
    }

    private static boolean isWordChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '/';
    }

    /**
     * Parses the leading numeric token from a telemetry string (e.g. {@code "42 mph"} -&gt; {@code 42f},
     * {@code "67.5"} -&gt; {@code 67.5f}, {@code "--"} / {@code null} -&gt; {@link Float#NaN}).
     */
    public static float parseLeadingNumber(String raw) {
        if (raw == null) {
            return Float.NaN;
        }
        int len = raw.length();
        int i = 0;
        while (i < len && Character.isWhitespace(raw.charAt(i))) {
            i++;
        }
        if (i >= len) {
            return Float.NaN;
        }
        int start = i;
        char first = raw.charAt(i);
        if (first == '+' || first == '-') {
            i++;
            if (i >= len) {
                return Float.NaN;
            }
        }
        boolean hasDigit = false;
        boolean hasDot = false;
        while (i < len) {
            char c = raw.charAt(i);
            if (c >= '0' && c <= '9') {
                hasDigit = true;
                i++;
            } else if (c == '.' && !hasDot) {
                hasDot = true;
                i++;
            } else {
                break;
            }
        }
        if (!hasDigit) {
            return Float.NaN;
        }
        String token = (start == 0 && i == len) ? raw : raw.substring(start, i);
        try {
            float v = Float.parseFloat(token);
            return (Float.isNaN(v) || Float.isInfinite(v)) ? Float.NaN : v;
        } catch (NumberFormatException ignored) {
            return Float.NaN;
        }
    }

    private static String canonicalAlias(String key) {
        if ("hv_soc".equals(key)) return "hv.soc";
        if ("hv_range".equals(key) || "hv.range_mi".equals(key) || "hv.range_km".equals(key)) return "hv.range";
        if ("aux12v_soc".equals(key)) return "battery12v.soc";
        if ("outside_temp_c".equals(key)) return "outside_temp";
        if ("volume".equals(key)) return "audio.volume";
        if ("climate_fan".equals(key)) return "climate.fan_speed";
        if ("fuel_range".equals(key) || "fuel.range_mi".equals(key) || "fuel.range_km".equals(key)) return "fuel.range";
        return key;
    }

    private static float clampStaticFallback(float staticFallbackFps) {
        if (Float.isNaN(staticFallbackFps) || Float.isInfinite(staticFallbackFps) || staticFallbackFps <= 0f) {
            return 15f;
        }
        return clampFloat(staticFallbackFps, MAX_FPS_FLOOR, HARD_FPS_CAP);
    }

    private static float clampFloat(float v, float lo, float hi) {
        if (Float.isNaN(v)) return lo;
        if (v < lo) return lo;
        if (v > hi) return hi;
        return v;
    }

    private static boolean strEq(String a, String b) {
        if (a == null) return b == null;
        return a.equals(b);
    }
}
