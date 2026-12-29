package com.gen5w.launcher.ipc;

/** Manual callback delivery for the switch UI test. Host-only classpath. */
public final class SwitcherClient {
    public interface SimpleCallback {
        void onResult(boolean ok, String message);
    }

    public static SimpleCallback callback;
    public static String request;
    public static int count;

    public static void projectionWidthAsync(String arg, SimpleCallback done) {
        callback = done;
        request = arg;
        count++;
    }
}
