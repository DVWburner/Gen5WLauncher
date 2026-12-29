package com.gen5w.launcher.render;

import android.graphics.SurfaceTexture;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;

/**
 * Counts the pictures of one live map, to tell where a map that is not smooth loses them: "sent" is
 * what reached the launcher from the phone or the car's navigation, "drawn" is what got on screen.
 * UI thread only.
 */
final class MapMeter {
    private static String SETTINGS = "/data/nemesis/settings/gen5w.launcher";

    private long since = SystemClock.uptimeMillis();
    private int sent;
    private int drawn;
    private long lastStamp;
    private long lastDrawn;
    private long sentGapNs;
    private long drawnGapMs;

    static boolean wanted() {
        try {
            BufferedReader in = new BufferedReader(new FileReader(SETTINGS));
            try {
                for (String line; (line = in.readLine()) != null; ) {
                    if (line.equals("mapmeter=1")) return true;
                }
            } finally {
                in.close();
            }
        } catch (IOException ignored) {
        }
        return false;
    }

    void onSent() {
        sent++;
    }

    void onDrawn(SurfaceTexture st) {
        long stamp = st.getTimestamp();
        // Android 4.4 also reports a drawing with no new picture.
        if (stamp == lastStamp) return;
        long now = SystemClock.uptimeMillis();
        if (lastStamp != 0L) sentGapNs = Math.max(sentGapNs, stamp - lastStamp);
        if (lastDrawn != 0L) drawnGapMs = Math.max(drawnGapMs, now - lastDrawn);
        lastStamp = stamp;
        lastDrawn = now;
        drawn++;
    }

    /** The figures since the last call. */
    String read(String name) {
        long now = SystemClock.uptimeMillis();
        long ms = Math.max(1L, now - since);
        if (lastDrawn != 0L) drawnGapMs = Math.max(drawnGapMs, now - lastDrawn);
        String text = name + ": " + Math.round(sent * 1000f / ms) + " sent, " + Math.round(drawn * 1000f / ms)
                + " drawn a second; longest wait " + sentGapNs / 1000000L + " / " + drawnGapMs + " ms";
        since = now;
        sent = 0;
        drawn = 0;
        sentGapNs = 0L;
        drawnGapMs = 0L;
        return text;
    }
}
