package com.gen5w.launcher.ipc;

import java.util.Locale;

/**
 * Pure-Java hardware-verified Gen5W EV Utility Mode specification & normalization helper
 * (ported directly from Gen5WDigitalControlApp).
 *
 * <p>Gen5W {@code com.hkmc.hev.IHEVService} Utility Mode protocol:
 * <ul>
 *   <li>Status read: {@code getHEVStatus(HEVManager$HEVFlag.VCU_UTILMODUSMSTA)} (fallback {@code 0x50}):
 *       {@code 2} = ON (Engaged), {@code 1} = OFF, {@code 0}/{@code 3}/{@code 0xFF}/{@code 0xFFFF} = unavailable/invalid.</li>
 *   <li>Warning/refusal read: {@code getHEVStatus(HEVManager$HEVFlag.VCU_UTILMODWRNMSGSTA)} (fallback {@code 0x51}):
 *       {@code 2} = VCU refused Utility Mode (Conditions Not Met).</li>
 *   <li>Command write: {@code setUtilModeSet(int)} — {@code 2} = ON, {@code 1} = OFF.
 *       HEVService pulses CAN signal {@code EV_HU_UTILMODESETREQ_C} ({@code 0x0c5d}) for 120ms then resets to 0.</li>
 * </ul>
 */
public final class UtilityModeSpec {
    public static final String HEV_SET_METHOD = "setUtilModeSet";
    public static final String HEV_FLAG_UTIL_MODE_NAME = "VCU_UTILMODUSMSTA";
    public static final String HEV_FLAG_UTIL_WARN_NAME = "VCU_UTILMODWRNMSGSTA";
    public static final String HEV_FLAG_VCU_RDY_NAME = "VCU_RDY";

    public static final int HEV_FLAG_UTIL_MODE_FALLBACK = 0x50;
    public static final int HEV_FLAG_UTIL_WARN_FALLBACK = 0x51;
    public static final int HEV_FLAG_VCU_RDY_FALLBACK = 0x2D;

    public static final int RAW_STATUS_OFF = 1;
    public static final int RAW_STATUS_ON = 2;
    public static final int RAW_WARN_CONDITIONS_NOT_MET = 2;

    public static final int REQ_MODE_OFF = 1;
    public static final int REQ_MODE_ON = 2;

    public static final String CMD_TOGGLE = "utility_mode_toggle";
    public static final String CMD_ON = "utility_mode_on";
    public static final String CMD_OFF = "utility_mode_off";

    public static final class FeedbackResult {
        public final boolean ok;
        public final String message;

        public FeedbackResult(boolean ok, String message) {
            this.ok = ok;
            this.message = message == null ? "" : message;
        }
    }

    private UtilityModeSpec() {}

    public static boolean isCommand(String rawCmd) {
        if (rawCmd == null) return false;
        String c = rawCmd.trim().toLowerCase(Locale.US);
        return CMD_TOGGLE.equals(c) || CMD_ON.equals(c) || CMD_OFF.equals(c);
    }

    /**
     * Normalizes raw {@code VCU_UTILMODUSMSTA} ({@code 0x50}) to Gen5WLauncher's binary telemetry
     * contract ({@code "1"} = ON, {@code "0"} = OFF), returning {@code null} when unavailable/invalid.
     */
    public static String normalizeStatusToBinary(Integer rawUtilMode) {
        if (rawUtilMode == null) return null;
        int v = rawUtilMode.intValue();
        if (v == RAW_STATUS_ON) return "1";
        if (v == RAW_STATUS_OFF) return "0";
        return null;
    }

    public static boolean isRawOn(Integer rawUtilMode) {
        return rawUtilMode != null && rawUtilMode.intValue() == RAW_STATUS_ON;
    }

    public static boolean isRawOff(Integer rawUtilMode) {
        return rawUtilMode != null && rawUtilMode.intValue() == RAW_STATUS_OFF;
    }

    public static boolean isConditionsNotMetWarn(Integer rawUtilWarn) {
        return rawUtilWarn != null && rawUtilWarn.intValue() == RAW_WARN_CONDITIONS_NOT_MET;
    }

    /** Resolves target Utility Mode state for {@code utility_mode_on/off/toggle}. */
    public static boolean resolveWantOn(String rawCmd, boolean currentlyOn) {
        String c = rawCmd == null ? "" : rawCmd.trim().toLowerCase(Locale.US);
        if (CMD_ON.equals(c)) return true;
        if (CMD_OFF.equals(c)) return false;
        return !currentlyOn;
    }

    /** Returns exact {@code IHEVService.setUtilModeSet(int)} argument: {@code 2} = ON, {@code 1} = OFF. */
    public static int requestModeCode(boolean wantOn) {
        return wantOn ? REQ_MODE_ON : REQ_MODE_OFF;
    }

    /**
     * Enforces safety preconditions before engaging Utility Mode ({@code wantOn == true}):
     * <ul>
     *   <li>Fail-closed PARK check: vehicle MUST be confirmed in PARK ({@code Boolean.TRUE.equals(inPark)}).</li>
     *   <li>EV READY check: if {@code evReady} is readable and not {@code 1}, refuse cleanly.</li>
     * </ul>
     * Returns {@code null} when safe to send {@code setUtilModeSet(2)}, or a human-readable refusal message.
     */
    public static String checkEngagePreconditions(Boolean inPark, Integer evReady) {
        if (!Boolean.TRUE.equals(inPark)) {
            return "Refused: Car must be in PARK for Utility Mode";
        }
        if (evReady != null && evReady.intValue() != 1) {
            return "Refused: Car must be in EV READY state for Utility Mode";
        }
        return null;
    }

    /** Interprets post-pulse VCU feedback matching Gen5WDigitalControlApp semantics. */
    public static FeedbackResult interpretFeedback(
            boolean wantOn,
            Integer utilMode,
            Integer utilWarn,
            Integer evRdy) {
        String rdyNote = (evRdy != null && evRdy.intValue() == 1)
                ? "EV Ready"
                : ("VCU_RDY=" + (evRdy == null ? "--" : evRdy));
        if (wantOn) {
            if (isRawOn(utilMode)) {
                return new FeedbackResult(true, "Utility Mode ENGAGED (VCU=ON)");
            }
            if (isConditionsNotMetWarn(utilWarn)) {
                return new FeedbackResult(false, "VCU Refused Utility Mode (Conditions Not Met \u00B7 " + rdyNote + ")");
            }
            String stNote = isRawOff(utilMode) ? "OFF" : String.valueOf(utilMode);
            return new FeedbackResult(false, "Pulse Sent, VCU Stayed " + stNote + " (" + rdyNote + ")");
        }
        String stNote = isRawOn(utilMode) ? "Still ON (press Start button)" : "OFF";
        return new FeedbackResult(true, "Utility Mode Off Sent (" + stNote + ")");
    }
}
