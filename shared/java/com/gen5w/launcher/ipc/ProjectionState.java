package com.gen5w.launcher.ipc;

/** The common switch is on only when both OEM split-screen flags are zero. */
public final class ProjectionState {
    public final String driver;
    private final String pair;

    private ProjectionState(String wire) {
        driver = wire.substring(0, wire.length() - 4);
        pair = wire;
    }

    public static ProjectionState parse(String wire) {
        return wire != null && wire.matches("(driver1|driver2|guest),[01],[01]")
                ? new ProjectionState(wire) : null;
    }

    public boolean enabled() {
        return pair.endsWith(",0,0");
    }

    public String label() {
        return enabled() ? "ON" : "OFF";
    }

    public String toggleRequest() {
        return "toggle," + pair;
    }

    public boolean matchesResult(ProjectionState after) {
        return after != null && driver.equals(after.driver)
                && after.pair.endsWith(enabled() ? ",1,1" : ",0,0");
    }
}
