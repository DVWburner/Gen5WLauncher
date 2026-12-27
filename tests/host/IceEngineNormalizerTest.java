package com.gen5w.launcher.ipc;

import com.gen5w.launcher.model.DistanceUnitNormalizer;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Host JVM unit tests for ICE / Gas / N-Series telemetry decoding, thermal hold semantics,
 * sentinel validation, demand gating, and unit normalization.
 */
public final class IceEngineNormalizerTest {
    private static void expect(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }

    private static void expectNear(double expected, Double actual, double eps) {
        if (actual == null || Double.isNaN(actual.doubleValue())
                || Math.abs(expected - actual.doubleValue()) > eps) {
            throw new AssertionError("Expected ~" + expected + " (±" + eps + "), got " + actual);
        }
    }

    public static void main(String[] args) {
        testOilAndCoolantMath();
        testThermalHoldVsFastStreamExpiry();
        testPowerTorqueTurboBoostDecode();
        testGForceDecode();
        testHscanAndBcmNormalizers();
        testDemandGatingAndClear();
        testHexAndStatusFormatting();
        testTemperatureAndDistanceUnitIntegration();
        System.out.println("PASS: IceEngineNormalizerTest (all ICE telemetry assertions passed)");
    }

    private static void testOilAndCoolantMath() {
        // Verified against owner's US Elantra N NDash log (59.00/59.75 C oil, 64.50/65.25 C coolant)
        IceEngineNormalizer.ThermalReading t1 = IceEngineNormalizer.decodeOilCoolantTemperature(
                new byte[] { (byte) 132, (byte) 150 });
        expectNear(59.00, t1.oilTempC, 1e-6);
        expectNear(64.50, t1.coolantTempC, 1e-6);

        IceEngineNormalizer.ThermalReading t2 = IceEngineNormalizer.decodeOilCoolantTemperature(
                new byte[] { (byte) 133, (byte) 151 });
        expectNear(59.75, t2.oilTempC, 1e-6);
        expectNear(65.25, t2.coolantTempC, 1e-6);

        // Verified against owner's live photo: Oil 76.1 F (24.5 C = 86), Coolant 110.3 F (43.5 C = 122)
        IceEngineNormalizer.ThermalReading photo = IceEngineNormalizer.decodeOilCoolantTemperature(
                new byte[] { (byte) 86, (byte) 122 });
        expectNear(24.50, photo.oilTempC, 1e-6);
        expectNear(43.50, photo.coolantTempC, 1e-6);
        expectNear(76.1, Double.valueOf(photo.oilTempC.doubleValue() * 9.0 / 5.0 + 32.0), 1e-6);
        expectNear(110.3, Double.valueOf(photo.coolantTempC.doubleValue() * 9.0 / 5.0 + 32.0), 1e-6);

        // Sentinel & bounds rejection: 0x00, 0xFF, short/null payloads, >150 C
        expect(null, IceEngineNormalizer.decodeOilTempC(0x00));
        expect(null, IceEngineNormalizer.decodeOilTempC(0xFF));
        expect(null, IceEngineNormalizer.decodeOilTempC(0xFE)); // 150.5 C > 150 C
        expect(null, IceEngineNormalizer.decodeCoolantTempC(0x00));
        expect(null, IceEngineNormalizer.decodeCoolantTempC(0xFF));

        IceEngineNormalizer.ThermalReading bad = IceEngineNormalizer.decodeOilCoolantTemperature(
                new byte[] { (byte) 0xFF, (byte) 0xFF });
        expect(null, bad.oilTempC);
        expect(null, bad.coolantTempC);

        IceEngineNormalizer.ThermalReading shortPkt = IceEngineNormalizer.decodeOilCoolantTemperature(
                new byte[] { (byte) 132 });
        expect(null, shortPkt.oilTempC);
        expect(null, shortPkt.coolantTempC);
    }

    private static void testThermalHoldVsFastStreamExpiry() {
        IceEngineNormalizer.ThermalHoldState thermal = new IceEngineNormalizer.ThermalHoldState();
        IceEngineNormalizer.FastStreamState fast = new IceEngineNormalizer.FastStreamState();

        // Initial packet at t = 18_474 ms
        thermal.update(new byte[] { (byte) 132, (byte) 151 }, 18_474L);
        byte[] powerIdle = new byte[] {
                0x02, 0x00, 0x0D, 0x54, // b[0]=2 (~2.9 lb-ft), b[2..3]=3412 -> 853 RPM
                0x00, 0x00, 0x00, 0x00  // b[5]=0 -> 0.0 PSI
        };
        fast.updatePower(powerIdle, 18_474L);

        // 39+ seconds quiet idle gap (matching NDash tail_ms=39085):
        // thermal MUST STILL HOLD last valid reading; fast 5Hz RPM MUST expire cleanly!
        Map<String, String> outAfter40s = new LinkedHashMap<String, String>();
        fast.emit(outAfter40s, 58_500L);
        thermal.emit(outAfter40s);
        expect(null, outAfter40s.get(IceEngineNormalizer.KEY_RPM));
        expect("59", outAfter40s.get(IceEngineNormalizer.KEY_OIL_TEMP));
        expect("65.25", outAfter40s.get(IceEngineNormalizer.KEY_COOLANT_TEMP));

        // Partial update where oil byte is 0xFF sentinel MUST preserve previous valid oil temp
        thermal.update(new byte[] { (byte) 0xFF, (byte) 150 }, 60_000L);
        Map<String, String> outPartial = new LinkedHashMap<String, String>();
        thermal.emit(outPartial);
        expect("59", outPartial.get(IceEngineNormalizer.KEY_OIL_TEMP));
        expect("64.5", outPartial.get(IceEngineNormalizer.KEY_COOLANT_TEMP));
        expect(Integer.valueOf(2), Integer.valueOf(thermal.getCallbackCount()));
        expect("FF 96", thermal.getLastRawHex());

        // Reset on unregister clears held values
        thermal.reset();
        fast.reset();
        Map<String, String> outAfterReset = new LinkedHashMap<String, String>();
        thermal.emit(outAfterReset);
        fast.emit(outAfterReset, 60_100L);
        expect(true, outAfterReset.isEmpty());
    }

    private static void testPowerTorqueTurboBoostDecode() {
        // Idle sample: torque b[0]=4 (5.8 lb-ft), RPM b[2..3]=0x0D54 (3412 * 0.25 = 853 RPM), boost b[5]=0 (0.0 PSI)
        byte[] idle = new byte[] { 0x04, 0x00, 0x0D, 0x54, 0x00, 0x00, 0x00, 0x00 };
        IceEngineNormalizer.PowerReading pIdle = IceEngineNormalizer.decodePowerTorqueTurboBoost(idle);
        expect(Integer.valueOf(853), pIdle.rpm);
        expectNear(5.786, pIdle.torqueLbFt, 0.05);
        expectNear(0.94, pIdle.powerHp, 0.05);
        expectNear(0.0, pIdle.boostPsi, 1e-6);

        // Under load: torque b[0]=166 (~240 lb-ft), RPM b[2..3]=0x4A38 (19000 * 0.25 = 4750 RPM), boost b[5]=10 (1.0 bar = 14.5 PSI)
        byte[] load = new byte[] { (byte) 166, 0x00, 0x4A, 0x38, 0x00, 0x0A, 0x00, 0x00 };
        IceEngineNormalizer.PowerReading pLoad = IceEngineNormalizer.decodePowerTorqueTurboBoost(load);
        expect(Integer.valueOf(4750), pLoad.rpm);
        expectNear(240.1, pLoad.torqueLbFt, 0.2);
        expectNear(217.2, pLoad.powerHp, 0.5);
        expectNear(14.50, pLoad.boostPsi, 0.1);

        // All-0xFF sentinel frame rejected completely
        byte[] allFf = new byte[] {
                (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,
                (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF
        };
        IceEngineNormalizer.PowerReading pBad = IceEngineNormalizer.decodePowerTorqueTurboBoost(allFf);
        expect(null, pBad.rpm);
        expect(null, pBad.boostPsi);
        expect(null, pBad.powerHp);
        expect(null, pBad.torqueLbFt);

        // Individual 0xFF / 0x3FFF sentinels rejected without corrupting valid siblings
        byte[] partialBad = new byte[] { (byte) 0xFF, 0x00, 0x3F, (byte) 0xFF, 0x00, (byte) 0xFF, 0x00, 0x00 };
        IceEngineNormalizer.PowerReading pPartial = IceEngineNormalizer.decodePowerTorqueTurboBoost(partialBad);
        expect(null, pPartial.rpm);
        expect(null, pPartial.torqueLbFt);
        expect(null, pPartial.boostPsi);
        expect(null, pPartial.powerHp);
    }

    private static void testGForceDecode() {
        // Two's complement signed 16-bit matching NDash exact idle values:
        // lat = -106 counts (0xFF96) -> -0.054045 G; long = -17 counts (0xFFEF) -> -0.008668 G
        byte[] neg = new byte[] { 0x00, 0x00, (byte) 0xFF, (byte) 0x96, (byte) 0xFF, (byte) 0xEF, 0x00, 0x00 };
        IceEngineNormalizer.GForceReading gNeg = IceEngineNormalizer.decodeGForce(neg);
        expectNear(-0.054045, gNeg.gLat, 0.00001);
        expectNear(-0.008668, gNeg.gLong, 0.00001);

        // Positive crossing zero: lat = -78 (0xFFB2), long = +10 (0x000A) -> +0.005099 G
        byte[] pos = new byte[] { 0x00, 0x00, (byte) 0xFF, (byte) 0xB2, 0x00, 0x0A, 0x00, 0x00 };
        IceEngineNormalizer.GForceReading gPos = IceEngineNormalizer.decodeGForce(pos);
        expectNear(-0.039769, gPos.gLat, 0.00001);
        expectNear(0.005099, gPos.gLong, 0.00001);

        // Offset-binary centered at 0x8000: lat = 0x8000 - 106 = 0x7F96, long = 0x8000 + 10 = 0x800A
        byte[] off = new byte[] { 0x00, 0x00, 0x7F, (byte) 0x96, (byte) 0x80, 0x0A, 0x00, 0x00 };
        IceEngineNormalizer.GForceReading gOff = IceEngineNormalizer.decodeGForce(off);
        expectNear(-0.054045, gOff.gLat, 0.00001);
        expectNear(0.005099, gOff.gLong, 0.00001);

        // Sentinels & out-of-range rejected
        expect(null, IceEngineNormalizer.decodeGForceAxis(0xFFFF));
        expect(null, IceEngineNormalizer.decodeGForceAxis(0x7FFF));
        expect(null, IceEngineNormalizer.decodeGForceAxis(10000)); // > 5.0 G
    }

    private static void testHscanAndBcmNormalizers() {
        expect("72", IceEngineNormalizer.normalizeFuelLevel(Integer.valueOf(72)));
        expect(null, IceEngineNormalizer.normalizeFuelLevel(Integer.valueOf(0xFF)));
        expect(null, IceEngineNormalizer.normalizeFuelLevel(Integer.valueOf(0xFFFF)));
        expect(null, IceEngineNormalizer.normalizeFuelLevel(Integer.valueOf(-1)));

        expect("9", IceEngineNormalizer.normalizeFuelDispLevel(Integer.valueOf(9)));
        expect(null, IceEngineNormalizer.normalizeFuelDispLevel(Integer.valueOf(-1)));
        expect(null, IceEngineNormalizer.normalizeFuelDispLevel(Integer.valueOf(0xFF)));

        expect("412", IceEngineNormalizer.normalizeFuelRangeKm(Integer.valueOf(412)));
        expect(null, IceEngineNormalizer.normalizeFuelRangeKm(Integer.valueOf(0xFFFF)));
        expect(null, IceEngineNormalizer.normalizeFuelRangeKm(Integer.valueOf(0xFFF)));
        expect(null, IceEngineNormalizer.normalizeFuelRangeKm(Integer.valueOf(-1)));

        expect("0", IceEngineNormalizer.normalizeLowFuelWarn(Integer.valueOf(0)));
        expect("1", IceEngineNormalizer.normalizeLowFuelWarn(Integer.valueOf(1)));
        expect(null, IceEngineNormalizer.normalizeLowFuelWarn(Integer.valueOf(0xFF)));

        expect("28.4", IceEngineNormalizer.normalizeAvgFuelEconomy(Float.valueOf(28.42f)));
        expect(null, IceEngineNormalizer.normalizeAvgFuelEconomy(Float.valueOf(Float.NaN)));
        expect(null, IceEngineNormalizer.normalizeAvgFuelEconomy(Float.valueOf(255.0f)));
        expect(null, IceEngineNormalizer.normalizeAvgFuelEconomy(Float.valueOf(-1.0f)));

        expect("km/L", IceEngineNormalizer.normalizeAvgFcuUnit(Integer.valueOf(0)));
        expect("MPG", IceEngineNormalizer.normalizeAvgFcuUnit(Integer.valueOf(1)));
        expect("MPG (UK)", IceEngineNormalizer.normalizeAvgFcuUnit(Integer.valueOf(2)));
        expect("L/100km", IceEngineNormalizer.normalizeAvgFcuUnit(Integer.valueOf(3)));
        expect(null, IceEngineNormalizer.normalizeAvgFcuUnit(Integer.valueOf(0xFF)));

        expect("P", IceEngineNormalizer.normalizeGearPosition(Integer.valueOf(0)));
        expect("B", IceEngineNormalizer.normalizeGearPosition(Integer.valueOf(1)));
        expect("ECO", IceEngineNormalizer.normalizeGearPosition(Integer.valueOf(2)));
        expect("D", IceEngineNormalizer.normalizeGearPosition(Integer.valueOf(5)));
        expect("N", IceEngineNormalizer.normalizeGearPosition(Integer.valueOf(6)));
        expect("R", IceEngineNormalizer.normalizeGearPosition(Integer.valueOf(7)));
        expect(null, IceEngineNormalizer.normalizeGearPosition(Integer.valueOf(9))); // NOT_DISPLAY_CLUSTER
        expect(null, IceEngineNormalizer.normalizeGearPosition(Integer.valueOf(0xFF)));

        expect("0", IceEngineNormalizer.normalizeMilStatus(Integer.valueOf(0)));
        expect("1", IceEngineNormalizer.normalizeMilStatus(Integer.valueOf(1)));
        expect(null, IceEngineNormalizer.normalizeMilStatus(Integer.valueOf(0xFF)));

        expect("1", IceEngineNormalizer.normalizeEngineRunning(Boolean.TRUE));
        expect("0", IceEngineNormalizer.normalizeEngineRunning(Boolean.FALSE));
        expect(null, IceEngineNormalizer.normalizeEngineRunning(null));

        expect("1", IceEngineNormalizer.normalizeOilStatus(Integer.valueOf(1)));
        expect(null, IceEngineNormalizer.normalizeOilStatus(Integer.valueOf(0xFF)));
    }

    private static void testDemandGatingAndClear() {
        Set<String> evKeys = new HashSet<String>(Arrays.asList("hv.soc", "hv.range", "speed", "climate.driver_temp"));
        expect(Boolean.FALSE, Boolean.valueOf(IceEngineNormalizer.isNModeRequested(evKeys)));
        expect(Boolean.FALSE, Boolean.valueOf(IceEngineNormalizer.isIceHscanRequested(evKeys)));
        expect(Boolean.FALSE, Boolean.valueOf(IceEngineNormalizer.isDiagnosticHexRequested(evKeys)));

        // Fuel-only request must NOT activate INModeListener
        Set<String> fuelOnly = Collections.singleton("fuel.range");
        expect(Boolean.FALSE, Boolean.valueOf(IceEngineNormalizer.isNModeRequested(fuelOnly)));
        expect(Boolean.TRUE, Boolean.valueOf(IceEngineNormalizer.isIceHscanRequested(fuelOnly)));
        expect(Boolean.FALSE, Boolean.valueOf(IceEngineNormalizer.isDiagnosticHexRequested(fuelOnly)));

        // Engine RPM / oil temp activates INModeListener
        expect(Boolean.TRUE, Boolean.valueOf(IceEngineNormalizer.isNModeRequested(Collections.singleton("engine.rpm"))));
        expect(Boolean.TRUE, Boolean.valueOf(IceEngineNormalizer.isNModeRequested(Collections.singleton("engine.oil_temp"))));
        expect(Boolean.TRUE, Boolean.valueOf(IceEngineNormalizer.isDiagnosticHexRequested(
                new HashSet<String>(IceEngineNormalizer.allDiagnosticKeys()))));

        Map<String, String> map = new LinkedHashMap<String, String>();
        map.put("hv.soc", "80");
        map.put("engine.rpm", "853");
        map.put("fuel.range", "412");
        map.put("gear.position", "P");
        IceEngineNormalizer.clearIceKeys(map);
        expect(Collections.singletonMap("hv.soc", "80"), map);
    }

    private static void testHexAndStatusFormatting() {
        expect("0A 00 FF 96", IceEngineNormalizer.formatHex(new byte[] { 0x0A, 0x00, (byte) 0xFF, (byte) 0x96 }));
        expect("", IceEngineNormalizer.formatHex(null));
        expect("", IceEngineNormalizer.formatHex(new byte[0]));
        expect("LISTENING (pwr=42, thm=3, gf=42)",
                IceEngineNormalizer.formatNModeStatus(true, 42, 3, 42, "LISTENING"));
        expect("UNAVAILABLE (no SystemService)",
                IceEngineNormalizer.formatNModeStatus(false, 0, 0, 0, "UNAVAILABLE (no SystemService)"));
        expect("IDLE", IceEngineNormalizer.formatNModeStatus(false, 0, 0, 0, ""));
    }

    private static void testTemperatureAndDistanceUnitIntegration() {
        // Oil & coolant temp keys recognized by TemperatureNormalizer
        expect(Boolean.TRUE, Boolean.valueOf(TemperatureNormalizer.isTemperatureKey("engine.oil_temp")));
        expect(Boolean.TRUE, Boolean.valueOf(TemperatureNormalizer.isTemperatureKey("engine.coolant_temp")));
        expect(Boolean.TRUE, Boolean.valueOf(TemperatureNormalizer.isTemperatureKey("engine.oil_temp_f")));
        expect(Boolean.TRUE, Boolean.valueOf(TemperatureNormalizer.isTemperatureKey("engine.coolant_temp_c")));

        // Engine temp bounds: 0..150 C stays 0..150 in Celsius and converts to 32..302 in Fahrenheit
        double[] cStay = TemperatureNormalizer.alignTempBounds("engine.oil_temp", 0.0, 150.0, true);
        expectNear(0.0, Double.valueOf(cStay[0]), 0.01);
        expectNear(150.0, Double.valueOf(cStay[1]), 0.01);

        double[] cToF = TemperatureNormalizer.alignTempBounds("engine.oil_temp", 0.0, 150.0, false);
        expectNear(32.0, Double.valueOf(cToF[0]), 0.01);
        expectNear(302.0, Double.valueOf(cToF[1]), 0.01);

        // 32..300 F converts to ~0..148.9 C when car is Celsius
        double[] fToC = TemperatureNormalizer.alignTempBounds("engine.coolant_temp", 32.0, 300.0, true);
        expectNear(0.0, Double.valueOf(fToC[0]), 0.01);
        expectNear(148.89, Double.valueOf(fToC[1]), 0.05);

        // DistanceUnitNormalizer recognizes fuel.range and follows car mi/km
        expect(Boolean.TRUE, Boolean.valueOf(DistanceUnitNormalizer.isDistanceKey("fuel.range")));
        expect(Boolean.TRUE, Boolean.valueOf(DistanceUnitNormalizer.isDistanceOrSpeedKey("fuel.range")));
        expect(Boolean.TRUE, Boolean.valueOf(DistanceUnitNormalizer.shouldUseMilesForDisplay("fuel.range", "", "mi", false)));
        expect(Boolean.FALSE, Boolean.valueOf(DistanceUnitNormalizer.shouldUseMilesForDisplay("fuel.range", "", "km", true)));
        expect(Boolean.TRUE, Boolean.valueOf(DistanceUnitNormalizer.shouldUseMilesForRule("fuel.range_mi", "km", false)));
        expect(Boolean.FALSE, Boolean.valueOf(DistanceUnitNormalizer.shouldUseMilesForRule("fuel.range_km", "mi", true)));
    }
}
