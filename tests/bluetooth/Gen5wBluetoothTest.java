package com.gen5w.launcher.media;

import android.content.*;
import android.os.Handler;
import android.os.IBinder;
import com.gen5w.launcher.ipc.SwitcherClient;
import com.broadcom.bt.avrcp.IBluetoothAvrcpController;
import com.hkmc.mode.ModeManager;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.*;

public class Gen5wBluetoothTest extends Context {
    ServiceConnection connection;
    int binds, closed;
    boolean fail;
    List<Integer> sent = new ArrayList<>();
    final NowPlayingController player = new NowPlayingController(this);
    final String bt = "com.hkmc.audio.btaudio.widgetupdate";
    final IBinder binder = (IBinder) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[] { IBinder.class },
            (obj, m, args) -> Boolean.TRUE);

    @Override
    public boolean bindService(Intent intent, ServiceConnection callback, int flags) {
        if (!"com.broadcom.bt.avrcp.IBluetoothAvrcpController".equals(intent.getAction())) return false;
        assert "com.android.bluetooth".equals(intent.pkg) && flags == 1;
        connection = callback;
        binds++;
        return true;
    }

    @Override
    public void unbindService(ServiceConnection service) {
        assert connection == service;
        closed++;
    }

    private void packet(String name, String field, Object value) throws Exception {
        Intent msg = new Intent(name);
        msg.getExtras().put(field, value);
        BroadcastReceiver receiver = (BroadcastReceiver) MediaRemoteTest.field(player, "mediaReceiver").get(player);
        receiver.onReceive(this, msg);
    }

    private void tap(String cmd) { assert player.dispatchMediaCommand(this, cmd); }

    private void drain() throws Exception {
        ExecutorService worker = (ExecutorService) MediaRemoteTest.field(player, "remoteCmdExecutor").get(player);
        worker.submit(() -> {}).get(2, TimeUnit.SECONDS);
        Handler.flush();
        assert android.media.AudioManager.events.isEmpty() && SwitcherClient.keys.isEmpty();
    }

    void run() throws Exception {
        IBluetoothAvrcpController.Stub.service = (cmd, arg) -> {
            assert arg == 0;
            sent.add(cmd);
            if (fail) throw new IllegalStateException("reply lost");
            return true;
        };
        ModeManager.mode = 54;
        packet(bt, "playstate", 1);
        assert binds == 1;
        packet(bt, "playstate", 1);
        tap("media_play_pause");
        connection.onServiceConnected(null, binder);
        drain();
        assert sent.equals(Arrays.asList(3));
        packet(bt, "playstate", 0);
        tap("media_play_pause"); tap("media_prev"); tap("media_next");
        drain();
        assert sent.equals(Arrays.asList(3, 3));
        assert ModeManager.calls.equals(Arrays.asList("226/0", "226/1", "225/0", "225/1"));
        assert binds == 1;
        // The OEM may already have changed source while Home still shows the phone.
        ModeManager.mode = 13;
        tap("media_next"); tap("media_play_pause"); drain();
        assert sent.size() == 2 && ModeManager.calls.size() == 4;
        ModeManager.mode = 54;
        fail = true;
        ModeManager.failDown = true;
        tap("media_play_pause"); tap("media_next"); drain();
        assert sent.size() == 3 && ModeManager.calls.size() == 6 && "225/1".equals(ModeManager.calls.get(5));
        fail = false;
        ModeManager.failDown = false;
        connection.onServiceDisconnected(null);
        tap("media_play_pause");
        ServiceConnection late = connection;
        assert binds == 2;
        packet("com.hkmc.pandora.widgetupdate", "playstate", 1);
        late.onServiceConnected(null, binder);
        drain();
        assert sent.size() == 3 && closed == 2;
        packet(bt, "playstate", 1);
        assert binds == 3;
        Handler.tick();
        assert closed == 3;
        tap("media_play_pause");
        connection.onServiceConnected(null, binder);
        drain();
        assert sent.size() == 4;
        // A busy media worker must discard old actions even if the source is unchanged.
        ExecutorService worker = (ExecutorService) MediaRemoteTest.field(player, "remoteCmdExecutor").get(player);
        CountDownLatch busy = new CountDownLatch(1);
        worker.submit(() -> { busy.await(); return null; });
        tap("media_next");
        tap("media_play_pause");
        android.os.SystemClock.now += 1500;
        busy.countDown();
        drain();
        assert sent.size() == 4 && ModeManager.calls.size() == 6;
        // An explicit rejection permits exactly one system key.
        IBluetoothAvrcpController.Stub.service = (cmd, arg) -> false;
        tap("media_play_pause");
        worker.submit(() -> {}).get(2, TimeUnit.SECONDS);
        assert SwitcherClient.keys.equals(Arrays.asList("media_play_pause"));
        assert android.media.AudioManager.events.isEmpty();
        player.release();
        assert closed == 4;
        System.out.println("Gen5W: service bind, pending toggle, play/pause, SEEK key pairs, wrong mode, ambiguous reply, stale bind, reconnect and timeout OK");
    }

    public static void main(String[] args) throws Exception { new Gen5wBluetoothTest().run(); }
}
