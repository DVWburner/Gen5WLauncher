package com.gen5w.launcher.svc;

import com.gen5w.launcher.ipc.ProjectionState;
import java.util.HashMap;
import java.util.Map;

public final class ProjectionWidthTest {
    static class Fake implements ProjectionWidth.Settings {
        String driver = "driver1";
        boolean inPark = true;
        int writes;
        boolean change;
        int ignore, fail, switchOnWrite, failAfterWrite, unparkOnWrite;
        Map<String, String> values = new HashMap<String, String>();

        @Override
        public String profile() {
            return driver;
        }

        @Override
        public boolean parked() {
            return inPark;
        }

        @Override
        public String read(String key) {
            if (change) driver = "driver2";
            return values.get(key);
        }

        @Override
        public boolean write(String key, String value) {
            writes++;
            if (switchOnWrite == writes) driver = "driver2";
            if (unparkOnWrite == writes) inPark = false;
            if (writes == fail) return false;
            if (writes != ignore) values.put(key, value);
            return writes != failAfterWrite;
        }
    }

    static String reject(Fake f, String request, int expectedWrites) {
        try {
            ProjectionWidth.execute(f, request);
            throw new AssertionError(request);
        } catch (IllegalStateException expected) {
            assert f.writes == expectedWrites : "writes=" + f.writes + " expected=" + expectedWrites;
            return expected.getMessage();
        }
    }

    public static void main(String[] args) {
        assert ProjectionWidth.profile(1, true, false, false, false).equals("driver1");
        assert ProjectionWidth.profile(2, null, null, null, false).equals("driver2");
        assert ProjectionWidth.profile(3, false, false, true, false).equals("guest");
        assert ProjectionWidth.profile(1, true, true, false, false).isEmpty();
        assert ProjectionWidth.profile(1, false, false, false, false).isEmpty();
        assert ProjectionWidth.profile(1, true, false, false, true).isEmpty();
        assert ProjectionWidth.profile(null, null, null, null, null).isEmpty();
        assert ProjectionWidth.profile(1, false, true, false, false).isEmpty();
        assert ProjectionWidth.profile(2, true, false, false, false).isEmpty();
        assert ProjectionWidth.profile(null, true, false, false, false).equals("driver1");

        // Fail-closed PARK + not-moving safety guard unit checks
        assert ProjectionWidth.isParkedAndStationary(1, null, 0, 0f, null, null);
        assert ProjectionWidth.isParkedAndStationary(1, null, null, null, null, null); // ACC mode: verified Park, no HSCAN
        assert ProjectionWidth.isParkedAndStationary(null, "1", 0, 0f, null, null);
        assert ProjectionWidth.isParkedAndStationary(1, "0", 0, 0f, "1", "25"); // live Park+0 overrides stale snap
        assert !ProjectionWidth.isParkedAndStationary(0, "1", 0, 0f, "0", "0"); // live Drive overrides stale Park
        assert !ProjectionWidth.isParkedAndStationary(null, null, 0, 0f, "0", "0"); // fail-closed: unknown gear
        assert !ProjectionWidth.isParkedAndStationary(null, "--", 0, 0f, "0", "0"); // fail-closed: placeholder gear
        assert !ProjectionWidth.isParkedAndStationary(null, "0", 0, 0f, "0", "0"); // snap not in Park
        assert !ProjectionWidth.isParkedAndStationary(1, "1", 1, 0f, "0", "0"); // live moving flag
        assert !ProjectionWidth.isParkedAndStationary(1, "1", null, 0f, "1", "0"); // snap moving flag
        assert !ProjectionWidth.isParkedAndStationary(1, "1", 0, 2.5f, "0", "0"); // live speed > 0.5
        assert !ProjectionWidth.isParkedAndStationary(1, "1", 0, null, "0", "12.0"); // snap speed > 0.5

        for (String driver : new String[]{"driver1", "driver2", "guest"}) {
            for (String pair : new String[]{"0,0", "1,1", "0,1", "1,0"}) {
                Fake f = new Fake();
                f.driver = driver;
                for (String suffix : new String[]{"_dr1", "_dr2", ""}) {
                    f.values.put("androidauto_ss_osd" + suffix, pair.substring(0, 1));
                    f.values.put("carplay_ss_osd" + suffix, pair.substring(2));
                }
                String suffix = driver.equals("driver1") ? "_dr1" : driver.equals("driver2") ? "_dr2" : "";
                Map<String, String> expected = new HashMap<String, String>(f.values);
                String raw = ProjectionWidth.execute(f, "read");
                assert raw.equals(driver + "," + pair) && f.writes == 0;
                ProjectionState state = ProjectionState.parse(raw);
                boolean on = pair.equals("0,0");
                assert state.label().equals(on ? "ON" : "OFF");
                String next = on ? "1" : "0";
                String reply = ProjectionWidth.execute(f, state.toggleRequest());
                assert reply.equals(driver + "," + next + "," + next);
                assert state.matchesResult(ProjectionState.parse(reply));
                assert !state.matchesResult(state);
                expected.put("androidauto_ss_osd" + suffix, next);
                expected.put("carplay_ss_osd" + suffix, next);
                assert expected.equals(f.values);
                assert f.writes == (pair.equals("0,1") || pair.equals("1,0") ? 1 : 2);
                reject(f, state.toggleRequest(), f.writes);
                String back = ProjectionWidth.execute(f, ProjectionState.parse(reply).toggleRequest());
                assert back.equals(driver + (on ? ",0,0" : ",1,1"));
            }
        }
        String req = "toggle,driver1,0,0";
        Fake f = new Fake();
        reject(f, req, 0);
        f.values.put("androidauto_ss_osd_dr1", "0");
        reject(f, req, 0);
        f.values.put("carplay_ss_osd_dr1", "2");
        reject(f, req, 0);
        f.values.put("carplay_ss_osd_dr1", "0");
        // Verify PARK refusal: read still succeeds while not parked, toggle refuses with 0 writes and clear error.
        f.inPark = false;
        assert ProjectionWidth.execute(f, "read").equals("driver1,0,0") && f.writes == 0;
        String parkErr = reject(f, req, 0);
        assert ProjectionWidth.ERR_PARK_REQUIRED.equals(parkErr) : "unexpected error: " + parkErr;
        assert f.values.get("androidauto_ss_osd_dr1").equals("0") && f.values.get("carplay_ss_osd_dr1").equals("0");
        f.inPark = true;

        for (String invalid : new String[]{"driver1,aa,0", "toggle,driver1,1,1", "toggle,driver2,0,0",
                "toggle,driver1,0,0,0", "toggle,driver1,0,0;echo", "toggle,driver1,0,?"}) {
            reject(f, invalid, 0);
        }
        f.change = true;
        reject(f, req, 0);
        f.change = false;
        f.driver = "user_9";
        reject(f, "read", 0);
        f.driver = "driver1";
        f.fail = 2;
        reject(f, req, 3);
        assert ProjectionWidth.execute(f, "read").equals("driver1,0,0");
        f.ignore = 5;
        reject(f, req, 6);
        assert ProjectionWidth.execute(f, "read").equals("driver1,0,0");
        f.failAfterWrite = 8;
        reject(f, req, 10);
        assert ProjectionWidth.execute(f, "read").equals("driver1,0,0");
        f.switchOnWrite = 11;
        reject(f, req, 11);
        assert f.values.size() == 2 && f.values.get("carplay_ss_osd_dr1").equals("0");
        // Unparking after AA key write rolls back AA and never writes CarPlay key.
        Fake unpark = new Fake();
        unpark.values.put("androidauto_ss_osd_dr1", "0");
        unpark.values.put("carplay_ss_osd_dr1", "0");
        unpark.unparkOnWrite = 1;
        reject(unpark, req, 2); // write 1 = AA, unparked before CarPlay write -> write 2 = AA rollback
        assert unpark.values.get("androidauto_ss_osd_dr1").equals("0");
        assert unpark.values.get("carplay_ss_osd_dr1").equals("0");

        assert ProjectionState.parse("guest,0,?") == null;
        assert ProjectionState.parse("user_9,0,0") == null;
        assert ProjectionState.parse(null) == null;
        System.out.println("Combined projection switch passed: all 12 driver/state pairs, PARK/moving guard, stale requests, isolation, rejected and ignored writes, rollback, driver switch.");
    }
}
