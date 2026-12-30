package com.gen5w.launcher;

/** Shared by the receiver and Themes, both on the application main thread. */
final class HomeRequests {
    private static long pendingUntil;

    private HomeRequests() {}

    static boolean begin(long now) {
        if (now < pendingUntil) return false;
        // Allow a retry even if Android never delivers the previous launch.
        pendingUntil = now + 600L;
        return true;
    }

    static void clear() {
        pendingUntil = 0;
    }
}
