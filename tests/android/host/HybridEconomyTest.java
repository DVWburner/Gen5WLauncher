package com.gen5w.launcher.ipc;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class HybridEconomyTest {
    // Arbitrary IDs ensure the reader uses the firmware's names, not numeric guesses.
    public static final class Flags {
        public static final int AVG_FCU = 10, AVG_FCI = 14, AVG_FCL_DIGIT = 22;
        public static final int AVG_FCL_DRIVE_INFO = 32, AVG_FCI_DIGIT = 41;
    }

    private static void expect(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }

    private static void expectNear(float expected, float actual, float eps) {
        if (Float.isNaN(actual) || Math.abs(expected - actual) > eps) {
            throw new AssertionError("Expected ~" + expected + ", got " + actual);
        }
    }

    public static void main(String[] args) {
        Set<String> both = new HashSet<String>(Arrays.asList("hev.average", "hev.secondary", "hev.secondary_label"));
        Map<Integer, Integer> raw = new HashMap<Integer, Integer>();
        Map<String, String> out = new HashMap<String, String>();
        HybridEconomy economy = new HybridEconomy(Flags.class);
        HybridEconomy.Reader noReads = new HybridEconomy.Reader() {
            @Override
            public Integer read(int id) {
                throw new AssertionError("Unexpected read " + id);
            }
        };

        // 1. Demand gating: non-HEV keys perform zero Binder reads
        economy.sample(Collections.singleton("hv.soc"), noReads, out, 1);
        expect(true, out.isEmpty());

        // Missing HEVFlag class yields "--" safely
        new HybridEconomy(null).sample(both, noReads, out, 1);
        expect("--", out.get("hev.average"));
        expect("--", out.get("hev.secondary"));

        // 2. Native US MPG (AVG_FCU = 2) + staleness expiry at 3500ms
        raw.put(10, 2);
        raw.put(14, 327);
        raw.put(22, 0);
        raw.put(32, 41);
        raw.put(41, 1);
        HybridEconomy.Reader mapReader = new HybridEconomy.Reader() {
            @Override
            public Integer read(int id) {
                return raw.get(Integer.valueOf(id));
            }
        };
        economy.sample(both, mapReader, out, 500);
        expect("32.7 MPG", out.get("hev.average"));
        expect("41 MPG", out.get("hev.secondary"));
        expect("Drive Avg", out.get("hev.secondary_label"));
        expect("MPG_US", out.get("hev.unit"));
        out.put("hv.soc", "50");
        HybridEconomy.expire(out, 4000);
        expect("41 MPG", out.get("hev.secondary"));
        HybridEconomy.expire(out, 4001);
        expect(Collections.singletonMap("hv.soc", "50"), out);

        // 3. Native UK MPG (AVG_FCU = 3) + partial demand gating
        raw.put(10, 3);
        economy.sample(Collections.singleton("hev.average"), new HybridEconomy.Reader() {
            @Override
            public Integer read(int id) {
                if (id == 32 || id == 41) throw new AssertionError("Unrequested drive reading");
                return raw.get(Integer.valueOf(id));
            }
        }, out, 6000);
        expect("32.7 MPG", out.get("hev.average"));
        expect("MPG_UK", out.get("hev.unit"));
        expect(null, out.get("hev.secondary"));
        // Backwards clock / stale sample expires cleanly
        HybridEconomy.expire(out, 5999);
        expect(null, out.get("hev.average"));
        expect(null, out.get("hev.unit"));

        // 4. Native metric AVG_FCU codes: 0 = km/L, 1 = L/100km (Issue #14)
        out.clear();
        raw.put(10, 0);
        raw.put(14, 185);
        raw.put(22, 0);
        raw.put(32, 21);
        raw.put(41, 1);
        economy.sample(both, mapReader, out, 6500);
        expect("18.5 km/L", out.get("hev.average"));
        expect("21 km/L", out.get("hev.secondary"));
        expect("km/L", out.get("hev.unit"));

        out.clear();
        raw.put(10, 1);
        raw.put(14, 54);
        raw.put(22, 0);
        raw.put(32, 6);
        raw.put(41, 1);
        economy.sample(both, mapReader, out, 6600);
        expect("5.4 L/100km", out.get("hev.average"));
        expect("6 L/100km", out.get("hev.secondary"));
        expect("L/100km", out.get("hev.unit"));

        // 5. Explicit unit conversions (Issue #14: km/L = US MPG * 0.425144)
        expect("32.7 MPG", HybridEconomy.formatForUnit("32.7 MPG", "MPG_US", ""));
        expect("13.9 km/L", HybridEconomy.formatForUnit("32.7 MPG", "MPG_US", "km/L"));
        expect("17.4 km/L", HybridEconomy.formatForUnit("41 MPG", "MPG_US", "km/l"));
        expect("7.2 L/100km", HybridEconomy.formatForUnit("32.7 MPG", "MPG_US", "L/100km"));
        expect("11.6 km/L", HybridEconomy.formatForUnit("32.7 MPG", "MPG_UK", "km/L"));
        expect("18.5 km/L", HybridEconomy.formatForUnit("5.4 L/100km", "L/100km", "km/L"));
        expect("18.5 km/L", HybridEconomy.formatForUnit("18.5 km/L", "km/L", "km/L"));
        expect("43.5 MPG", HybridEconomy.formatForUnit("18.5 km/L", "km/L", "MPG"));
        expect("0.0 km/L", HybridEconomy.formatForUnit("0.0 MPG", "MPG_US", "km/L"));
        expect("--", HybridEconomy.formatForUnit("0.0 MPG", "MPG_US", "L/100km"));
        expect("--", HybridEconomy.formatForUnit("0.0 L/100km", "L/100km", "km/L"));
        expect("--", HybridEconomy.formatForUnit("--", "MPG_US", "km/L"));
        expectNear(13.9f, HybridEconomy.parseNumeric("32.7 MPG", "MPG_US", "km/L"), 0.05f);
        expect(true, Float.isNaN(HybridEconomy.parseNumeric("--", "MPG_US", "km/L")));

        // 6. Invalid raw values, invalid digits, invalid units, and Binder errors
        raw.put(10, 2);
        raw.put(32, 41);
        raw.put(41, 1);
        for (Integer invalid : new Integer[]{null, -1, 1000, 1023, 65535}) {
            raw.put(14, invalid);
            economy.sample(both, mapReader, out, 7000);
            expect("--", out.get("hev.average"));
            expect("41 MPG", out.get("hev.secondary"));
        }
        raw.put(14, 327);
        raw.put(22, 255);
        economy.sample(both, mapReader, out, 7100);
        expect("--", out.get("hev.average"));
        raw.put(22, 0);
        for (Integer other : new Integer[]{null, -1, 4, 255}) {
            raw.put(10, other);
            economy.sample(both, mapReader, out, 7200);
            expect("--", out.get("hev.average"));
            expect("--", out.get("hev.secondary"));
        }
        economy.sample(both, new HybridEconomy.Reader() {
            @Override
            public Integer read(int id) {
                throw new SecurityException();
            }
        }, out, 7300);
        expect("--", out.get("hev.average"));
        expect("--", out.get("hev.secondary"));

        // 7. Regression tests for Issue #13 NowPlayingNormalizer CarPlay timing & sentinel handling
        testNowPlayingCarPlayTimingAndSentinels();

        System.out.println("Hybrid economy & NowPlaying CarPlay tests passed");
    }

    private static void testNowPlayingCarPlayTimingAndSentinels() {
        // CarPlay full track update at t=10s: 0:10 / 4:00
        Map<String, Object> cpStart = new HashMap<String, Object>();
        cpStart.put("filename", "Blinding Lights");
        cpStart.put("artist_name", "The Weeknd");
        cpStart.put("playstate", Integer.valueOf(1));
        cpStart.put("audio_current_time", Long.valueOf(10_000L));
        cpStart.put("audio_total_time", Long.valueOf(240_000L));
        NowPlayingNormalizer.State st = NowPlayingNormalizer.applyBroadcast(
                NowPlayingNormalizer.State.IDLE, "com.hkmc.dipoaudio.widgetupdate", cpStart, 10_000L);
        expect("0:10", st.toTelemetryMap(10_000L).get("media.elapsed"));
        expect("4:00", st.toTelemetryMap(10_000L).get("media.duration"));

        // Issue #13: CarPlay emits no periodic ticks — elapsed MUST keep advancing past 3.5s!
        Map<String, String> after15s = st.toTelemetryMap(25_000L);
        expect("0:25", after15s.get("media.elapsed"));
        expect("4:00", after15s.get("media.duration"));

        // Clamped at duration if track reaches end without next broadcast
        Map<String, String> atEnd = st.toTelemetryMap(300_000L);
        expect("4:00", atEnd.get("media.elapsed"));
        expect("100", atEnd.get("media.progress"));

        // Issue #13: DiPO partial update with playstate=-1 and audio_total_time=-1/0 must NOT wipe playing or duration
        Map<String, Object> partialSentinel = new HashMap<String, Object>();
        partialSentinel.put("playstate", Integer.valueOf(-1));
        partialSentinel.put("audio_total_time", Long.valueOf(-1L));
        partialSentinel.put("audio_current_time", Long.valueOf(-1L));
        st = NowPlayingNormalizer.applyBroadcast(st, "com.hkmc.dipoaudio.widgetupdate", partialSentinel, 30_000L);
        expect(true, Boolean.valueOf(st.playing));
        expect("4:00", st.toTelemetryMap(30_000L).get("media.duration"));
        expect("0:30", st.toTelemetryMap(30_000L).get("media.elapsed"));

        // Pausing without audio_current_time snapshots interpolated elapsed (0:35) instead of jumping back to 0:10
        Map<String, Object> pause = new HashMap<String, Object>();
        pause.put("update_key", Integer.valueOf(NowPlayingNormalizer.MASK_PLAYSTATE));
        pause.put("playstate", Integer.valueOf(0));
        st = NowPlayingNormalizer.applyBroadcast(st, "com.hkmc.dipoaudio.widgetupdate", pause, 35_000L);
        expect("PAUSED", st.toTelemetryMap(50_000L).get("media.state"));
        expect("0:35", st.toTelemetryMap(50_000L).get("media.elapsed"));

        // Earlier invisible=true followed by a track with positive audio_total_time clears timeInvisible
        Map<String, Object> inv = new HashMap<String, Object>();
        inv.put("update_key", Integer.valueOf(NowPlayingNormalizer.MASK_INVISIBLE));
        inv.put("invisible", Boolean.TRUE);
        st = NowPlayingNormalizer.applyBroadcast(st, "com.hkmc.dipoaudio.widgetupdate", inv, 51_000L);
        expect("--:--", st.toTelemetryMap(51_000L).get("media.duration"));

        Map<String, Object> nextTrack = new HashMap<String, Object>();
        nextTrack.put("update_key", Integer.valueOf(NowPlayingNormalizer.MASK_TITLE | NowPlayingNormalizer.MASK_CUR_TIME));
        nextTrack.put("filename", "Save Your Tears");
        nextTrack.put("audio_current_time", Long.valueOf(5_000L));
        nextTrack.put("audio_total_time", Long.valueOf(215_000L)); // even if MASK_TOTAL_TIME bit omitted while duration==0
        st = NowPlayingNormalizer.applyBroadcast(st, "com.hkmc.dipoaudio.widgetupdate", nextTrack, 52_000L);
        expect("3:35", st.toTelemetryMap(52_000L).get("media.duration"));
        expect("0:05", st.toTelemetryMap(52_000L).get("media.elapsed"));
    }
}
