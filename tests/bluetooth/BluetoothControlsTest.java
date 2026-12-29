package com.gen5w.launcher.media;

import android.bluetooth.*;
import android.content.*;
import android.os.Handler;
import com.gen5w.launcher.ipc.SwitcherClient;
import java.util.*;
import java.util.concurrent.*;

public class BluetoothControlsTest implements BluetoothProfile {
    private final Context ctx = new Context();
    private final NowPlayingController player = new NowPlayingController(ctx);
    private final BluetoothAdapter adapter = new BluetoothAdapter();
    private final List<Integer> calls = new ArrayList<>();
    private boolean reject, uncertain;

    public boolean sendBTAudioCommand(int code, int arg) {
        assert arg == 0;
        if (reject) return false;
        calls.add(code);
        if (uncertain) throw new IllegalStateException();
        return true;
    }

    private void waitForCommands() throws Exception {
        ExecutorService pool = (ExecutorService) MediaRemoteTest.field(player, "remoteCmdExecutor").get(player);
        pool.submit(() -> {}).get(2, TimeUnit.SECONDS);
        Handler.flush();
        assert android.media.AudioManager.events.isEmpty();
    }

    private void packet(String name, String field, int value) throws Exception {
        Intent msg = new Intent(name);
        msg.getExtras().put(field, value);
        BroadcastReceiver receiver = (BroadcastReceiver) MediaRemoteTest.field(player, "mediaReceiver").get(player);
        receiver.onReceive(ctx, msg);
    }

    private void tap(String action) { assert player.dispatchMediaCommand(ctx, action); }

    void run() throws Exception {
        BluetoothAdapter.adapter = adapter;
        String bt = "com.hkmc.audio.btaudio.widgetupdate";
        packet(bt, "playstate", 1);
        assert adapter.attempts == 1;
        assert !MediaRemoteTest.field(player, "btAvrcpRequested").getBoolean(player);
        packet(bt, "playstate", 1);
        assert adapter.attempts == 1; // Back off on ticks.
        tap("media_prev"); tap("media_play_pause"); tap("media_next");
        waitForCommands();
        assert SwitcherClient.keys.equals(Arrays.asList("media_prev", "media_play_pause", "media_next"));
        SwitcherClient.keys.clear();
        adapter.deny = true;
        packet("com.hkmc.pandora.widgetupdate", "playstate", 1);
        packet(bt, "playstate", 1);
        assert adapter.attempts == 2 && !MediaRemoteTest.field(player, "btAvrcpRequested").getBoolean(player);
        adapter.deny = false;
        adapter.accept = true;
        packet("com.hkmc.pandora.widgetupdate", "playstate", 1);
        packet(bt, "playstate", 1);
        BluetoothProfile.ServiceListener late = adapter.callback;
        Handler.tick();
        late.onServiceConnected(12, this);
        assert adapter.closed == 1 && MediaRemoteTest.field(player, "btAvrcpProxy").get(player) == null;
        packet("com.hkmc.pandora.widgetupdate", "playstate", 1);
        packet(bt, "playstate", 1);
        tap("media_play_pause");
        adapter.callback.onServiceConnected(12, this);
        Handler.tick();
        waitForCommands();
        assert calls.equals(Arrays.asList(5)) : calls;
        packet(bt, "playstate", 0);
        tap("media_play_pause"); tap("media_prev"); tap("media_next");
        waitForCommands();
        assert calls.equals(Arrays.asList(5, 4, 8, 7)) : calls;
        assert SwitcherClient.keys.isEmpty();
        reject = true;
        tap("media_next"); waitForCommands();
        assert SwitcherClient.keys.equals(Arrays.asList("media_next"));
        reject = false;
        uncertain = true;
        tap("media_prev"); waitForCommands();
        assert calls.equals(Arrays.asList(5, 4, 8, 7, 8));
        assert SwitcherClient.keys.size() == 1;
        adapter.callback.onServiceDisconnected(12);
        MediaRemoteTest.set(player, "btRetryAt", 0L);
        tap("media_play_pause");
        packet("com.hkmc.pandora.widgetupdate", "playstate", 1);
        Handler.tick(); waitForCommands();
        assert SwitcherClient.keys.size() == 1 && calls.size() == 5;
        adapter.callback.onServiceConnected(12, this);
        player.release();
        assert adapter.closed == 2;
        System.out.println("Bluetooth: retry, timeout, late bind, pause/play, previous/next, rejection, single fallback, source guard and release OK");
    }

    public static void main(String[] args) throws Exception { new BluetoothControlsTest().run(); }
}
