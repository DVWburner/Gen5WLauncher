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

    public static void main(String[] args) {
        Set<String> both = new HashSet<>(Arrays.asList("hev.average", "hev.secondary", "hev.secondary_label"));
        Map<Integer, Integer> raw = new HashMap<>();
        Map<String, String> out = new HashMap<>();
        HybridEconomy economy = new HybridEconomy(Flags.class);
        HybridEconomy.Reader noReads = id -> { throw new AssertionError("Unexpected read " + id); };
        economy.sample(Collections.singleton("hv.soc"), noReads, out, 1);
        expect(true, out.isEmpty());
        new HybridEconomy(null).sample(both, noReads, out, 1);
        expect("--", out.get("hev.average"));
        expect("--", out.get("hev.secondary"));

        raw.put(10, 2);
        raw.put(14, 327);
        raw.put(22, 0);
        raw.put(32, 41);
        raw.put(41, 1);
        economy.sample(both, raw::get, out, 500);
        expect("32.7 MPG", out.get("hev.average"));
        expect("41 MPG", out.get("hev.secondary"));
        expect("Drive Avg", out.get("hev.secondary_label"));
        out.put("hv.soc", "50");
        HybridEconomy.expire(out, 4000);
        expect("41 MPG", out.get("hev.secondary"));
        HybridEconomy.expire(out, 4001);
        expect(Collections.singletonMap("hv.soc", "50"), out);

        raw.put(10, 3);
        economy.sample(Collections.singleton("hev.average"), id -> {
            if (id == 32 || id == 41) throw new AssertionError("Unrequested drive reading");
            return raw.get(id);
        }, out, 6000);
        expect("32.7 MPG", out.get("hev.average"));
        expect(null, out.get("hev.secondary"));
        HybridEconomy.expire(out, 5999);
        expect(null, out.get("hev.average"));

        for (Integer invalid : new Integer[]{null, -1, 1000, 1023, 65535}) {
            raw.put(14, invalid);
            economy.sample(both, raw::get, out, 7000);
            expect("--", out.get("hev.average"));
            expect("41 MPG", out.get("hev.secondary"));
        }
        raw.put(14, 327);
        raw.put(22, 255);
        economy.sample(both, raw::get, out, 7100);
        expect("--", out.get("hev.average"));
        raw.put(22, 0);
        for (Integer other : new Integer[]{null, 0, 1, 255}) {
            raw.put(10, other);
            economy.sample(both, raw::get, out, 7200);
            expect("--", out.get("hev.average"));
            expect("--", out.get("hev.secondary"));
        }
        economy.sample(both, id -> { throw new SecurityException(); }, out, 7300);
        expect("--", out.get("hev.average"));
        expect("--", out.get("hev.secondary"));
        System.out.println("Hybrid economy tests passed");
    }
}
