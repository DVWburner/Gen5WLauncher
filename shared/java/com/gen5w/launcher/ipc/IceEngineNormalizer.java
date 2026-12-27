package com.gen5w.launcher.ipc;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java ICE / Gas / N-Series engine telemetry decoder and normalizer (zero Android deps).
 *
 * Verified against live US Elantra N (wp_daudioplus_cn7npe_us, Android 4.4.2, FW 20260903)
 * captures (0.6.5-ice-test + NDash v9) and HKMC Gen5W framework smali (INModeListener, ITM_HSCANService, IBCMService):
 * - onOilCoolantTemperature(byte[2]): event-driven (10-40s quiet idle gaps -> hold last valid);
 *   oil_c = u8 * 0.75 - 40.0, coolant_c = u8 * 0.75 - 48.0. Confirmed on A5 BC -> 83.75 C / 93.0 C.
 * - onGForceDataReceived(byte[8]): 5 Hz; 0.005 m/s^2 per LSB (= 0.0005098581 G/LSB), 16-bit BE
 *   offset-binary centered at 0x8000: b[0..1] = lateral G, b[4..5] = longitudinal G.
 * - onPowerTorqueTurboBoostReceived(byte[8]): 5 Hz; b[0] = torque raw (u8 * 0.2 kgf*m -> lb-ft),
 *   b[2..3] = engine RPM (u16 LE * 0.25 rpm/LSB, matching EMS11 SG_ N : 16|16@1+), power derived from
 *   torque * rpm / 5252; b[5] boost strictly range-checked (idle 0x2E rejected pending load capture).
 */
public final class IceEngineNormalizer {
    public static final double OIL_TEMP_SCALE_C = 0.75;
    public static final double OIL_TEMP_OFFSET_C = -40.0;
    public static final double COOLANT_TEMP_SCALE_C = 0.75;
    public static final double COOLANT_TEMP_OFFSET_C = -48.0;

    public static final double GFORCE_LSB_G = 0.005 / 9.80665;
    public static final double KGFM_TO_LBFT = 7.23301385;
    public static final double BAR_TO_PSI = 14.5037738;
    public static final double HP_DIVISOR = 5252.0;

    /** Fast 5 Hz NMode streams (RPM / Power / Torque / Boost / G-force) expire if silent > 10s. */
    public static final long FAST_STREAM_STALE_MS = 10_000L;

    public static final String KEY_RPM = "engine.rpm";
    public static final String KEY_OIL_TEMP = "engine.oil_temp";
    public static final String KEY_COOLANT_TEMP = "engine.coolant_temp";
    public static final String KEY_BOOST_PSI = "engine.boost_psi";
    public static final String KEY_POWER_HP = "engine.power_hp";
    public static final String KEY_TORQUE_LBFT = "engine.torque_lbft";
    public static final String KEY_G_LONG = "engine.g_long";
    public static final String KEY_G_LAT = "engine.g_lat";
    public static final String KEY_RUNNING = "engine.running";
    public static final String KEY_MIL = "engine.mil";
    public static final String KEY_OIL_STATUS = "engine.oil_status";
    public static final String KEY_FUEL_LEVEL = "fuel.level";
    public static final String KEY_FUEL_DISP_LEVEL = "fuel.disp_level";
    public static final String KEY_FUEL_RANGE = "fuel.range";
    public static final String KEY_FUEL_AVG_ECONOMY = "fuel.avg_economy";
    public static final String KEY_FUEL_AVG_ECONOMY_UNIT = "fuel.avg_economy_unit";
    public static final String KEY_FUEL_LOW_WARN = "fuel.low_warn";
    public static final String KEY_GEAR_POSITION = "gear.position";

    // Diagnostic verification keys (populated only while explicitly requested, e.g. ICE Test dialog)
    public static final String KEY_RAW_POWER_HEX = "engine.raw_power_hex";
    public static final String KEY_RAW_THERMAL_HEX = "engine.raw_thermal_hex";
    public static final String KEY_RAW_GFORCE_HEX = "engine.raw_gforce_hex";
    public static final String KEY_NMODE_STATUS = "engine.nmode_status";

    private static final Set<String> NMODE_KEYS = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            KEY_RPM,
            KEY_OIL_TEMP, "engine.oil_temp_c", "engine.oil_temp_f",
            KEY_COOLANT_TEMP, "engine.coolant_temp_c", "engine.coolant_temp_f",
            KEY_BOOST_PSI,
            KEY_POWER_HP,
            KEY_TORQUE_LBFT,
            KEY_G_LONG,
            KEY_G_LAT,
            KEY_RAW_POWER_HEX,
            KEY_RAW_THERMAL_HEX,
            KEY_RAW_GFORCE_HEX,
            KEY_NMODE_STATUS
    )));

    private static final Set<String> DIAG_HEX_KEYS = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            KEY_RAW_POWER_HEX,
            KEY_RAW_THERMAL_HEX,
            KEY_RAW_GFORCE_HEX,
            KEY_NMODE_STATUS
    )));

    private static final List<String> ALL_DIAGNOSTIC_KEYS = Collections.unmodifiableList(Arrays.asList(
            KEY_RPM,
            KEY_OIL_TEMP,
            KEY_COOLANT_TEMP,
            KEY_BOOST_PSI,
            KEY_POWER_HP,
            KEY_TORQUE_LBFT,
            KEY_G_LONG,
            KEY_G_LAT,
            KEY_RUNNING,
            KEY_MIL,
            KEY_OIL_STATUS,
            KEY_FUEL_LEVEL,
            KEY_FUEL_DISP_LEVEL,
            KEY_FUEL_RANGE,
            KEY_FUEL_AVG_ECONOMY,
            KEY_FUEL_AVG_ECONOMY_UNIT,
            KEY_FUEL_LOW_WARN,
            KEY_GEAR_POSITION,
            KEY_RAW_POWER_HEX,
            KEY_RAW_THERMAL_HEX,
            KEY_RAW_GFORCE_HEX,
            KEY_NMODE_STATUS
    ));

    private IceEngineNormalizer() {
    }

    public static List<String> allDiagnosticKeys() {
        return ALL_DIAGNOSTIC_KEYS;
    }

    public static boolean isIceTelemetryKey(String key) {
        if (key == null) return false;
        String k = key.trim();
        return k.startsWith("engine.")
                || k.startsWith("fuel.")
                || KEY_GEAR_POSITION.equals(k)
                || "gear.type".equals(k);
    }

    public static boolean isNModeRequested(Set<String> demandKeys) {
        if (demandKeys == null || demandKeys.isEmpty()) {
            return false;
        }
        for (String k : demandKeys) {
            if (k != null && NMODE_KEYS.contains(k.trim())) {
                return true;
            }
        }
        return false;
    }

    public static boolean isIceHscanRequested(Set<String> demandKeys) {
        if (demandKeys == null || demandKeys.isEmpty()) {
            return false;
        }
        for (String k : demandKeys) {
            if (isIceTelemetryKey(k)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isDiagnosticHexRequested(Set<String> demandKeys) {
        if (demandKeys == null || demandKeys.isEmpty()) {
            return false;
        }
        for (String k : demandKeys) {
            if (k != null && DIAG_HEX_KEYS.contains(k.trim())) {
                return true;
            }
        }
        return false;
    }

    public static void clearIceKeys(Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            return;
        }
        Iterator<String> it = values.keySet().iterator();
        while (it.hasNext()) {
            if (isIceTelemetryKey(it.next())) {
                it.remove();
            }
        }
    }

    // ---- Decoded Value Holders ----

    public static final class ThermalReading {
        public final Double oilTempC;
        public final Double coolantTempC;

        public ThermalReading(Double oilTempC, Double coolantTempC) {
            this.oilTempC = oilTempC;
            this.coolantTempC = coolantTempC;
        }
    }

    public static final class PowerReading {
        public final Integer rpm;
        public final Double boostPsi;
        public final Double powerHp;
        public final Double torqueLbFt;

        public PowerReading(Integer rpm, Double boostPsi, Double powerHp, Double torqueLbFt) {
            this.rpm = rpm;
            this.boostPsi = boostPsi;
            this.powerHp = powerHp;
            this.torqueLbFt = torqueLbFt;
        }
    }

    public static final class GForceReading {
        public final Double gLong;
        public final Double gLat;

        public GForceReading(Double gLong, Double gLat) {
            this.gLong = gLong;
            this.gLat = gLat;
        }
    }

    public static final class FuelEconomyReading {
        public final String value;
        public final String unit;

        public FuelEconomyReading(String value, String unit) {
            this.value = value;
            this.unit = unit;
        }
    }

    /**
     * Event-driven thermal hold state for onOilCoolantTemperature(byte[2]).
     * Holds the last valid oil and coolant temperatures across 10-40s+ quiet idle gaps
     * until explicitly reset (e.g. when INModeListener unregisters).
     */
    public static final class ThermalHoldState {
        private Double lastOilTempC;
        private Double lastCoolantTempC;
        private long lastOilAtMs;
        private long lastCoolantAtMs;
        private int callbackCount;
        private String lastRawHex = "";

        public synchronized void update(byte[] data, long nowMs) {
            if (data == null || data.length == 0) {
                return;
            }
            callbackCount++;
            lastRawHex = formatHex(data);
            ThermalReading r = decodeOilCoolantTemperature(data);
            if (r.oilTempC != null) {
                lastOilTempC = r.oilTempC;
                lastOilAtMs = nowMs;
            }
            if (r.coolantTempC != null) {
                lastCoolantTempC = r.coolantTempC;
                lastCoolantAtMs = nowMs;
            }
        }

        public synchronized void emit(Map<String, String> out) {
            if (out == null) {
                return;
            }
            if (lastOilTempC != null) {
                out.put(KEY_OIL_TEMP, formatTempC(lastOilTempC.doubleValue()));
            }
            if (lastCoolantTempC != null) {
                out.put(KEY_COOLANT_TEMP, formatTempC(lastCoolantTempC.doubleValue()));
            }
        }

        public synchronized Double getLastOilTempC() {
            return lastOilTempC;
        }

        public synchronized Double getLastCoolantTempC() {
            return lastCoolantTempC;
        }

        public synchronized long getLastOilAtMs() {
            return lastOilAtMs;
        }

        public synchronized long getLastCoolantAtMs() {
            return lastCoolantAtMs;
        }

        public synchronized int getCallbackCount() {
            return callbackCount;
        }

        public synchronized String getLastRawHex() {
            return lastRawHex;
        }

        public synchronized void reset() {
            lastOilTempC = null;
            lastCoolantTempC = null;
            lastOilAtMs = 0L;
            lastCoolantAtMs = 0L;
            callbackCount = 0;
            lastRawHex = "";
        }
    }

    /**
     * Separate fast-stream hold state for 5 Hz power/RPM and G-force callbacks.
     * Expires if silent longer than {@link #FAST_STREAM_STALE_MS} while leaving thermal temps untouched.
     */
    public static final class FastStreamState {
        private PowerReading lastPower;
        private long lastPowerAtMs;
        private int powerCount;
        private String lastPowerHex = "";

        private GForceReading lastGForce;
        private long lastGForceAtMs;
        private int gForceCount;
        private String lastGForceHex = "";

        public synchronized void updatePower(byte[] data, long nowMs) {
            if (data == null || data.length == 0) {
                return;
            }
            powerCount++;
            lastPowerHex = formatHex(data);
            lastPower = decodePowerTorqueTurboBoost(data);
            lastPowerAtMs = nowMs;
        }

        public synchronized void updateGForce(byte[] data, long nowMs) {
            if (data == null || data.length == 0) {
                return;
            }
            gForceCount++;
            lastGForceHex = formatHex(data);
            lastGForce = decodeGForce(data);
            lastGForceAtMs = nowMs;
        }

        public synchronized void emit(Map<String, String> out, long nowMs) {
            if (out == null) {
                return;
            }
            if (lastPower != null && isFresh(lastPowerAtMs, nowMs, FAST_STREAM_STALE_MS)) {
                if (lastPower.rpm != null) {
                    out.put(KEY_RPM, String.valueOf(lastPower.rpm.intValue()));
                }
                if (lastPower.boostPsi != null) {
                    out.put(KEY_BOOST_PSI, formatOneDecimal(lastPower.boostPsi.doubleValue()));
                }
                if (lastPower.powerHp != null) {
                    out.put(KEY_POWER_HP, formatCompact(lastPower.powerHp.doubleValue()));
                }
                if (lastPower.torqueLbFt != null) {
                    out.put(KEY_TORQUE_LBFT, formatCompact(lastPower.torqueLbFt.doubleValue()));
                }
            }
            if (lastGForce != null && isFresh(lastGForceAtMs, nowMs, FAST_STREAM_STALE_MS)) {
                if (lastGForce.gLong != null) {
                    out.put(KEY_G_LONG, formatTwoDecimals(lastGForce.gLong.doubleValue()));
                }
                if (lastGForce.gLat != null) {
                    out.put(KEY_G_LAT, formatTwoDecimals(lastGForce.gLat.doubleValue()));
                }
            }
        }

        public synchronized Integer getFreshRpm(long nowMs) {
            if (lastPower != null && isFresh(lastPowerAtMs, nowMs, FAST_STREAM_STALE_MS)) {
                return lastPower.rpm;
            }
            return null;
        }

        public synchronized int getPowerCount() {
            return powerCount;
        }

        public synchronized int getGForceCount() {
            return gForceCount;
        }

        public synchronized String getLastPowerHex() {
            return lastPowerHex;
        }

        public synchronized String getLastGForceHex() {
            return lastGForceHex;
        }

        public synchronized void reset() {
            lastPower = null;
            lastPowerAtMs = 0L;
            powerCount = 0;
            lastPowerHex = "";
            lastGForce = null;
            lastGForceAtMs = 0L;
            gForceCount = 0;
            lastGForceHex = "";
        }

        private static boolean isFresh(long sampleMs, long nowMs, long maxAgeMs) {
            if (sampleMs <= 0L) return false;
            long age = nowMs - sampleMs;
            return age >= 0L && age <= maxAgeMs;
        }
    }

    // ---- NMode Packet Decoders ----

    /**
     * Decodes {@code onOilCoolantTemperature(byte[2])}.
     * byte[0] = Oil Temp (u8 * 0.75 - 40.0 C), byte[1] = Coolant Temp (u8 * 0.75 - 48.0 C).
     * Rejects 0x00 and 0xFF sentinels and out-of-range temperatures.
     */
    public static ThermalReading decodeOilCoolantTemperature(byte[] data) {
        if (data == null || data.length < 2) {
            return new ThermalReading(null, null);
        }
        Double oil = decodeOilTempC(data[0] & 0xFF);
        Double coolant = decodeCoolantTempC(data[1] & 0xFF);
        return new ThermalReading(oil, coolant);
    }

    public static Double decodeOilTempC(int rawU8) {
        if (rawU8 <= 0 || rawU8 >= 0xFF) {
            return null;
        }
        double c = rawU8 * OIL_TEMP_SCALE_C + OIL_TEMP_OFFSET_C;
        if (c < -35.0 || c > 150.0) {
            return null;
        }
        return Double.valueOf(c);
    }

    public static Double decodeCoolantTempC(int rawU8) {
        if (rawU8 <= 0 || rawU8 >= 0xFF) {
            return null;
        }
        double c = rawU8 * COOLANT_TEMP_SCALE_C + COOLANT_TEMP_OFFSET_C;
        if (c < -35.0 || c > 150.0) {
            return null;
        }
        return Double.valueOf(c);
    }

    /**
     * Decodes {@code onPowerTorqueTurboBoostReceived(byte[8])}.
     * Verified against live US Elantra N captures (0B 0B 08 0B 6A 2E 4C 8B cold, 0A 0B 0C 0A 6A 2E 4C 8B warm)
     * and NDash idle byte-change mask (0|1|2|3|4|6 varying; 5 & 7 static):
     * - data[0]: indicated torque raw (u8 * 0.2 kgf*m -> lb-ft; 0xFF invalid)
     * - data[2..3]: engine RPM (u16 LE * 0.25 rpm/LSB, matching Hyundai EMS11 SG_ N : 16|16@1+;
     *   0x0B08 -> 706 rpm cold/warming, 0x0A0C -> 643 rpm warm Normal idle; 0xFFFF/0x3FFF invalid)
     * - data[5]: provisional turbo boost raw (u8 * 0.1 bar -> PSI; strictly rejects 0xFF and >45 PSI
     *   such as idle 0x2E so unverified values stay "--" until confirmed under boost)
     * - powerHp: derived from valid torqueLbFt * rpm / 5252.0 (0..1500 hp)
     */
    public static PowerReading decodePowerTorqueTurboBoost(byte[] data) {
        if (data == null || data.length < 8 || isAllFF(data, 8)) {
            return new PowerReading(null, null, null, null);
        }

        int rawTorque = data[0] & 0xFF;
        Double torqueLbFt = null;
        if (rawTorque != 0xFF) {
            double lbft = rawTorque * 0.2 * KGFM_TO_LBFT;
            if (lbft >= 0.0 && lbft <= 1000.0) {
                torqueLbFt = Double.valueOf(lbft);
            }
        }

        int rawRpmU16 = ((data[3] & 0xFF) << 8) | (data[2] & 0xFF);
        Integer rpm = null;
        if (rawRpmU16 != 0xFFFF && rawRpmU16 != 0x3FFF) {
            int r = (int) Math.round(rawRpmU16 * 0.25);
            if (r >= 0 && r <= 12000) {
                rpm = Integer.valueOf(r);
            }
        }

        int rawBoost = data[5] & 0xFF;
        Double boostPsi = null;
        if (rawBoost != 0xFF) {
            double psi = rawBoost * 0.1 * BAR_TO_PSI;
            if (psi >= 0.0 && psi <= 45.0) {
                boostPsi = Double.valueOf(psi);
            }
        }

        Double powerHp = null;
        if (rpm != null && torqueLbFt != null) {
            double hp = (torqueLbFt.doubleValue() * rpm.intValue()) / HP_DIVISOR;
            if (hp >= 0.0 && hp <= 1500.0) {
                powerHp = Double.valueOf(hp);
            }
        }

        return new PowerReading(rpm, boostPsi, powerHp, torqueLbFt);
    }

    /**
     * Decodes {@code onGForceDataReceived(byte[8])}.
     * Verified against live US Elantra N captures (7E AC 00 09 80 0C 41 AB, 7E AC 00 08 7F E0 41 AB)
     * and NDash idle byte-change mask (1|3|4|5) with scale 0.005 m/s^2 per LSB (= 0.0005098581 G/LSB):
     * - data[0..1]: lateral G (16-bit BE, 0x8000 offset-binary; 0x7EAC -> -0.173 G; NDash 0x7F96..0x7FB2 -> b[1] varies)
     * - data[4..5]: longitudinal G (16-bit BE, 0x8000 offset-binary; 0x800C -> +0.006 G, 0x7FE0 -> -0.016 G; crosses 0x8000 -> b[4..5] vary)
     */
    public static GForceReading decodeGForce(byte[] data) {
        if (data == null || data.length < 8 || isAllFF(data, 8)) {
            return new GForceReading(null, null);
        }
        int rawLat = ((data[0] & 0xFF) << 8) | (data[1] & 0xFF);
        int rawLong = ((data[4] & 0xFF) << 8) | (data[5] & 0xFF);
        return new GForceReading(decodeGForceAxis(rawLong), decodeGForceAxis(rawLat));
    }

    public static Double decodeGForceAxis(int rawU16) {
        int u = rawU16 & 0xFFFF;
        if (u == 0x0000 || u == 0xFFFF || u == 0x7FFF) {
            return null;
        }
        // Bosch/HKMC IMU 16-bit offset-binary centered at 0x8000 (32768 = 0.000 G)
        int counts = u - 0x8000;
        double g = counts * GFORCE_LSB_G;
        if (Double.isNaN(g) || Double.isInfinite(g) || Math.abs(g) > 4.0) {
            return null;
        }
        return Double.valueOf(g);
    }

    // ---- HSCAN & BCM Read-Only Value Normalizers ----

    public static String normalizeFuelLevel(Integer raw) {
        if (raw == null) return null;
        int v = raw.intValue();
        if (v < 0 || v == 0xFF || v == 0xFFFF || v > 1000) {
            return null;
        }
        return String.valueOf(v);
    }

    public static String normalizeFuelDispLevel(Integer raw) {
        if (raw == null) return null;
        int v = raw.intValue();
        if (v < 0 || v == 0xFF || v == 0xFFFF || v > 100) {
            return null;
        }
        return String.valueOf(v);
    }

    public static String normalizeFuelRangeKm(Integer raw) {
        if (raw == null) return null;
        int v = raw.intValue();
        if (v < 0 || v == 0xFFF || v == 0xFFFF || v >= 2500) {
            return null;
        }
        return String.valueOf(v);
    }

    public static String normalizeLowFuelWarn(Integer raw) {
        if (raw == null) return null;
        int v = raw.intValue() & 0xFF;
        if (v == 0 || v == 1) {
            return String.valueOf(v);
        }
        return null;
    }

    public static String normalizeAvgFuelEconomy(Float raw) {
        if (raw == null) return null;
        float v = raw.floatValue();
        if (Float.isNaN(v) || Float.isInfinite(v) || v < 0f || v >= 255f) {
            return null;
        }
        return formatOneDecimal(v);
    }

    /**
     * Resolves ICE fuel economy and unit across HSCAN getters, falling back to
     * {@code getCurrentFuelEconomy(ecoType)} / {@code get10sFuelEconomy(ecoType)} when
     * {@code getAvgFuel()} is 0.0 or unavailable, and avoiding a misleading default "km/L"
     * label when {@code getAvgFuel()==0.0} and {@code getAvgFCU()==0} on a US miles car.
     */
    public static FuelEconomyReading resolveFuelEconomy(
            Float avgFuel,
            Integer avgFcu,
            Float currentEcon,
            Double econ10s,
            boolean carIsMiles) {
        String defaultUnit = carIsMiles ? "MPG" : "km/L";
        String fcuUnit = normalizeAvgFcuUnit(avgFcu);

        if (isPositiveEconomy(avgFuel)) {
            return new FuelEconomyReading(
                    formatOneDecimal(avgFuel.doubleValue()),
                    fcuUnit != null ? fcuUnit : defaultUnit);
        }
        if (isPositiveEconomy(currentEcon)) {
            return new FuelEconomyReading(formatOneDecimal(currentEcon.doubleValue()), defaultUnit);
        }
        if (econ10s != null && !Double.isNaN(econ10s.doubleValue())
                && !Double.isInfinite(econ10s.doubleValue())
                && econ10s.doubleValue() > 0.0 && econ10s.doubleValue() < 255.0) {
            return new FuelEconomyReading(formatOneDecimal(econ10s.doubleValue()), defaultUnit);
        }
        String zeroAvg = normalizeAvgFuelEconomy(avgFuel);
        if (zeroAvg != null) {
            String unit = (avgFcu != null && avgFcu.intValue() != 0 && fcuUnit != null) ? fcuUnit : defaultUnit;
            return new FuelEconomyReading(zeroAvg, unit);
        }
        return new FuelEconomyReading(null, (avgFcu != null && avgFcu.intValue() != 0) ? fcuUnit : null);
    }

    private static boolean isPositiveEconomy(Float raw) {
        if (raw == null) return false;
        float v = raw.floatValue();
        return !Float.isNaN(v) && !Float.isInfinite(v) && v > 0f && v < 255f;
    }

    /**
     * Maps {@code ITM_HSCANService.getAvgFCU()} / {@code TM_HSCANAdapter$ECO_TYPE}:
     * 0 = km/L, 1 = US MPG, 2 = UK MPG, 3 = L/100km.
     */
    public static String normalizeAvgFcuUnit(Integer raw) {
        if (raw == null) return null;
        switch (raw.intValue()) {
            case 0: return "km/L";
            case 1: return "MPG";
            case 2: return "MPG (UK)";
            case 3: return "L/100km";
            default: return null;
        }
    }

    /**
     * Maps {@code ITM_HSCANService.getGearPosition()} / {@code TM_HSCANDefine$GEAR_SEL_DISP}:
     * 0 = P, 1 = B, 2 = ECO, 5 = D, 6 = N, 7 = R (rejects 9 = NOT_DISPLAY_CLUSTER and 0xFF).
     */
    public static String normalizeGearPosition(Integer raw) {
        if (raw == null) return null;
        switch (raw.intValue()) {
            case 0: return "P";
            case 1: return "B";
            case 2: return "ECO";
            case 5: return "D";
            case 6: return "N";
            case 7: return "R";
            default: return null;
        }
    }

    public static String normalizeMilStatus(Integer raw) {
        if (raw == null) return null;
        int v = raw.intValue();
        if (v == 0 || v == 1) {
            return String.valueOf(v);
        }
        return null;
    }

    public static String normalizeEngineRunning(Boolean raw) {
        if (raw == null) return null;
        return raw.booleanValue() ? "1" : "0";
    }

    /**
     * Resolves engine running state cleanly across live NMode RPM, HSCAN {@code getVehicleStartStatus()},
     * and BCM {@code getEngineStatus()} (which returns false on newer Gen5W BCMServiceV2 firmware).
     */
    public static String resolveEngineRunning(Boolean hscanVehicleStart, Boolean bcmEngineStatus, Integer liveRpm) {
        if (liveRpm != null && liveRpm.intValue() > 200) {
            return "1";
        }
        if (Boolean.TRUE.equals(hscanVehicleStart) || Boolean.TRUE.equals(bcmEngineStatus)) {
            return "1";
        }
        if (liveRpm != null && liveRpm.intValue() == 0) {
            return "0";
        }
        if (hscanVehicleStart != null) {
            return hscanVehicleStart.booleanValue() ? "1" : "0";
        }
        return normalizeEngineRunning(bcmEngineStatus);
    }

    public static String normalizeOilStatus(Integer raw) {
        if (raw == null) return null;
        int v = raw.intValue() & 0xFF;
        if (v == 0xFF) {
            return null;
        }
        return String.valueOf(v);
    }

    // ---- Formatting Helpers ----

    public static String formatHex(byte[] data) {
        if (data == null || data.length == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(data.length * 3 - 1);
        for (int i = 0; i < data.length; i++) {
            if (i > 0) sb.append(' ');
            int b = data[i] & 0xFF;
            sb.append(HEX_CHARS[(b >>> 4) & 0xF]);
            sb.append(HEX_CHARS[b & 0xF]);
        }
        return sb.toString();
    }

    public static String formatNModeStatus(boolean registered, int pwrCount, int thmCount, int gfCount, String note) {
        if (registered) {
            return "LISTENING (pwr=" + pwrCount + ", thm=" + thmCount + ", gf=" + gfCount + ")";
        }
        if (note != null && !note.trim().isEmpty()) {
            return note.trim();
        }
        return "IDLE";
    }

    public static String formatTempC(double tempC) {
        // Preserve 0.25 C precision (0.75 C steps -> .0, .25, .5, .75) so F conversion stays exact (e.g. 24.5C = 76.1F)
        double rounded = Math.round(tempC * 100.0) / 100.0;
        if (Math.abs(rounded - Math.round(rounded)) < 0.005) {
            return String.valueOf(Math.round(rounded));
        }
        String s = String.format(Locale.US, "%.2f", rounded);
        if (s.endsWith("0")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static String formatOneDecimal(double v) {
        return String.format(Locale.US, "%.1f", v);
    }

    private static String formatTwoDecimals(double v) {
        // Avoid "-0.00"
        double clean = Math.abs(v) < 0.005 ? 0.0 : v;
        return String.format(Locale.US, "%.2f", clean);
    }

    private static String formatCompact(double v) {
        if (Math.abs(v - Math.round(v)) < 0.05) {
            return String.valueOf(Math.round(v));
        }
        String s = String.format(Locale.US, "%.1f", v);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    private static boolean isAllFF(byte[] data, int len) {
        for (int i = 0; i < len; i++) {
            if ((data[i] & 0xFF) != 0xFF) {
                return false;
            }
        }
        return true;
    }

    private static final char[] HEX_CHARS = "0123456789ABCDEF".toCharArray();
}
