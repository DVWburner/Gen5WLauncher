package com.gen5w.launcher.ipc;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.Set;

/** Optional Gen5W HEV display readings. Never infer fuel economy from speed or EV power. */
public final class HybridEconomy {
    public static final String AVERAGE = "hev.average";
    public static final String DRIVE = "hev.secondary";
    public static final String LABEL = "hev.secondary_label";
    private static final String SAMPLE = "hev.sample_ms";
    private static final long MAX_AGE_MS = 3500L;
    private static final String UNKNOWN = "--";

    public interface Reader {
        Integer read(int flag);
    }

    private final int unit, average, averageDigits, drive, driveDigits;

    public static boolean requested(Set<String> keys) {
        return keys != null && (keys.contains(AVERAGE) || keys.contains(DRIVE) || keys.contains(LABEL));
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

    private static String mpg(Reader reader, int valueId, int digitsId) {
        if (valueId < 0 || digitsId < 0) return UNKNOWN;
        Integer raw = read(reader, valueId);
        if (raw == null || raw < 0 || raw > 999) return UNKNOWN;
        Integer digits = read(reader, digitsId);
        if (digits == null) return UNKNOWN;
        if (digits == 0) return (raw / 10) + "." + (raw % 10) + " MPG";
        if (digits == 1) return raw + " MPG";
        return UNKNOWN;
    }

    public void sample(Set<String> keys, Reader reader, Map<String, String> out, long nowMs) {
        if (!requested(keys)) return;
        boolean wantAverage = keys.contains(AVERAGE);
        boolean wantDrive = keys.contains(DRIVE);
        Integer units = wantAverage || wantDrive ? read(reader, unit) : null;
        // Keep the native gallon convention. Never label a metric reading as MPG.
        boolean supported = units != null && (units == 2 || units == 3);
        if (wantAverage) out.put(AVERAGE, supported ? mpg(reader, average, averageDigits) : UNKNOWN);
        if (wantDrive) out.put(DRIVE, supported ? mpg(reader, drive, driveDigits) : UNKNOWN);
        if (keys.contains(LABEL)) out.put(LABEL, "Drive Avg");
        out.put(SAMPLE, Long.toString(nowMs));
    }

    public static void clear(Map<String, String> values) {
        values.remove(AVERAGE);
        values.remove(DRIVE);
        values.remove(LABEL);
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
