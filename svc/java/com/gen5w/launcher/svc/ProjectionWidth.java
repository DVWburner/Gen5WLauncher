package com.gen5w.launcher.svc;

import com.gen5w.launcher.ipc.DriverProfileNormalizer;
import com.gen5w.launcher.ipc.ProjectionState;

/** Only existing per-profile projection flags on the verified Gen5W layout. */
final class ProjectionWidth {
    interface Settings {
        String profile();
        String read(String key);
        boolean write(String key, String value);
    }

    static String profile(Integer uid, Boolean first, Boolean second, Boolean guest, Boolean inactive) {
        int count = (Boolean.TRUE.equals(first) ? 1 : 0)
                + (Boolean.TRUE.equals(second) ? 1 : 0) + (Boolean.TRUE.equals(guest) ? 1 : 0);
        if (count > 1 || Boolean.TRUE.equals(inactive)) return "";
        String key = DriverProfileNormalizer.normalize(uid, first, second, guest, inactive, null, null).key;
        if (count == 1 && uid != null && uid >= 0) {
            String byId = DriverProfileNormalizer.normalize(uid, null, null, null, null, null, null).key;
            if (!key.equals(byId)) return "";
        }
        if (count == 0 && (("driver1".equals(key) && Boolean.FALSE.equals(first))
                || ("driver2".equals(key) && Boolean.FALSE.equals(second))
                || ("guest".equals(key) && Boolean.FALSE.equals(guest)))) return "";
        return key;
    }

    private static boolean current(Settings io, String driver) {
        return driver.equals(io.profile()) && !Thread.currentThread().isInterrupted();
    }

    private static void check(Settings io, String driver) {
        if (!current(io, driver)) throw new IllegalStateException("Driver changed. Refresh and try again.");
    }

    private static String flag(Settings io, String key) {
        String raw = io.read(key);
        if (!"0".equals(raw) && !"1".equals(raw))
            throw new IllegalStateException("Both projection settings must be available.");
        return raw;
    }

    // Two OEM preferences are independent. Restore only keys touched by this request.
    private static boolean restore(Settings io, String driver, String[] keys, String[] before,
                                   boolean[] touched) {
        boolean restored = true;
        for (int i = keys.length - 1; i >= 0; i--) {
            if (!touched[i]) continue;
            try {
                if (!current(io, driver)) return false;
                if (!before[i].equals(flag(io, keys[i]))) {
                    check(io, driver);
                    io.write(keys[i], before[i]);
                    if (!before[i].equals(flag(io, keys[i]))) restored = false;
                }
            } catch (RuntimeException e) {
                restored = false;
            }
        }
        return restored;
    }

    static String execute(Settings io, String request) {
        String driver = io.profile();
        String suffix;
        if ("driver1".equals(driver)) suffix = "_dr1";
        else if ("driver2".equals(driver)) suffix = "_dr2";
        else if ("guest".equals(driver)) suffix = "";
        else throw new IllegalStateException("Driver unavailable. Select a profile and refresh.");

        String[] keys = {"androidauto_ss_osd" + suffix, "carplay_ss_osd" + suffix};
        String[] before = {flag(io, keys[0]), flag(io, keys[1])};
        check(io, driver);
        String snapshot = driver + "," + before[0] + "," + before[1];
        if ("read".equals(request)) return snapshot;
        ProjectionState state = ProjectionState.parse(snapshot);
        if (state == null || !state.toggleRequest().equals(request))
            throw new IllegalStateException("Settings changed. Refresh and try again.");

        String target = state.enabled() ? "1" : "0";
        boolean[] touched = new boolean[2];
        try {
            for (int i = 0; i < keys.length; i++) {
                if (target.equals(before[i])) continue;
                check(io, driver);
                touched[i] = true;
                if (!io.write(keys[i], target))
                    throw new IllegalStateException("Write failed.");
            }
            String result = driver + "," + flag(io, keys[0]) + "," + flag(io, keys[1]);
            check(io, driver);
            if (!state.matchesResult(ProjectionState.parse(result)))
                throw new IllegalStateException("Read-back failed.");
            return result;
        } catch (RuntimeException failure) {
            boolean restored = restore(io, driver, keys, before, touched);
            throw new IllegalStateException(restored ? "Change failed. Previous settings kept."
                    : "Change incomplete. Check both settings before reconnecting.", failure);
        }
    }
}
