package com.gen5w.launcher;

import com.gen5w.launcher.ipc.SwitcherClient;

public final class ProjectionSwitchTest {
    public static void main(String[] args) {
        ProjectionSwitch s = new ProjectionSwitch(message -> {});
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
        SwitcherClient.callback.onResult(false, "failed");
        assert !s.ready();
        s.toggle();
        assert "read".equals(SwitcherClient.request);
        System.out.println("Projection UI passed: double taps, unknown state, mixed pair, read-only retry and late driver reply.");
    }
}
