package com.gen5w.launcher.media;

import java.lang.reflect.*;
import java.util.*;
import android.os.IBinder;
import com.gen5w.launcher.ipc.SwitcherClient;

public class MediaRemoteTest {
    final List<Integer> commands = new ArrayList<>();
    public void sendCommand(int code, int arg) { commands.add(code); }
    public void sendBTAudioCommand(int code, int arg) { commands.add(code); }

    static Field field(Object o, String key) throws Exception {
        Field f = o.getClass().getDeclaredField(key);
        f.setAccessible(true);
        return f;
    }

    static void set(Object o, String key, Object value) throws Exception {
        field(o, key).set(o, value);
    }

    void run() throws Exception {
        android.content.Context ctx = new android.content.Context();
        NowPlayingController p = new NowPlayingController(ctx);
        try {
            Map slots = (Map) field(p, "remoteSlots").get(p);
            for (String id : new String[] { "android_auto", "usb_music", "carplay", "bt_audio" }) {
                if ("bt_audio".equals(id)) set(p, "btAvrcpProxy", this);
                else {
                    Object slot = slots.get(id);
                    set(slot, "ifaceProxy", this);
                    set(slot, "sendCmdMethod", getClass().getMethod("sendCommand", int.class, int.class));
                    set(slot, "binder", Proxy.newProxyInstance(getClass().getClassLoader(), new Class[] { IBinder.class },
                            (o, m, args) -> Boolean.TRUE));
                }
                com.gen5w.launcher.ipc.NowPlayingNormalizer.State state = p.getState().copy();
                state.sourceId = id; state.playing = true; state.title = "Music";
                set(p, "currentState", state);
                commands.clear();
                java.util.concurrent.ExecutorService worker = (java.util.concurrent.ExecutorService)
                        field(p, "remoteCmdExecutor").get(p);
                p.dispatchMediaCommand(ctx, "media_play_pause");
                worker.submit(() -> {}).get(2, java.util.concurrent.TimeUnit.SECONDS);
                if (!p.getState().playing) throw new AssertionError(id + " changed before broadcast");
                // Simulate the authoritative paused update between the two taps.
                state.playing = false;
                set(p, "currentState", state);
                p.dispatchMediaCommand(ctx, "media_play_pause");
                worker.submit(() -> {}).get(2, java.util.concurrent.TimeUnit.SECONDS);
                List<Integer> expected = "bt_audio".equals(id) ? Arrays.asList(5, 4) : Arrays.asList(3, 3);
                if (!expected.equals(commands) || !android.media.AudioManager.events.isEmpty() || !SwitcherClient.keys.isEmpty())
                    throw new AssertionError(id + " " + commands);
            }
            System.out.println("4 simulated native media remotes, 2 taps per source, no duplicate keys");
        } finally { p.release(); }
    }

    public static void main(String[] args) throws Exception { new MediaRemoteTest().run(); }
}
