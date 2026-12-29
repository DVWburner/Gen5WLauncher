package com.gen5w.launcher.svc;

import com.gen5w.launcher.ipc.ProjectionState;
import java.util.HashMap;
import java.util.Map;

public final class ProjectionWidthTest {
    static class Fake implements ProjectionWidth.Settings {
        String driver = "driver1";
        int writes;
        boolean change;
        int ignore, fail, switchOnWrite, failAfterWrite;
        Map<String, String> values = new HashMap<>();
        public String profile() { return driver; }
        public String read(String key) {
            if (change) driver = "driver2";
            return values.get(key);
        }
        public boolean write(String key, String value) {
            writes++;
            if (switchOnWrite == writes) driver = "driver2";
            if (writes == fail) return false;
            if (writes != ignore) values.put(key, value);
            return writes != failAfterWrite;
        }
    }

    static void reject(Fake f, String request, int expectedWrites) {
        try {
            ProjectionWidth.execute(f, request);
            throw new AssertionError(request);
        } catch (IllegalStateException expected) {
            assert f.writes == expectedWrites;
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
        for (String driver : new String[]{"driver1", "driver2", "guest"}) {
            for (String pair : new String[]{"0,0","1,1","0,1","1,0"}) {
                Fake f = new Fake();
                f.driver = driver;
                for (String suffix : new String[]{"_dr1", "_dr2", ""}) {
                    f.values.put("androidauto_ss_osd" + suffix, pair.substring(0,1));
                    f.values.put("carplay_ss_osd" + suffix, pair.substring(2));
                }
                String suffix = driver.equals("driver1") ? "_dr1" : driver.equals("driver2") ? "_dr2" : "";
                Map<String, String> expected = new HashMap<>(f.values);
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
        f.values.put("androidauto_ss_osd_dr1","0");
        reject(f, req, 0);
        f.values.put("carplay_ss_osd_dr1","2");
        reject(f, req, 0);
        f.values.put("carplay_ss_osd_dr1","0");
        for (String invalid : new String[]{"driver1,aa,0","toggle,driver1,1,1","toggle,driver2,0,0",
                "toggle,driver1,0,0,0","toggle,driver1,0,0;echo","toggle,driver1,0,?"})
            reject(f, invalid, 0);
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
        assert ProjectionState.parse("guest,0,?") == null;
        assert ProjectionState.parse("user_9,0,0") == null;
        assert ProjectionState.parse(null) == null;
        System.out.println("Combined projection switch passed: all 12 driver/state pairs, stale requests, isolation, rejected and ignored writes, rollback, driver switch.");
    }
}
