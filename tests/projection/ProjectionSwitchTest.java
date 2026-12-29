package com.gen5w.launcher;

import com.gen5w.launcher.ipc.SwitcherClient;

public final class ProjectionSwitchTest {
    public static void main(String[] args) {
        final String[] lastNotice = new String[]{""};
        ProjectionSwitch s = new ProjectionSwitch(new ProjectionSwitch.Listener() {
            @Override
            public void changed(String message) {
                lastNotice[0] = message;
            }
        });
        s.refresh();
        assert "read".equals(SwitcherClient.request);
        s.toggle();
        assert SwitcherClient.count == 1 && !s.ready();
        SwitcherClient.callback.onResult(true, "driver1,0,0");
        assert "ON".equals(s.label());
        s.toggle();
        s.toggle();
        s.refresh();
        assert SwitcherClient.count == 2 && "toggle,driver1,0,0".equals(SwitcherClient.request);
        SwitcherClient.callback.onResult(true, "driver1,1,1");
        assert "OFF".equals(s.label());
        s.toggle();
        assert "toggle,driver1,1,1".equals(SwitcherClient.request);
        SwitcherClient.callback.onResult(true, "driver1,0,1");
        assert !s.ready();
        s.toggle();
        assert "read".equals(SwitcherClient.request);
        SwitcherClient.callback.onResult(true, "driver1,0,1");
        assert "OFF".equals(s.label());
        s.toggle();
        assert "toggle,driver1,0,1".equals(SwitcherClient.request);
        SwitcherClient.SimpleCallback late = SwitcherClient.callback;
        s.reset();
        s.refresh();
        SwitcherClient.callback.onResult(true, "guest,1,1");
        late.onResult(true, "driver1,0,0");
        assert "guest".equals(s.driver()) && "OFF".equals(s.label());
        s.toggle();
        SwitcherClient.callback.onResult(false, "Park vehicle before changing phone projection mode.");
        assert !s.ready();
        assert "Park vehicle before changing phone projection mode.".equals(lastNotice[0]);
        s.toggle();
        assert "read".equals(SwitcherClient.request);
        SwitcherClient.callback.onResult(false, "");
        assert !s.ready();
        assert "Unable to verify. Refresh to check.".equals(lastNotice[0]);
        System.out.println("Projection UI passed: double taps, unknown state, mixed pair, PARK refusal notice, read-only retry and late driver reply.");
    }
}
