package com.gen5w.launcher.ipc;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Optional Gen5W HEV display readings (PR #11 + Issue #14).
 * Demand-gated reflection against {@code HEVManager$HEVFlag}; never infers fuel economy from speed
 * or EV power, and supports all four HKMC {@code AVG_FCU} native unit codes plus explicit widget
 * unit conversion ({@code km/L}, {@code L/100km}, {@code MPG}).
 */
public final class HybridEconomy {
    public static final String AVERAGE = "hev.average";
    public static final String DRIVE = "hev.secondary";
    public static final String LABEL = "hev.secondary_label";
    public static final String UNIT = "hev.unit";

    public static final String UNIT_KM_L = "km/L";
    public static final String UNIT_L_100KM = "L/100km";
    public static final String UNIT_MPG_US = "MPG_US";
    public static final String UNIT_MPG_UK = "MPG_UK";

    /** Exact US MPG to km/L conversion factor (Issue #14). */
    public static final double US_MPG_TO_KM_L = 0.425144;
    /** Exact Imperial (UK) MPG to km/L conversion factor. */
    public static final double UK_MPG_TO_KM_L = 0.354006;

    private static final String SAMPLE = "hev.sample_ms";
    private static final long MAX_AGE_MS = 3500L;
    private static final String UNKNOWN = "--";

    public interface Reader {
        Integer read(int flag);
    }

    private final int unit, average, averageDigits, drive, driveDigits;

    public static boolean requested(Set<String> keys) {
        return keys != null && (keys.contains(AVERAGE)
                || keys.contains(DRIVE)
                || keys.contains(LABEL)
                || keys.contains(UNIT));
    }

    public static boolean isFuelEconomyKey(String key) {
        return AVERAGE.equals(key) || DRIVE.equals(key);
    }

    public static HybridEconomy discover(ClassLoader loader) {
        try {
            return new HybridEconomy(Class.forName("com.hkmc.hev.HEVManager$HEVFlag", false, loader));
        } catch (ClassNotFoundException | SecurityException | LinkageError unavailable) {
            return new HybridEconomy(null);
        }
    }

    HybridEconomy(Class<?> flags) {
        unit = flag(flags, "AVG_FCU");
        average = flag(flags, "AVG_FCI", "AVG_FCL");
        // The Sonata exposes separate digit selectors for the two display values.
        averageDigits = flag(flags, "AVG_FCL_DIGIT", "AVG_FCI_DIGIT");
        drive = flag(flags, "AVG_FCL_DRIVE_INFO", "AVG_FCI_DRIVE_INFO");
        driveDigits = flag(flags, "AVG_FCL_DRIVE_INFO_DIGIT", "AVG_FCI_DRIVE_INFO_DIGIT", "AVG_FCI_DIGIT");
    }

    private static int flag(Class<?> flags, String... names) {
        if (flags == null) return -1;
        for (String name : names) {
            try {
                Field field = flags.getField(name);
                if (field.getType() == int.class && Modifier.isStatic(field.getModifiers())) {
                    int id = field.getInt(null);
                    if (id >= 0 && id <= 0xffff) return id;
                }
            } catch (NoSuchFieldException | IllegalAccessException | SecurityException | LinkageError unavailable) {
                // Firmware variants may use another spelling or omit a signal entirely.
            }
        }
        return -1;
    }

    private static Integer read(Reader reader, int id) {
        if (id < 0) return null;
        try {
            return reader.read(id);
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    /**
     * Maps HKMC CAN/HEV {@code AVG_FCU} enum codes to internal unit tokens:
     * 0 = km/L, 1 = L/100km, 2 = US MPG, 3 = UK MPG.
     */
    public static String nativeUnitToken(Integer code) {
        if (code == null) return null;
        switch (code.intValue()) {
            case 0: return UNIT_KM_L;
            case 1: return UNIT_L_100KM;
            case 2: return UNIT_MPG_US;
            case 3: return UNIT_MPG_UK;
            default: return null;
        }
    }

    public static String displayUnitSuffix(String unitToken) {
        if (UNIT_KM_L.equals(unitToken)) return "km/L";
        if (UNIT_L_100KM.equals(unitToken)) return "L/100km";
        if (UNIT_MPG_US.equals(unitToken) || UNIT_MPG_UK.equals(unitToken)) return "MPG";
        return null;
    }

    private static String formatNative(Reader reader, int valueId, int digitsId, String suffix) {
        if (valueId < 0 || digitsId < 0 || suffix == null) return UNKNOWN;
        Integer raw = read(reader, valueId);
        if (raw == null || raw < 0 || raw > 999) return UNKNOWN;
        Integer digits = read(reader, digitsId);
        if (digits == null) return UNKNOWN;
        if (digits == 0) return (raw / 10) + "." + (raw % 10) + " " + suffix;
        if (digits == 1) return raw + " " + suffix;
        return UNKNOWN;
    }

    public void sample(Set<String> keys, Reader reader, Map<String, String> out, long nowMs) {
        if (!requested(keys)) return;
        boolean wantAverage = keys.contains(AVERAGE);
        boolean wantDrive = keys.contains(DRIVE);
        boolean wantUnit = keys.contains(UNIT);
        Integer unitCode = (wantAverage || wantDrive || wantUnit) ? read(reader, unit) : null;
        String unitToken = nativeUnitToken(unitCode);
        String suffix = displayUnitSuffix(unitToken);
        if (wantAverage) out.put(AVERAGE, suffix != null ? formatNative(reader, average, averageDigits, suffix) : UNKNOWN);
        if (wantDrive) out.put(DRIVE, suffix != null ? formatNative(reader, drive, driveDigits, suffix) : UNKNOWN);
        if (keys.contains(LABEL)) out.put(LABEL, "Drive Avg");
        if (unitToken != null) out.put(UNIT, unitToken);
        out.put(SAMPLE, Long.toString(nowMs));
    }

    /**
     * Converts a formatted native fuel-economy reading (e.g. {@code "32.7 MPG"}) to an explicitly
     * requested display unit ({@code "km/L"}, {@code "L/100km"}, or {@code "MPG"}).
     * Empty {@code requestedUnit} preserves the car's native {@code AVG_FCU} reading verbatim.
     */
    public static String formatForUnit(String nativeValue, String nativeUnitToken, String requestedUnit) {
        if (nativeValue == null) return UNKNOWN;
        String trimmedVal = nativeValue.trim();
        if (trimmedVal.isEmpty() || UNKNOWN.equals(trimmedVal)) return UNKNOWN;
        if (requestedUnit == null || requestedUnit.trim().isEmpty()) {
            return trimmedVal;
        }
        String targetToken = parseRequestedUnit(requestedUnit);
        if (targetToken == null) {
            return trimmedVal;
        }
        String srcToken = resolveSourceUnit(nativeUnitToken, trimmedVal);
        if (srcToken == null) {
            return trimmedVal;
        }
        if (targetToken.equals(srcToken)
                || ("MPG_ANY".equals(targetToken) && (UNIT_MPG_US.equals(srcToken) || UNIT_MPG_UK.equals(srcToken)))) {
            return trimmedVal;
        }
        String concreteTarget = "MPG_ANY".equals(targetToken) ? UNIT_MPG_US : targetToken;
        double val = parseLeadingNumber(trimmedVal);
        if (Double.isNaN(val) || val < 0.0) {
            return UNKNOWN;
        }
        double converted = convert(val, srcToken, concreteTarget);
        if (Double.isNaN(converted) || Double.isInfinite(converted) || converted < 0.0) {
            return UNKNOWN;
        }
        String suffix = displayUnitSuffix(concreteTarget);
        if (suffix == null) {
            return UNKNOWN;
        }
        return String.format(Locale.US, "%.1f %s", Double.valueOf(converted), suffix);
    }

    /**
     * Parses the numeric fuel-economy value after applying any explicit {@code requestedUnit}
     * conversion. Returns {@link Float#NaN} when the reading is unavailable ({@code "--"}).
     */
    public static float parseNumeric(String nativeValue, String nativeUnitToken, String requestedUnit) {
        String formatted = formatForUnit(nativeValue, nativeUnitToken, requestedUnit);
        if (UNKNOWN.equals(formatted)) {
            return Float.NaN;
        }
        double d = parseLeadingNumber(formatted);
        return (Double.isNaN(d) || Double.isInfinite(d)) ? Float.NaN : (float) d;
    }

    private static String parseRequestedUnit(String requestedUnit) {
        String compact = requestedUnit.trim().toLowerCase(Locale.US).replace(" ", "");
        if ("km/l".equals(compact) || "kml".equals(compact) || "kmpl".equals(compact)) {
            return UNIT_KM_L;
        }
        if ("l/100km".equals(compact) || "l/100".equals(compact) || "l100km".equals(compact)) {
            return UNIT_L_100KM;
        }
        if ("mpg".equals(compact)) {
            return "MPG_ANY";
        }
        if ("mpg_us".equals(compact) || "usmpg".equals(compact) || "mpg(us)".equals(compact)) {
            return UNIT_MPG_US;
        }
        if ("mpg_uk".equals(compact) || "ukmpg".equals(compact) || "mpg(uk)".equals(compact) || "impmpg".equals(compact)) {
            return UNIT_MPG_UK;
        }
        return null;
    }

    private static String resolveSourceUnit(String nativeUnitToken, String nativeValue) {
        if (UNIT_KM_L.equals(nativeUnitToken)
                || UNIT_L_100KM.equals(nativeUnitToken)
                || UNIT_MPG_US.equals(nativeUnitToken)
                || UNIT_MPG_UK.equals(nativeUnitToken)) {
            return nativeUnitToken;
        }
        String low = nativeValue.toLowerCase(Locale.US);
        if (low.contains("km/l")) return UNIT_KM_L;
        if (low.contains("l/100")) return UNIT_L_100KM;
        if (low.contains("mpg")) return UNIT_MPG_US;
        return null;
    }

    private static double convert(double val, String srcToken, String targetToken) {
        double kmPerL;
        if (UNIT_KM_L.equals(srcToken)) {
            kmPerL = val;
        } else if (UNIT_L_100KM.equals(srcToken)) {
            if (val <= 0.0) return Double.NaN;
            kmPerL = 100.0 / val;
        } else if (UNIT_MPG_US.equals(srcToken)) {
            kmPerL = val * US_MPG_TO_KM_L;
        } else if (UNIT_MPG_UK.equals(srcToken)) {
            kmPerL = val * UK_MPG_TO_KM_L;
        } else {
            return Double.NaN;
        }

        if (UNIT_KM_L.equals(targetToken)) {
            return kmPerL;
        }
        if (UNIT_L_100KM.equals(targetToken)) {
            if (kmPerL <= 0.0) return Double.NaN;
            return 100.0 / kmPerL;
        }
        if (UNIT_MPG_US.equals(targetToken)) {
            return kmPerL / US_MPG_TO_KM_L;
        }
        if (UNIT_MPG_UK.equals(targetToken)) {
            return kmPerL / UK_MPG_TO_KM_L;
        }
        return Double.NaN;
    }

    private static double parseLeadingNumber(String s) {
        int len = s.length();
        int end = 0;
        while (end < len) {
            char c = s.charAt(end);
            if ((c >= '0' && c <= '9') || c == '.' || (end == 0 && (c == '+' || c == '-'))) {
                end++;
            } else {
                break;
            }
        }
        if (end == 0) return Double.NaN;
        try {
            return Double.parseDouble(s.substring(0, end));
        } catch (NumberFormatException ignored) {
            return Double.NaN;
        }
    }

    public static void clear(Map<String, String> values) {
        values.remove(AVERAGE);
        values.remove(DRIVE);
        values.remove(LABEL);
        values.remove(UNIT);
        values.remove(SAMPLE);
    }

    /** HomeSwitcher and the UI share the same monotonic clock across process restarts. */
    public static void expire(Map<String, String> values, long nowMs) {
        String stamp = values.get(SAMPLE);
        if (stamp == null) return;
        try {
            long last = Long.parseLong(stamp);
            if (last >= 0 && last <= nowMs && nowMs - last <= MAX_AGE_MS) return;
        } catch (NumberFormatException ignored) {
            // A corrupt timestamp must not keep a stale reading alive.
        }
        clear(values);
    }
}
