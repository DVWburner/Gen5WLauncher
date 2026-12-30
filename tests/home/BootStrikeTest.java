package com.gen5w.launcher.svc;

import java.io.File;
import java.nio.file.Files;
import static com.gen5w.launcher.svc.BootStrikeGuard.Result.*;

public final class BootStrikeTest {
    private static final String A = "7b56c230-96d1-410e-80a3-4294a5d00ef1";
    private static final String B = "7b56c230-96d1-410e-80a3-4294a5d00ef2";
    private static final String C = "7b56c230-96d1-410e-80a3-4294a5d00ef3";

    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        File id = new File(dir, "boot_id");
        assert BootStrikeGuard.readId(id).isEmpty();
        Files.write(id.toPath(), "bad-id\n".getBytes("US-ASCII"));
        assert BootStrikeGuard.readId(id).isEmpty();
        Files.write(id.toPath(), (A + "\n").getBytes("US-ASCII"));
        assert A.equals(BootStrikeGuard.readId(id));

        // Old installs have no boot ID. Simulate the service replacement at
        // 24.369 -> 60.616 seconds, then a new boot at 24.503 seconds.
        File stateFile = new File(dir, "switcher-state.properties");
        Files.write(stateFile.toPath(), "schemaVersion=4\nhomeEnabled=true\nstrikes=0\n".getBytes("US-ASCII"));
        SwitcherStateStore store = new SwitcherStateStore(dir);
        SwitcherStateStore.State s = store.load();
        assert s.lastCountedBootId.isEmpty() && s.homeEnabled;
        assert BootStrikeGuard.record(s, A) == COUNTED && s.strikes == 1;
        store.save(s);
        s = new SwitcherStateStore(dir).load();
        assert BootStrikeGuard.record(s, A) == SAME_BOOT && s.strikes == 1;
        assert BootStrikeGuard.record(s, B) == COUNTED && s.strikes == 2;
        store.save(s);
        s = store.load();
        assert BootStrikeGuard.record(s, B) == SAME_BOOT && s.strikes == 2;
        assert BootStrikeGuard.record(s, C) == REVERT && s.strikes == 2;
        // Normal health confirmation followed by a restart on that same boot.
        s.strikes = 0;
        store.save(s);
        s = store.load();
        assert BootStrikeGuard.record(s, B) == SAME_BOOT && s.strikes == 0;
        assert BootStrikeGuard.record(s, C) == COUNTED && s.strikes == 1;
        assert BootStrikeGuard.record(s, "") == COUNTED && s.strikes == 2;
        assert BootStrikeGuard.record(s, "") == REVERT;
        for (String reason : new String[]{"boot_strikes", "usb_kill_switch", "watchdog_crashes", "manual_revert"}) {
            s.homeEnabled = false;
            s.userChoseStock = reason.equals("manual_revert");
            s.trippedReason = reason;
            store.save(s);
            s = store.load();
            assert !s.homeEnabled && reason.equals(s.trippedReason);
            assert s.userChoseStock == reason.equals("manual_revert");
        }
        System.out.println("PASS: upgrade restart, consecutive boots, confirmed boot, unknown ID, fallback persistence");
    }
}
