package com.gen5w.launcher.ipc;

import java.util.Locale;

/**
 * Pure-Java OEM-verified Gen5W power-window command polarity mapping.
 *
 * <p>Gen5W {@code IVRService.set_Window_ALL_UPDOWN} polarity (hardware-verified on Ioniq 5 &amp;
 * OEM {@code HKMC_VoiceHandler.odex} {@code FeatureVehicle.gu()}):
 * <ul>
 *   <li>{@code 0} = ALL 50% Half-Open (BCM fallback {@code 4})</li>
 *   <li>{@code 1} = ALL FULL UP / Close (BCM fallback {@code 6})</li>
 *   <li>{@code 2} = ALL 25% Vent (front; rear follow-up {@code 3} on RL/RR; BCM fallback {@code 3})</li>
 *   <li>{@code 4} = ALL FULL DOWN / Open (BCM fallback {@code 5})</li>
 * </ul>
 *
 * <p>Individual {@code C_*WindowCmdAVN} ({@code set_DrvWDW_Cmd_AVN}, {@code set_AstWDW_Cmd_AVN},
 * {@code set_RLWDW_Cmd_AVN}, {@code set_RRWDW_Cmd_AVN}) and BCM {@code requestWindowAndIMSCmd}
 * polarity — verified against THREE OEM firmware sources ({@code automotive.odex}
 * {@code com.hkmc.bcm.BCMConstants$WindowCmdType}, {@code HKMC_EngineerMode.apk/.odex}
 * {@code VRSunroof} {@code C_*WindowCmdAVN5/6}, and {@code HKMC_VoiceHandler.odex}
 * {@code FeatureVehicle.U()}):
 * <ul>
 *   <li>{@code 1} = {@code MANUAL_DOWN} — Inch DOWN (~1")</li>
 *   <li>{@code 2} = {@code MANUAL_UP} — Inch UP (~1")</li>
 *   <li>{@code 3} = {@code OPEN_25P} — 25% Vent</li>
 *   <li>{@code 4} = {@code OPEN_50P} — 50% Half-Open</li>
 *   <li>{@code 5} = {@code AUTO_DOWN} — FULL DOWN (Open)</li>
 *   <li>{@code 6} = {@code AUTO_UP} — FULL UP (Close)</li>
 * </ul>
 */
public final class WindowCommandSpec {
    public static final String VR_ALL_METHOD = "set_Window_ALL_UPDOWN";
    public static final String VR_DRV_METHOD = "set_DrvWDW_Cmd_AVN";
    public static final String VR_AST_METHOD = "set_AstWDW_Cmd_AVN";
    public static final String VR_RL_METHOD = "set_RLWDW_Cmd_AVN";
    public static final String VR_RR_METHOD = "set_RRWDW_Cmd_AVN";

    public static final int VR_ALL_HALF = 0;
    public static final int VR_ALL_CLOSE_UP = 1;
    public static final int VR_ALL_VENT = 2;
    public static final int VR_ALL_OPEN_DOWN = 4;

    public static final int BCM_ALL_VENT = 3;
    public static final int BCM_ALL_HALF = 4;
    public static final int BCM_ALL_OPEN_DOWN = 5;
    public static final int BCM_ALL_CLOSE_UP = 6;
    public static final int BCM_IMS_UNUSED = 7;

    // Matches com.hkmc.bcm.BCMConstants$WindowCmdType (identical polarity to BCM_ALL_*)
    public static final int SINGLE_INCH_DOWN = 1;
    public static final int SINGLE_INCH_UP = 2;
    public static final int SINGLE_VENT = 3;
    public static final int SINGLE_HALF = 4;
    public static final int SINGLE_OPEN_DOWN = 5;
    public static final int SINGLE_CLOSE_UP = 6;

    public final String vrMethod;
    /** Optional second VR method for paired window actions (left/right/front/rear); {@code null} otherwise. */
    public final String secondaryVrMethod;
    public final int vrVal;
    public final int bcmDrv;
    public final int bcmAst;
    public final int bcmIms;
    public final int bcmRl;
    public final int bcmRr;
    public final boolean needsRearVentFollowup;
    public final String okLabel;

    private WindowCommandSpec(
            String vrMethod,
            String secondaryVrMethod,
            int vrVal,
            int bcmDrv,
            int bcmAst,
            int bcmRl,
            int bcmRr,
            boolean needsRearVentFollowup,
            String okLabel) {
        this.vrMethod = vrMethod;
        this.secondaryVrMethod = secondaryVrMethod;
        this.vrVal = vrVal;
        this.bcmDrv = bcmDrv;
        this.bcmAst = bcmAst;
        this.bcmIms = BCM_IMS_UNUSED;
        this.bcmRl = bcmRl;
        this.bcmRr = bcmRr;
        this.needsRearVentFollowup = needsRearVentFollowup;
        this.okLabel = okLabel;
    }

    /**
     * Resolves a car command name to its hardware window specification, or returns {@code null}
     * if {@code rawCmd} is not a power-window command.
     */
    public static WindowCommandSpec resolve(String rawCmd) {
        if (rawCmd == null) {
            return null;
        }
        String cmd = rawCmd.trim().toLowerCase(Locale.US);
        if (!cmd.startsWith("window_")) {
            return null;
        }
        if ("window_all_open".equals(cmd) || "window_all_down".equals(cmd)) {
            return allSpec(VR_ALL_OPEN_DOWN, BCM_ALL_OPEN_DOWN, false, "All Windows Full DOWN");
        }
        if ("window_all_close".equals(cmd) || "window_all_up".equals(cmd)) {
            return allSpec(VR_ALL_CLOSE_UP, BCM_ALL_CLOSE_UP, false, "All Windows Full UP");
        }
        if ("window_all_half".equals(cmd)) {
            return allSpec(VR_ALL_HALF, BCM_ALL_HALF, false, "All Windows 50% Half-Open");
        }
        if ("window_all_vent".equals(cmd)) {
            return allSpec(VR_ALL_VENT, BCM_ALL_VENT, true, "All Windows Vent 25%");
        }

        if (cmd.startsWith("window_fl_")) {
            return resolveSingle(cmd.substring(10), 0, VR_DRV_METHOD, "Driver Window");
        }
        if (cmd.startsWith("window_fr_")) {
            return resolveSingle(cmd.substring(10), 1, VR_AST_METHOD, "Pass Window");
        }
        if (cmd.startsWith("window_rl_")) {
            return resolveSingle(cmd.substring(10), 2, VR_RL_METHOD, "Rear-L Window");
        }
        if (cmd.startsWith("window_rr_")) {
            return resolveSingle(cmd.substring(10), 3, VR_RR_METHOD, "Rear-R Window");
        }
        if (cmd.startsWith("window_left_")) {
            return resolvePair(cmd.substring(12), 0, 2, VR_DRV_METHOD, VR_RL_METHOD, "Left Windows");
        }
        if (cmd.startsWith("window_right_")) {
            return resolvePair(cmd.substring(13), 1, 3, VR_AST_METHOD, VR_RR_METHOD, "Right Windows");
        }
        if (cmd.startsWith("window_front_")) {
            return resolvePair(cmd.substring(13), 0, 1, VR_DRV_METHOD, VR_AST_METHOD, "Front Windows");
        }
        if (cmd.startsWith("window_rear_")) {
            return resolvePair(cmd.substring(12), 2, 3, VR_RL_METHOD, VR_RR_METHOD, "Rear Windows");
        }
        return null;
    }

    private static WindowCommandSpec allSpec(int vrVal, int bcmVal, boolean rearVentFollowup, String okLabel) {
        return new WindowCommandSpec(
                VR_ALL_METHOD, null, vrVal, bcmVal, bcmVal, bcmVal, bcmVal, rearVentFollowup, okLabel);
    }

    private static int resolveSingleCode(String action) {
        if ("open".equals(action) || "down".equals(action)) {
            return SINGLE_OPEN_DOWN;
        }
        if ("close".equals(action) || "up".equals(action)) {
            return SINGLE_CLOSE_UP;
        }
        if ("half".equals(action)) {
            return SINGLE_HALF;
        }
        if ("vent".equals(action)) {
            return SINGLE_VENT;
        }
        if ("inch_up".equals(action)) {
            return SINGLE_INCH_UP;
        }
        if ("inch_down".equals(action)) {
            return SINGLE_INCH_DOWN;
        }
        return -1;
    }

    private static String resolveActionSuffix(int code) {
        if (code == SINGLE_OPEN_DOWN) return " Full DOWN";
        if (code == SINGLE_CLOSE_UP) return " Full UP";
        if (code == SINGLE_HALF) return " 50%";
        if (code == SINGLE_VENT) return " Vent 25%";
        if (code == SINGLE_INCH_UP) return " Inch UP";
        if (code == SINGLE_INCH_DOWN) return " Inch DOWN";
        return "";
    }

    private static WindowCommandSpec resolveSingle(String action, int slot, String vrMethod, String labelPrefix) {
        int code = resolveSingleCode(action);
        if (code < 0) {
            return null;
        }
        return new WindowCommandSpec(
                vrMethod,
                null,
                code,
                slot == 0 ? code : 0,
                slot == 1 ? code : 0,
                slot == 2 ? code : 0,
                slot == 3 ? code : 0,
                false,
                labelPrefix + resolveActionSuffix(code));
    }

    private static WindowCommandSpec resolvePair(
            String action,
            int slotA,
            int slotB,
            String vrMethodA,
            String vrMethodB,
            String labelPrefix) {
        int code = resolveSingleCode(action);
        if (code < 0) {
            return null;
        }
        return new WindowCommandSpec(
                vrMethodA,
                vrMethodB,
                code,
                (slotA == 0 || slotB == 0) ? code : 0,
                (slotA == 1 || slotB == 1) ? code : 0,
                (slotA == 2 || slotB == 2) ? code : 0,
                (slotA == 3 || slotB == 3) ? code : 0,
                false,
                labelPrefix + resolveActionSuffix(code));
    }
}
