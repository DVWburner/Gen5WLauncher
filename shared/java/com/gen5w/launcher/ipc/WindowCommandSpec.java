package com.gen5w.launcher.ipc;

/**
 * Pure-Java hardware-verified Gen5W window command polarity mapping (matching
 * Gen5WDigitalControlApp).
 *
 * <p>Gen5W IVRService {@code set_Window_ALL_UPDOWN} polarity (hardware-verified on Ioniq 5):
 * <ul>
 *   <li>{@code 0} = ALL 50% Half-Open (BCM fallback {@code 4})</li>
 *   <li>{@code 1} = ALL FULL UP / Close (BCM fallback {@code 6})</li>
 *   <li>{@code 2} = ALL 25% Vent (front; rear follow-up {@code 3} on RL/RR; BCM fallback {@code 3})</li>
 *   <li>{@code 4} = ALL FULL DOWN / Open (BCM fallback {@code 5})</li>
 * </ul>
 *
 * <p>Individual {@code C_*WindowCmdAVN} ({@code set_DrvWDW_Cmd_AVN}, {@code set_AstWDW_Cmd_AVN},
 * {@code set_RLWDW_Cmd_AVN}, {@code set_RRWDW_Cmd_AVN}) hardware polarity:
 * <ul>
 *   <li>{@code 1} = Inch UP (~1")</li>
 *   <li>{@code 2} = Inch DOWN (~1")</li>
 *   <li>{@code 3} = 25% Vent</li>
 *   <li>{@code 4} = 50% Half-Open</li>
 *   <li>{@code 5} = FULL UP (Close)</li>
 *   <li>{@code 6} = FULL DOWN (Open)</li>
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

    public static final int SINGLE_INCH_UP = 1;
    public static final int SINGLE_INCH_DOWN = 2;
    public static final int SINGLE_VENT = 3;
    public static final int SINGLE_HALF = 4;
    public static final int SINGLE_CLOSE_UP = 5;
    public static final int SINGLE_OPEN_DOWN = 6;

    public final String vrMethod;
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
            int vrVal,
            int bcmDrv,
            int bcmAst,
            int bcmRl,
            int bcmRr,
            boolean needsRearVentFollowup,
            String okLabel) {
        this.vrMethod = vrMethod;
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
     * Resolves a normalized (lowercase, trimmed) car command name to its hardware window
     * specification, or returns {@code null} if {@code cmd} is not a power-window command.
     */
    public static WindowCommandSpec resolve(String cmd) {
        if (cmd == null || !cmd.startsWith("window_")) {
            return null;
        }
        if ("window_all_open".equals(cmd)) {
            return allSpec(VR_ALL_OPEN_DOWN, BCM_ALL_OPEN_DOWN, false, "All Windows Full DOWN");
        }
        if ("window_all_close".equals(cmd)) {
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
        return null;
    }

    private static WindowCommandSpec allSpec(int vrVal, int bcmVal, boolean rearVentFollowup, String okLabel) {
        return new WindowCommandSpec(
                VR_ALL_METHOD, vrVal, bcmVal, bcmVal, bcmVal, bcmVal, rearVentFollowup, okLabel);
    }

    private static WindowCommandSpec resolveSingle(String action, int slot, String vrMethod, String labelPrefix) {
        int code;
        String suffix;
        if ("open".equals(action)) {
            code = SINGLE_OPEN_DOWN;
            suffix = " Full DOWN";
        } else if ("close".equals(action)) {
            code = SINGLE_CLOSE_UP;
            suffix = " Full UP";
        } else if ("half".equals(action)) {
            code = SINGLE_HALF;
            suffix = " 50%";
        } else if ("vent".equals(action)) {
            code = SINGLE_VENT;
            suffix = " Vent 25%";
        } else if ("inch_up".equals(action)) {
            code = SINGLE_INCH_UP;
            suffix = " Inch UP";
        } else if ("inch_down".equals(action)) {
            code = SINGLE_INCH_DOWN;
            suffix = " Inch DOWN";
        } else {
            return null;
        }
        return new WindowCommandSpec(
                vrMethod,
                code,
                slot == 0 ? code : 0,
                slot == 1 ? code : 0,
                slot == 2 ? code : 0,
                slot == 3 ? code : 0,
                false,
                labelPrefix + suffix);
    }
}
