package com.gen5w.launcher.model;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java speed & distance unit normalizer enforcing the vehicle's cluster unit
 * ({@code distance.unit}: {@code "mi"} vs {@code "km"}) across displayed speed/odometer/range
 * widgets, templates, and gauge bounds — mirroring {@code TemperatureNormalizer} for °C/°F.
 */
public final class DistanceUnitNormalizer {
    public static final double KM_TO_MI = 0.621371;
    public static final double MI_TO_KM = 1.609344;

    private static final Pattern SPEED_UNIT_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9/])(km/h|km/hr|kmh|kph|mph)(?![A-Za-z0-9/])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DUP_SPEED_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9/])(km/h|mph)(\\s+\\1)+(?![A-Za-z0-9/])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DIST_UNIT_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9/])(miles|mile|mi|kms|km)(?![A-Za-z0-9/])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DUP_DIST_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9/])(km|mi)(\\s+\\1)+(?![A-Za-z0-9/])",
            Pattern.CASE_INSENSITIVE);

    private DistanceUnitNormalizer() {
    }

    public static boolean isSpeedKey(String key) {
        if (key == null) return false;
        String k = key.trim();
        return "speed".equals(k)
                || "speed_mph".equals(k)
                || "speed_kmh".equals(k)
                || "gear_speed".equals(k);
    }

    public static boolean isDistanceKey(String key) {
        if (key == null) return false;
        String k = key.trim();
        return "odometer".equals(k)
                || "odometer_mi".equals(k)
                || "odometer_km".equals(k)
                || "hv.range".equals(k)
                || "hv_range".equals(k)
                || "hv.range_mi".equals(k)
                || "hv.range_km".equals(k)
                || "fuel.range".equals(k)
                || "fuel_range".equals(k)
                || "fuel.range_mi".equals(k)
                || "fuel.range_km".equals(k);
    }

    public static boolean isDistanceOrSpeedKey(String key) {
        return isSpeedKey(key) || isDistanceKey(key);
    }

    /**
     * Resolves whether the vehicle uses miles/mph. When {@code carDistUnit} is explicitly
     * {@code "mi"} or {@code "km"}, the car's cluster preference wins; otherwise falls back.
     */
    public static boolean resolveCarMiles(String carDistUnit, boolean fallbackMiles) {
        if (carDistUnit != null) {
            String t = carDistUnit.trim();
            if ("mi".equalsIgnoreCase(t) || "mph".equalsIgnoreCase(t)) return true;
            if ("km".equalsIgnoreCase(t) || "km/h".equalsIgnoreCase(t) || "kmh".equalsIgnoreCase(t)) return false;
        }
        return fallbackMiles;
    }

    /** Resolves theme-authored miles preference (ignoring live car {@code distance.unit}). */
    public static boolean resolveThemeMiles(String rawKey, String unitOverride, boolean preferMph) {
        String k = rawKey == null ? "" : rawKey.trim();
        if ("speed_mph".equals(k) || "odometer_mi".equals(k) || "hv.range_mi".equals(k) || "fuel.range_mi".equals(k)) return true;
        if ("speed_kmh".equals(k) || "odometer_km".equals(k) || "hv.range_km".equals(k) || "fuel.range_km".equals(k)) return false;
        if (unitOverride != null && !unitOverride.trim().isEmpty()) {
            String u = unitOverride.trim().toLowerCase(Locale.US);
            if (u.contains("mph") || "mi".equals(u) || "mile".equals(u) || "miles".equals(u)) return true;
            if (u.contains("km") || "kph".equals(u)) return false;
        }
        return preferMph;
    }

    /**
     * Resolves display unit for rendered widgets: follows the car's {@code distance.unit}
     * ({@code "mi"} / {@code "km"}) whenever available, falling back to theme/key/unit defaults.
     */
    public static boolean shouldUseMilesForDisplay(String rawKey, String unitOverride, String carDistUnit, boolean preferMph) {
        return resolveCarMiles(carDistUnit, resolveThemeMiles(rawKey, unitOverride, preferMph));
    }

    /**
     * Resolves evaluation unit for {@code visibleWhen} rules: explicit keys like {@code speed_mph}
     * or {@code speed_kmh} ALWAYS keep their written unit so numeric thresholds never shift across
     * regions, while generic keys ({@code speed}, {@code odometer}, {@code hv.range}) follow the car.
     */
    public static boolean shouldUseMilesForRule(String rawKey, String carDistUnit, boolean preferMph) {
        String k = rawKey == null ? "" : rawKey.trim();
        if ("speed_mph".equals(k) || "odometer_mi".equals(k) || "hv.range_mi".equals(k) || "fuel.range_mi".equals(k)) return true;
        if ("speed_kmh".equals(k) || "odometer_km".equals(k) || "hv.range_km".equals(k) || "fuel.range_km".equals(k)) return false;
        return resolveCarMiles(carDistUnit, preferMph);
    }

    /** Normalizes a speed unit suffix (including leading space) to match {@code useMiles}. */
    public static String normalizeSpeedUnitSuffix(String unitOverride, boolean useMiles) {
        if (unitOverride == null || unitOverride.trim().isEmpty()) {
            return useMiles ? " mph" : " km/h";
        }
        String t = unitOverride.trim();
        Matcher m = SPEED_UNIT_PATTERN.matcher(t);
        if (!m.find()) {
            return " " + t;
        }
        StringBuffer sb = new StringBuffer();
        m.reset();
        while (m.find()) {
            String tok = m.group(1);
            boolean upper = tok.equals(tok.toUpperCase(Locale.US));
            String repl = useMiles ? (upper ? "MPH" : "mph") : (upper ? "KM/H" : "km/h");
            m.appendReplacement(sb, Matcher.quoteReplacement(repl));
        }
        m.appendTail(sb);
        return " " + sb.toString();
    }

    /** Normalizes a distance unit suffix (including leading space) to match {@code useMiles}. */
    public static String normalizeDistanceUnitSuffix(String unitOverride, boolean useMiles) {
        if (unitOverride == null || unitOverride.trim().isEmpty()) {
            return useMiles ? " mi" : " km";
        }
        String t = unitOverride.trim();
        Matcher m = DIST_UNIT_PATTERN.matcher(t);
        if (!m.find()) {
            return " " + t;
        }
        StringBuffer sb = new StringBuffer();
        m.reset();
        while (m.find()) {
            String tok = m.group(1);
            boolean upper = tok.equals(tok.toUpperCase(Locale.US));
            String repl = useMiles ? (upper ? "MI" : "mi") : (upper ? "KM" : "km");
            m.appendReplacement(sb, Matcher.quoteReplacement(repl));
        }
        m.appendTail(sb);
        return " " + sb.toString();
    }

    /** Normalizes conflicting or duplicated speed/distance units in rendered template strings. */
    public static String normalizeTemplateOutput(String rendered, boolean hasSpeedToken, boolean hasDistanceToken, boolean useMiles) {
        if (rendered == null || rendered.isEmpty()) {
            return rendered;
        }
        String out = rendered;
        if (hasSpeedToken) {
            out = replaceAllWithCase(SPEED_UNIT_PATTERN, out, useMiles ? "mph" : "km/h", useMiles ? "MPH" : "KM/H");
            out = collapseDuplicates(DUP_SPEED_PATTERN, out);
        }
        if (hasDistanceToken) {
            out = replaceAllWithCase(DIST_UNIT_PATTERN, out, useMiles ? "mi" : "km", useMiles ? "MI" : "KM");
            out = collapseDuplicates(DUP_DIST_PATTERN, out);
        }
        return out;
    }

    /**
     * Converts explicit gauge {@code minValue}/{@code maxValue} bounds when the car's live
     * {@code distance.unit} differs from the theme's authored unit for that speed/distance sensor.
     */
    public static double[] alignBounds(String rawKey, String unitOverride, double minV, double maxV,
            boolean preferMph, String carDistUnit) {
        if (!isDistanceOrSpeedKey(rawKey) || maxV <= minV) {
            return new double[] { minV, maxV };
        }
        boolean authoredMiles = resolveThemeMiles(rawKey, unitOverride, preferMph);
        boolean displayMiles = shouldUseMilesForDisplay(rawKey, unitOverride, carDistUnit, preferMph);
        if (authoredMiles == displayMiles) {
            return new double[] { minV, maxV };
        }
        double factor = displayMiles ? KM_TO_MI : MI_TO_KM;
        return new double[] { minV * factor, maxV * factor };
    }

    private static String replaceAllWithCase(Pattern p, String input, String lowerRepl, String upperRepl) {
        Matcher m = p.matcher(input);
        if (!m.find()) {
            return input;
        }
        StringBuffer sb = new StringBuffer();
        m.reset();
        while (m.find()) {
            String tok = m.group(1);
            boolean upper = tok.equals(tok.toUpperCase(Locale.US));
            m.appendReplacement(sb, Matcher.quoteReplacement(upper ? upperRepl : lowerRepl));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String collapseDuplicates(Pattern p, String input) {
        String cur = input;
        for (int guard = 0; guard < 4; guard++) {
            Matcher m = p.matcher(cur);
            if (!m.find()) {
                break;
            }
            cur = m.replaceAll("$1");
        }
        return cur;
    }
}
