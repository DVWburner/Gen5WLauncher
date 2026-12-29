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
        testBoostPhysicsFormulaAndSentinels();
        testDriveModeDecodeAndHoldState();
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

        // Verified against owner's real 0.6.5-ice-test snapshot: THERMAL A5 BC -> 83.75 C (182.75 F), 93.0 C (199.4 F)
        IceEngineNormalizer.ThermalReading snap = IceEngineNormalizer.decodeOilCoolantTemperature(
                new byte[] { (byte) 0xA5, (byte) 0xBC });
        expectNear(83.75, snap.oilTempC, 1e-6);
        expectNear(93.00, snap.coolantTempC, 1e-6);
        expectNear(182.75, Double.valueOf(snap.oilTempC.doubleValue() * 9.0 / 5.0 + 32.0), 1e-6);
        expectNear(199.40, Double.valueOf(snap.coolantTempC.doubleValue() * 9.0 / 5.0 + 32.0), 1e-6);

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
                0x02, 0x0D, 0x54, 0x02, // b[0]=2 (~2.9 lb-ft), b[1..2] BE = 0x0D54 (3412) -> 853 RPM
                0x68, 0x2E, 0x4C, (byte) 0x8B // ref=26, p=740 -> idle vacuum floored to 0.0 PSI
        };
        fast.updatePower(powerIdle, 18_474L);
        expect(Integer.valueOf(853), fast.getFreshRpm(18_500L));

        // 39+ seconds quiet idle gap (matching NDash tail_ms=39085):
        // thermal MUST STILL HOLD last valid reading; fast 5Hz RPM MUST expire cleanly!
        Map<String, String> outAfter40s = new LinkedHashMap<String, String>();
        fast.emit(outAfter40s, 58_500L);
        thermal.emit(outAfter40s);
        expect(null, fast.getFreshRpm(58_500L));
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
        // Verify ALL 8 real US Elantra N frames (Log05 + Log06 + 0.6.5-ice-test) with b[1..2] BE * 0.25
        byte[][] realFrames = new byte[][] {
                { 0x0C, 0x0E, 0x30, 0x0C, 0x68, 0x2E, 0x6C, (byte) 0x8B }, // Log05 -> 908 RPM
                { 0x0C, 0x0E, 0x20, 0x0C, 0x6A, 0x2E, 0x7C, (byte) 0x8B }, // Log05 -> 904 RPM
                { 0x0C, 0x0E, 0x34, 0x0C, 0x69, 0x2E, 0x7C, (byte) 0x8B }, // Log05 -> 909 RPM
                { 0x0B, 0x0A, (byte) 0xFC, 0x0B, 0x68, 0x2E, 0x4C, (byte) 0x8B }, // Log06 -> 703 RPM
                { 0x0B, 0x0B, 0x14, 0x0B, 0x6B, 0x2E, 0x4C, (byte) 0x8B }, // Log06 -> 709 RPM
                { 0x0B, 0x0A, (byte) 0xF4, 0x0B, 0x69, 0x2E, 0x4C, (byte) 0x8B }, // Log06 -> 701 RPM
                { 0x0B, 0x0B, 0x08, 0x0B, 0x6A, 0x2E, 0x4C, (byte) 0x8B }, // 0.6.5-ice-test -> 706 RPM
                { 0x0A, 0x0B, 0x0C, 0x0A, 0x6A, 0x2E, 0x4C, (byte) 0x8B }  // 0.6.5-ice-test -> 707 RPM
        };
        int[] expectedRpms = new int[] { 908, 904, 909, 703, 709, 701, 706, 707 };
        for (int i = 0; i < realFrames.length; i++) {
            IceEngineNormalizer.PowerReading pr = IceEngineNormalizer.decodePowerTorqueTurboBoost(realFrames[i]);
            expect(Integer.valueOf(expectedRpms[i]), pr.rpm);
            // All 8 idle frames floor to 0.0 PSI under reference boost formula
            expectNear(0.0, pr.boostPsi, 1e-6);
        }

        // Verify torque & derived HP on real frames 7 & 8
        IceEngineNormalizer.PowerReading pCap7 = IceEngineNormalizer.decodePowerTorqueTurboBoost(realFrames[6]);
        expectNear(15.91, pCap7.torqueLbFt, 0.05);
        expectNear(2.14, pCap7.powerHp, 0.05);

        IceEngineNormalizer.PowerReading pCap8 = IceEngineNormalizer.decodePowerTorqueTurboBoost(realFrames[7]);
        expectNear(14.47, pCap8.torqueLbFt, 0.05);
        expectNear(1.95, pCap8.powerHp, 0.05);

        // Under load: torque b[0]=166 (~240 lb-ft), RPM b[1..2] BE = 0x4A38 (19000 * 0.25 = 4750 RPM),
        // boost: b[4]=0x70 (ref=28, sea level 101.24 kPa), p=0x5D8 (1496) -> ~14.0 PSI
        byte[] load = new byte[] { (byte) 166, 0x4A, 0x38, (byte) 166, 0x70, 0x5D, (byte) 0x8C, (byte) 0x8B };
        IceEngineNormalizer.PowerReading pLoad = IceEngineNormalizer.decodePowerTorqueTurboBoost(load);
        expect(Integer.valueOf(4750), pLoad.rpm);
        expectNear(240.1, pLoad.torqueLbFt, 0.2);
        expectNear(217.2, pLoad.powerHp, 0.5);
        expectNear(14.00, pLoad.boostPsi, 0.05);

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

        // Mid-rev boundary: 0x3FFF BE (3F FF = 16383 * 0.25 = 4096 RPM) MUST be accepted (NOT treated as sentinel)
        byte[] midRev = new byte[] { (byte) 100, 0x3F, (byte) 0xFF, (byte) 100, 0x68, 0x43, 0x0C, (byte) 0x8B };
        IceEngineNormalizer.PowerReading pMid = IceEngineNormalizer.decodePowerTorqueTurboBoost(midRev);
        expect(Integer.valueOf(4096), pMid.rpm);

        // Individual 0xFF / 0xFFFF sentinels rejected without corrupting valid siblings
        byte[] partialBad = new byte[] { (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0x00, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0x00 };
        IceEngineNormalizer.PowerReading pPartial = IceEngineNormalizer.decodePowerTorqueTurboBoost(partialBad);
        expect(null, pPartial.rpm);
        expect(null, pPartial.torqueLbFt);
        expect(null, pPartial.boostPsi);
        expect(null, pPartial.powerHp);
    }

    private static void testBoostPhysicsFormulaAndSentinels() {
        // Verify exact Log06 pre-floor gauge kPa range (-1.6053..-0.1511 kPa) for b[4]=0x68..0x6B (ref=26)
        // Lower bound: p = 0x2DC (732), ref = 26 -> -1.605258 kPa -> floors to 0.0 PSI
        byte[] log06Min = new byte[] { 0x0B, 0x0A, (byte) 0xFC, 0x0B, 0x68, 0x2D, (byte) 0xCC, (byte) 0x8B };
        expectNear(-1.6053, IceEngineNormalizer.decodeBoostGaugeKpaRaw(log06Min), 0.0002);
        expectNear(0.0, IceEngineNormalizer.decodeBoostPsi(log06Min), 1e-6);

        // Upper bound: p = 0x2E7 (743), ref = 26 -> -0.151058 kPa -> floors to 0.0 PSI
        byte[] log06Max = new byte[] { 0x0C, 0x0E, 0x34, 0x0C, 0x69, 0x2E, 0x7C, (byte) 0x8B };
        expectNear(-0.1511, IceEngineNormalizer.decodeBoostGaugeKpaRaw(log06Max), 0.0002);
        expectNear(0.0, IceEngineNormalizer.decodeBoostPsi(log06Max), 1e-6);

        // Mid idle across b[4]=0x68 and b[4]=0x6B (both yield ref=26 -> identical -0.5477 kPa)
        byte[] idle68 = new byte[] { 0x0B, 0x0A, (byte) 0xFC, 0x0B, 0x68, 0x2E, 0x4C, (byte) 0x8B };
        byte[] idle6B = new byte[] { 0x0B, 0x0B, 0x14, 0x0B, 0x6B, 0x2E, 0x4C, (byte) 0x8B };
        expectNear(-0.5477, IceEngineNormalizer.decodeBoostGaugeKpaRaw(idle68), 0.0002);
        expectNear(-0.5477, IceEngineNormalizer.decodeBoostGaugeKpaRaw(idle6B), 0.0002);
        expectNear(0.0, IceEngineNormalizer.decodeBoostPsi(idle68), 1e-6);
        expectNear(0.0, IceEngineNormalizer.decodeBoostPsi(idle6B), 1e-6);

        // Synthetic positive boost ~6.29 PSI: b[4]=0x68 (ref=26), p=0x430 (1072) -> +43.343 kPa -> 6.286 PSI
        byte[] boostLight = new byte[] { 0x50, 0x20, 0x00, 0x50, 0x68, 0x43, 0x0C, (byte) 0x8B };
        expectNear(43.3427, IceEngineNormalizer.decodeBoostGaugeKpaRaw(boostLight), 0.002);
        expectNear(6.286, IceEngineNormalizer.decodeBoostPsi(boostLight), 0.005);

        // Synthetic positive boost ~19.06 PSI at sea level (ref=28 -> b[4]=0x70, p=0x6E0=1760 -> +131.435 kPa)
        byte[] boostHigh = new byte[] { (byte) 0xA0, 0x40, 0x00, (byte) 0xA0, 0x70, 0x6E, 0x0C, (byte) 0x8B };
        expectNear(131.435, IceEngineNormalizer.decodeBoostGaugeKpaRaw(boostHigh), 0.01);
        expectNear(19.063, IceEngineNormalizer.decodeBoostPsi(boostHigh), 0.01);

        // Over-range (> 45.0 PSI) rejected cleanly: ref=26, p=0xC80 (3200) -> ~47.09 PSI -> null
        byte[] overBoost = new byte[] { (byte) 0xA0, 0x40, 0x00, (byte) 0xA0, 0x68, (byte) 0xC8, 0x0C, (byte) 0x8B };
        expect(null, IceEngineNormalizer.decodeBoostPsi(overBoost));

        // Sentinels: pressure=0, pressure=0xFFF, b[4]=0xFF, b[4] bit7 set (>31) rejected
        expect(null, IceEngineNormalizer.decodeBoostPsi(new byte[] { 0, 0, 0, 0, 0x68, 0x00, 0x00, 0 }));
        expect(null, IceEngineNormalizer.decodeBoostPsi(new byte[] { 0, 0, 0, 0, 0x68, (byte) 0xFF, (byte) 0xFC, 0 }));
        expect(null, IceEngineNormalizer.decodeBoostPsi(new byte[] { 0, 0, 0, 0, (byte) 0xFF, 0x43, 0x0C, 0 }));
        expect(null, IceEngineNormalizer.decodeBoostPsi(new byte[] { 0, 0, 0, 0, (byte) 0x80, 0x43, 0x0C, 0 }));
    }

    private static void testDriveModeDecodeAndHoldState() {
        // All 6 recognized Elantra N drive modes
        expect("NORMAL", IceEngineNormalizer.decodeDriveModeCode(0, 1));
        expect("SPORT", IceEngineNormalizer.decodeDriveModeCode(1, 1));
        expect("ECO", IceEngineNormalizer.decodeDriveModeCode(2, 1));
        expect("CUSTOM 1", IceEngineNormalizer.decodeDriveModeCode(4, 1));
        expect("N", IceEngineNormalizer.decodeDriveModeCode(6, 1));
        expect("CUSTOM 2", IceEngineNormalizer.decodeDriveModeCode(13, 1));

        // Transient code 15 and invalid codes rejected even when isValid == 1
        expect(null, IceEngineNormalizer.decodeDriveModeCode(15, 1));
        expect(null, IceEngineNormalizer.decodeDriveModeCode(3, 1));
        expect(null, IceEngineNormalizer.decodeDriveModeCode(0xFF, 1));
        // Uninitialized DriveMode (isValid == 0) rejected even for code 0
        expect(null, IceEngineNormalizer.decodeDriveModeCode(0, 0));

        // Hold state: initial getIndividualDriveMode() returning code 15 (validity 1) MUST emit nothing (not UNKNOWN)
        IceEngineNormalizer.DriveModeHoldState hold = new IceEngineNormalizer.DriveModeHoldState();
        hold.update(15, 1, 1000L, false);
        Map<String, String> out = new LinkedHashMap<String, String>();
        hold.emit(out);
        expect(null, out.get(IceEngineNormalizer.KEY_DRIVE_MODE));
        expect(Integer.valueOf(0), Integer.valueOf(hold.getCallbackCount()));

        // Switch to N (code 6), followed 74ms later by transient code 15 -> MUST retain "N" without flicker!
        hold.update(6, 1, 2000L, true);
        hold.update(15, 1, 2074L, true);
        hold.update(15, 1, 2296L, true);
        out.clear();
        hold.emit(out);
        expect("N", out.get(IceEngineNormalizer.KEY_DRIVE_MODE));
        expect(Integer.valueOf(3), Integer.valueOf(hold.getCallbackCount()));

        // Switch to CUSTOM 1 (code 4), followed by transient code 15 -> retains "CUSTOM 1"
        hold.update(4, 1, 3000L, true);
        hold.update(15, 1, 3142L, true);
        out.clear();
        hold.emit(out);
        expect("CUSTOM 1", out.get(IceEngineNormalizer.KEY_DRIVE_MODE));

        // Reset clears held drive mode
        hold.reset();
        out.clear();
        hold.emit(out);
        expect(null, out.get(IceEngineNormalizer.KEY_DRIVE_MODE));
        expect(Integer.valueOf(0), Integer.valueOf(hold.getCallbackCount()));
    }

    private static void testGForceDecode() {
        // Real US Elantra N Capture 1: 7E AC 00 09 80 0C 41 AB
        // b[0..1] = 0x7EAC (-340 counts -> -0.17335 G lat); b[4..5] = 0x800C (+12 counts -> +0.00612 G long)
        byte[] cap1 = new byte[] { 0x7E, (byte) 0xAC, 0x00, 0x09, (byte) 0x80, 0x0C, 0x41, (byte) 0xAB };
        IceEngineNormalizer.GForceReading gCap1 = IceEngineNormalizer.decodeGForce(cap1);
        expectNear(-0.17335, gCap1.gLat, 0.0001);
        expectNear(0.00612, gCap1.gLong, 0.0001);

        // Real US Elantra N Capture 2: 7E AC 00 08 7F E0 41 AB
        // b[0..1] = 0x7EAC (-340 counts -> -0.17335 G lat); b[4..5] = 0x7FE0 (-32 counts -> -0.01632 G long)
        byte[] cap2 = new byte[] { 0x7E, (byte) 0xAC, 0x00, 0x08, 0x7F, (byte) 0xE0, 0x41, (byte) 0xAB };
        IceEngineNormalizer.GForceReading gCap2 = IceEngineNormalizer.decodeGForce(cap2);
        expectNear(-0.17335, gCap2.gLat, 0.0001);
        expectNear(-0.01632, gCap2.gLong, 0.0001);

        // NDash idle exact extremes: lat = 0x7F96 (-106 -> -0.054045 G), long = 0x7FEF (-17 -> -0.008668 G)
        byte[] ndashLow = new byte[] { 0x7F, (byte) 0x96, 0x00, 0x09, 0x7F, (byte) 0xEF, 0x41, (byte) 0xAB };
        IceEngineNormalizer.GForceReading gLow = IceEngineNormalizer.decodeGForce(ndashLow);
        expectNear(-0.054045, gLow.gLat, 0.00001);
        expectNear(-0.008668, gLow.gLong, 0.00001);

        // NDash idle positive crossing: lat = 0x7FB2 (-78 -> -0.039769 G), long = 0x800A (+10 -> +0.005099 G)
        byte[] ndashHigh = new byte[] { 0x7F, (byte) 0xB2, 0x00, 0x08, (byte) 0x80, 0x0A, 0x41, (byte) 0xAB };
        IceEngineNormalizer.GForceReading gHigh = IceEngineNormalizer.decodeGForce(ndashHigh);
        expectNear(-0.039769, gHigh.gLat, 0.00001);
        expectNear(0.005099, gHigh.gLong, 0.00001);

        // Zero-crossing boundary: 0x8000 = 0.0 G, 0x7FFF = -1 count (-0.000510 G) MUST be valid (NOT rejected!)
        expectNear(0.0, IceEngineNormalizer.decodeGForceAxis(0x8000), 1e-9);
        expectNear(-0.000510, IceEngineNormalizer.decodeGForceAxis(0x7FFF), 0.00001);

        // Sentinels & non-offset-binary words (0x0000 / 0x0008 / 0xFFFF / out-of-range) cleanly rejected
        expect(null, IceEngineNormalizer.decodeGForceAxis(0x0000));
        expect(null, IceEngineNormalizer.decodeGForceAxis(0x0008));
        expect(null, IceEngineNormalizer.decodeGForceAxis(0xFFFF));
        expect(null, IceEngineNormalizer.decodeGForceAxis(0x8000 + 10000)); // > 4.0 G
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

        // resolveEngineRunning: live RPM > 200 overrides false BCMServiceV2.getEngineStatus()
        expect("1", IceEngineNormalizer.resolveEngineRunning(Boolean.FALSE, Boolean.FALSE, Integer.valueOf(643)));
        expect("1", IceEngineNormalizer.resolveEngineRunning(Boolean.TRUE, Boolean.FALSE, null));
        expect("1", IceEngineNormalizer.resolveEngineRunning(null, Boolean.TRUE, null));
        expect("0", IceEngineNormalizer.resolveEngineRunning(Boolean.FALSE, Boolean.FALSE, Integer.valueOf(0)));
        expect("0", IceEngineNormalizer.resolveEngineRunning(Boolean.FALSE, Boolean.FALSE, null));
        expect(null, IceEngineNormalizer.resolveEngineRunning(null, null, null));

        // resolveFuelEconomy: US mi car with avgFuel=0.0 & avgFcu=0 must not show "0.0 km/L"
        IceEngineNormalizer.FuelEconomyReading eZeroUs = IceEngineNormalizer.resolveFuelEconomy(
                Float.valueOf(0.0f), Integer.valueOf(0), Float.valueOf(0.0f), Double.valueOf(0.0), true);
        expect("0.0", eZeroUs.value);
        expect("MPG", eZeroUs.unit);

        // Fallback to getCurrentFuelEconomy / get10sFuelEconomy when avgFuel == 0.0
        IceEngineNormalizer.FuelEconomyReading eCur = IceEngineNormalizer.resolveFuelEconomy(
                Float.valueOf(0.0f), Integer.valueOf(0), Float.valueOf(24.6f), Double.valueOf(0.0), true);
        expect("24.6", eCur.value);
        expect("MPG", eCur.unit);

        IceEngineNormalizer.FuelEconomyReading e10s = IceEngineNormalizer.resolveFuelEconomy(
                Float.valueOf(0.0f), Integer.valueOf(0), Float.valueOf(0.0f), Double.valueOf(27.3), true);
        expect("27.3", e10s.value);
        expect("MPG", e10s.unit);

        // Metric car with positive avgFuel and avgFcu=0 keeps km/L
        IceEngineNormalizer.FuelEconomyReading eMetric = IceEngineNormalizer.resolveFuelEconomy(
                Float.valueOf(12.4f), Integer.valueOf(0), null, null, false);
        expect("12.4", eMetric.value);
        expect("km/L", eMetric.unit);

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

        // Engine RPM / oil temp / drive mode activates INModeListener
        expect(Boolean.TRUE, Boolean.valueOf(IceEngineNormalizer.isNModeRequested(Collections.singleton("engine.rpm"))));
        expect(Boolean.TRUE, Boolean.valueOf(IceEngineNormalizer.isNModeRequested(Collections.singleton("engine.oil_temp"))));
        expect(Boolean.TRUE, Boolean.valueOf(IceEngineNormalizer.isNModeRequested(Collections.singleton("engine.drive_mode"))));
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
        expect("LISTENING (pwr=42, thm=3, gf=42, mode=7)",
                IceEngineNormalizer.formatNModeStatus(true, 42, 3, 42, 7, "LISTENING"));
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
