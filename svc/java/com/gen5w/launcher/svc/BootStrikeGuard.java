package com.gen5w.launcher.svc;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;

/** One pending health check per kernel boot, even when Nemesis replaces the service. */
final class BootStrikeGuard {
    enum Result { COUNTED, SAME_BOOT, REVERT }

    static String readId(File file) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), "US-ASCII"))) {
            String value = reader.readLine();
            if (value != null && value.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) {
                return value;
            }
        } catch (IOException | SecurityException ignored) {
            // Conservative fallback: retain the existing breaker when boot identity is unknown.
        }
        return "";
    }

    static Result record(SwitcherStateStore.State state, String id) {
        // Check identity before the limit: a service restart during the second boot
        // must still allow that boot to complete its original health check.
        if (!id.isEmpty() && id.equals(state.lastCountedBootId)) return Result.SAME_BOOT;
        if (state.strikes >= 2) return Result.REVERT;
        state.lastCountedBootId = id;
        state.strikes++;
        return Result.COUNTED;
    }
}
