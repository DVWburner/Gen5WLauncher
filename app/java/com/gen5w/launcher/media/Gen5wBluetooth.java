package com.gen5w.launcher.media;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.KeyEvent;
import dalvik.system.PathClassLoader;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Bluetooth Audio only. OEM interface names and key semantics documented by
 * Jacob Pantuso's ccnc-gen5w CarMedia (20e6562). See docs/ccnc-gen5w-LICENSE.txt.
 * No synthetic touchscreen events, mode changes or media app launches.
 */
final class Gen5wBluetooth {
    private static final String API = "com.broadcom.bt.avrcp.IBluetoothAvrcpController";
    private static final int BT_MODE = 54, TOGGLE = 3, SEEK_NEXT = 225, SEEK_PREVIOUS = 226;
    private static final int PANEL = 1;
    private final Context app;
    private final Handler main;
    private volatile Link current;
    private long nextBind;
    // The mode manager and reflective lookups are confined to the media worker.
    private Object manager;
    private Method readMode;
    private ClassLoader broadcom;

    Gen5wBluetooth(Context context, Handler handler) { app = context; main = handler; }

    interface Guard { boolean active(); }

    private final class Link implements ServiceConnection {
        final CountDownLatch ready = new CountDownLatch(1);
        volatile IBinder binder;

        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            if (current != this) return;
            binder = service;
            ready.countDown();
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            if (current == this) {
                close();
            }
        }
    }

    // Called on entry into Bluetooth Audio and on a tap, never on periodic ticks.
    boolean prepare() {
        Link previous = current;
        if (previous != null) {
            if (previous.binder == null || previous.binder.isBinderAlive()) return true;
            close();
        }
        long now = SystemClock.elapsedRealtime();
        if (now < nextBind) return false;
        nextBind = now + 3000L;
        Link link = new Link();
        current = link;
        boolean bound = false;
        try {
            Intent request = new Intent(API);
            request.setPackage("com.android.bluetooth");
            bound = app.bindService(request, link, Context.BIND_AUTO_CREATE);
        } catch (RuntimeException | LinkageError unavailable) {
            // Some firmware only exposes the profile proxy.
        }
        if (!bound) {
            current = null;
            link.ready.countDown();
            return false;
        }
        main.postDelayed(() -> {
            if (current == link && link.binder == null) {
                close();
            }
        }, 2000L);
        return true;
    }

    void close() {
        Link link = current;
        current = null;
        nextBind = 0;
        if (link == null) return;
        link.ready.countDown();
        try { app.unbindService(link); } catch (RuntimeException ignored) { }
    }

    private Object modeManager() throws Exception {
        if (manager == null) {
            Class<?> type = Class.forName("com.hkmc.mode.ModeManager");
            readMode = type.getMethod("getCurrentMode");
            manager = type.getConstructor(Context.class).newInstance(app);
        }
        return manager;
    }

    private int mode() {
        try {
            Object target = modeManager();
            return ((Number) readMode.invoke(target)).intValue();
        } catch (Exception | LinkageError unsupported) { return -1; }
    }

    boolean modeAllowsBluetooth() {
        int currentMode = mode();
        return currentMode < 0 || currentMode == BT_MODE;
    }

    // A true return consumes a tap, including an uncertain result after dispatch.
    // Only missing APIs and explicit rejection permit fallback.
    boolean send(boolean toggle, boolean next, Guard guard) {
        if (!guard.active()) return true;
        if (toggle) return toggle(guard);
        int mode = mode();
        if (mode >= 0 && mode != BT_MODE) return true;
        if (mode < 0) {
            return false;
        }
        if (!guard.active()) return true;
        Method seek;
        try {
            seek = manager.getClass().getMethod("handleKeyForService",
                    int.class, int.class, int.class, int.class, int.class, boolean.class);
        } catch (Exception | LinkageError unsupported) {
            return false;
        }
        if (!guard.active()) return true;
        int key = next ? SEEK_NEXT : SEEK_PREVIOUS;
        try {
            // Always release the same key. Never issue the alternative route as well.
            try {
                seek.invoke(manager, KeyEvent.ACTION_DOWN, key, 0, PANEL, 0, false);
            } finally {
                seek.invoke(manager, KeyEvent.ACTION_UP, key, 0, PANEL, 0, false);
            }
        } catch (Exception | LinkageError failed) {
            // The key may already have reached the player.
        }
        return true;
    }

    private ClassLoader library() throws ClassNotFoundException {
        if (broadcom == null) {
            ClassLoader parent = Gen5wBluetooth.class.getClassLoader();
            try {
                Class.forName(API, false, parent);
                broadcom = parent;
            } catch (ClassNotFoundException absent) {
                ClassLoader loader = new PathClassLoader("/system/framework/com.broadcom.bt.jar", parent);
                Class.forName(API, false, loader);
                broadcom = loader;
            }
        }
        return broadcom;
    }

    private boolean toggle(Guard guard) {
        Link link = current;
        if (link == null) return false;
        try {
            link.ready.await(700, TimeUnit.MILLISECONDS);
        } catch (InterruptedException closed) {
            Thread.currentThread().interrupt();
            return true;
        }
        if (!modeAllowsBluetooth() || !guard.active()) return true;
        if (current != link) return false;
        IBinder binder = link.binder;
        if (binder == null || !binder.isBinderAlive()) return false;
        Method method;
        Object remote;
        try {
            ClassLoader loader = library();
            Class<?> stub = Class.forName(API + "$Stub", true, loader);
            remote = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
            method = Class.forName(API, false, loader).getMethod("sendBTAudioCommand", int.class, int.class);
            if (remote == null) throw new IllegalStateException();
        } catch (Exception | LinkageError unsupported) {
            return false;
        }
        if (current != link || !guard.active()) return true;
        try {
            // Toggle the actual player. A delayed widget state cannot reverse the requested action.
            return !Boolean.FALSE.equals(method.invoke(remote, TOGGLE, 0));
        } catch (Exception | LinkageError error) {
            return true; // A lost reply does not mean the toggle failed.
        }
    }
}
