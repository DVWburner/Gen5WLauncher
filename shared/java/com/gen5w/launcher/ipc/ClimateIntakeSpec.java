package com.gen5w.launcher.ipc;

import java.util.Locale;

/**
 * Pure-Java OEM-verified Gen5W DATC air-intake (Recirculate / Fresh Air) contract.
 *
 * <p>Verified directly against Gen5W OEM firmware:
 * <ul>
 *   <li>{@code automotive.odex} {@code com.hkmc.datc.DATCFlag.INTAKE = 0x0b (11)}</li>
 *   <li>{@code automotive.odex} {@code com.hkmc.datc.DATCFlag$DATCConstants}:
 *       {@code INTAKE_REC_OFF = 0x0} (Fresh Air / Recirculation OFF),
 *       {@code INTAKE_REC_ON = 0x1} (Recirculation ON),
 *       {@code INVALID_VALUE = -1}</li>
 *   <li>{@code automotive.odex} {@code com.hkmc.datc.DATCConstants$DatcIntakeDisp}
 *       (extends {@code BaseDisp}): {@code OFF = 0}, {@code ON = 1},
 *       {@code NO_USED = 2}, {@code INVALID = 3}</li>
 *   <li>{@code automotive-service.odex} {@code DATCService}:
 *       {@code getVRClimateStatus(11)} returns {@code (float) mDatcBypassStatusCache.getIntakeDisp()};
 *       both {@code setVRClimateStatus(11, set1, set2)} and {@code setFrontClimateControl(11, set1)}
 *       transmit {@code sendILPacket("HU_DATC_IntakeSet", (byte) set1)}</li>
 *   <li>{@code HKMC_EngineerMode.odex} ({@code VRClimate.java} {@code ad.smali}/{@code ae.smali})
 *       and {@code HKMC_VoiceHandler.odex} ({@code bD.smali}):
 *       Recirc ON calls {@code setVRClimateStatus(0xb, 1, -1)};
 *       Recirc OFF / Fresh Air calls {@code setVRClimateStatus(0xb, 0, -1)}</li>
 * </ul>
 *
 * <p>Note: Sending {@code 2} ({@code BaseDisp.NO_USED}) for Fresh Air is ignored by the DATC ECU,
 * which previously caused Recirculate to turn ON ({@code 1}) but never OFF.
 */
public final class ClimateIntakeSpec {
    public static final int DATC_FLAG_INTAKE = 11;
    public static final int INTAKE_FRESH_AIR = 0;
    public static final int INTAKE_RECIRC_ON = 1;
    public static final int VR_SET2_UNUSED = -1;

    private ClimateIntakeSpec() {
    }

    public static final class Resolution {
        public final boolean wantRecirc;
        public final int datcFlag;
        public final int payloadVal;
        public final int vrSet2;
        public final String binaryState;
        public final String okLabel;

        Resolution(boolean wantRecirc) {
            this.wantRecirc = wantRecirc;
            this.datcFlag = DATC_FLAG_INTAKE;
            this.payloadVal = payloadValue(wantRecirc);
            this.vrSet2 = VR_SET2_UNUSED;
            this.binaryState = wantRecirc ? "1" : "0";
            this.okLabel = wantRecirc ? "Recirculate Air" : "Fresh Air Intake";
        }
    }

    public static boolean isCommand(String rawCmd) {
        String cmd = normalizeCmd(rawCmd);
        return "climate_recirc_toggle".equals(cmd)
                || "climate_recirc_on".equals(cmd)
                || "climate_recirc_off".equals(cmd)
                || "climate_fresh_air".equals(cmd);
    }

    /**
     * Normalizes live {@code getVRClimateStatus(11)} ({@code DATC_IntakeDisp}) values to binary
     * telemetry strings: {@code 0 -> "0"} (Fresh Air / Recirc OFF), {@code 1 -> "1"} (Recirc ON).
     * Rejects {@code BaseDisp.NO_USED (2)}, {@code BaseDisp.INVALID (3)}, negative, {@code NaN},
     * and {@code null} by returning {@code null}.
     */
    public static String normalizeStatusToBinary(Float rawStatus) {
        if (rawStatus == null || Float.isNaN(rawStatus) || Float.isInfinite(rawStatus)) {
            return null;
        }
        int code = Math.round(rawStatus.floatValue());
        if (code == INTAKE_FRESH_AIR) {
            return "0";
        }
        if (code == INTAKE_RECIRC_ON) {
            return "1";
        }
        return null;
    }

    /**
     * Determines current recirculation state, preferring a valid live {@code getVRClimateStatus(11)}
     * reading and falling back to cached snapshot {@code climate.recirc} when live telemetry is
     * unavailable or sentinel ({@code NO_USED}/{@code INVALID}).
     */
    public static boolean resolveCurrentRecirc(Float liveStatus11, String snapshotRecirc) {
        String liveBin = normalizeStatusToBinary(liveStatus11);
        if (liveBin != null) {
            return "1".equals(liveBin);
        }
        return "1".equals(snapshotRecirc);
    }

    public static boolean resolveWantRecirc(String rawCmd, boolean currentlyRecirc) {
        String cmd = normalizeCmd(rawCmd);
        if ("climate_recirc_on".equals(cmd)) {
            return true;
        }
        if ("climate_fresh_air".equals(cmd) || "climate_recirc_off".equals(cmd)) {
            return false;
        }
        return !currentlyRecirc;
    }

    public static int payloadValue(boolean wantRecirc) {
        return wantRecirc ? INTAKE_RECIRC_ON : INTAKE_FRESH_AIR;
    }

    /**
     * Resolves an air-intake command to its exact DATC flag and payload values, or returns
     * {@code null} if {@code rawCmd} is not a recirculation / fresh-air command.
     */
    public static Resolution resolve(String rawCmd, Float liveStatus11, String snapshotRecirc) {
        if (!isCommand(rawCmd)) {
            return null;
        }
        boolean currentlyRecirc = resolveCurrentRecirc(liveStatus11, snapshotRecirc);
        boolean wantRecirc = resolveWantRecirc(rawCmd, currentlyRecirc);
        return new Resolution(wantRecirc);
    }

    private static String normalizeCmd(String rawCmd) {
        return rawCmd == null ? "" : rawCmd.trim().toLowerCase(Locale.US);
    }
}
