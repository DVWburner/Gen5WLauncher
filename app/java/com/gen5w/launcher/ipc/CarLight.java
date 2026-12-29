package com.gen5w.launcher.ipc;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Binder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.Locale;

/**
 * Whether the car's screens are in their day or night state.
 *
 * It asks the service behind the car's own display settings, the same one that the car's Android
 * Auto app asks for the phone, so the page and the phone's map get one answer. It works without a
 * phone. Only the car's public client classes are used, by name: a car without them shows night.
 *
 * Hardening:
 *  - Initial IVideoSetupService connect runs off the UI thread (seeded from last-known SharedPreferences).
 *  - Automatic light-sensor flips are debounced by 4,000 ms (tunnel/underpass protection) while
 *    initial boot reads, manual OEM MODE_DAY/MODE_NIGHT, and user settings overrides apply immediately.
 *  - Registers IBinder.DeathRecipient so if com.hkmc.micom.videosetup restarts, the client reconnects.
 *  - Supports Launcher SharedPreferences look override ("auto" | "day" | "night") alongside
 *    /data/nemesis/settings/gen5w.launcher pagelook=.
 */
public final class CarLight {
    public interface Listener {
        /** Called on the UI thread, only on a change. */
        void onCarLight(boolean day);
    }

    public static final long AUTO_DEBOUNCE_MS = CarLightDebouncer.AUTO_DEBOUNCE_MS;
    public static final String PREF_LOOK_OVERRIDE = "car_light_look_override";

    private static final String TAG = "Gen5WCarLight";
    private static final String PREFS = "gen5w_launcher_prefs";
    private static final String PREF_LAST_DAY = "car_light_last_day";
    private static final String SETTINGS = "/data/nemesis/settings/gen5w.launcher";
    /** The car's display mode setting. Any other value means automatic. */
    private static final int MODE_DAY = 1;
    private static final int MODE_NIGHT = 2;
    private static final long LOOK_AGAIN_MS = 3000L;
    private static final int LOOKS = 40;

    private static CarLight instance;
    private static Handler worker;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile Context appContext;
    private Listener listener;
    private volatile boolean day;

    /** Worker-thread-owned state below. */
    private final CarLightDebouncer debouncer = new CarLightDebouncer(false, false, AUTO_DEBOUNCE_MS);
    private Object service;
    private IBinder serviceBinder;
    private int looks;

    private static final class Reading {
        final boolean valid;
        final boolean day;
        final boolean immediate;

        private Reading(boolean valid, boolean day, boolean immediate) {
            this.valid = valid;
            this.day = day;
            this.immediate = immediate;
        }

        static Reading invalid() {
            return new Reading(false, false, false);
        }

        static Reading immediate(boolean day) {
            return new Reading(true, day, true);
        }

        static Reading auto(boolean day) {
            return new Reading(true, day, false);
        }
    }

    private final IBinder.DeathRecipient deathRecipient = new IBinder.DeathRecipient() {
        @Override
        public void binderDied() {
            worker.post(new Runnable() {
                @Override
                public void run() {
                    Log.w(TAG, "videosetup binder died, scheduling reconnect");
                    clearServiceOnWorker();
                    looks = 0;
                    worker.removeCallbacks(read);
                    worker.postDelayed(read, LOOK_AGAIN_MS);
                }
            });
        }
    };

    private final Runnable debounceConfirm = new Runnable() {
        @Override
        public void run() {
            Reading r = readNow();
            long nowMs = SystemClock.uptimeMillis();
            CarLightDebouncer.Decision d = r.valid
                    ? debouncer.evaluate(r.day, r.immediate, nowMs)
                    : debouncer.onTimerFired(nowMs);
            applyDecisionOnWorker(d);
        }
    };

    private final Runnable read = new Runnable() {
        @Override
        public void run() {
            Reading r = readNow();
            if (!r.valid) {
                return;
            }
            CarLightDebouncer.Decision d = debouncer.evaluate(r.day, r.immediate, SystemClock.uptimeMillis());
            applyDecisionOnWorker(d);
        }
    };

    /** The car calls this for each change of its display. What changed is then read, not guessed. */
    private final Binder watcher = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code < FIRST_CALL_TRANSACTION || code > LAST_CALL_TRANSACTION) {
                return super.onTransact(code, data, reply, flags);
            }
            if (reply != null) {
                reply.writeNoException();
            }
            refresh();
            return true;
        }
    };

    private CarLight() {
        if (worker == null) {
            HandlerThread thread = new HandlerThread("gen5w-car-light");
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        // On this Android a binder without a name cannot be asked for its interface.
        watcher.attachInterface(null, "gen5w.car-light");
    }

    public static CarLight get() {
        if (instance == null) {
            instance = new CarLight();
        }
        return instance;
    }

    public static CarLight get(Context context) {
        CarLight inst = get();
        inst.attachContext(context);
        return inst;
    }

    public void attachContext(Context context) {
        if (context == null) {
            return;
        }
        if (appContext != null) {
            return;
        }
        final Context app = context.getApplicationContext();
        appContext = app;
        SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String prefOverride = normalizeLookChoice(prefs.getString(PREF_LOOK_OVERRIDE, ""));
        final boolean seededDay;
        if ("day".equals(prefOverride)) {
            seededDay = true;
        } else if ("night".equals(prefOverride)) {
            seededDay = false;
        } else {
            seededDay = prefs.getBoolean(PREF_LAST_DAY, false);
        }
        day = seededDay;
        worker.post(new Runnable() {
            @Override
            public void run() {
                debouncer.seedBeforeInit(seededDay);
            }
        });
        refresh();
    }

    public boolean isDay() {
        return day;
    }

    public void setListener(Listener value) {
        listener = value;
    }

    /** A page that is going away must not take the listener of the one that replaced it. */
    public void removeListener(Listener value) {
        if (listener == value) {
            listener = null;
        }
    }

    /** Persists a Launcher-side override ("auto" | "day" | "night") and refreshes immediately. */
    public void setLookOverride(Context context, String mode) {
        attachContext(context);
        String normalized = normalizeLookChoice(mode);
        if (normalized.isEmpty()) {
            normalized = "auto";
        }
        Context ctx = appContext != null ? appContext : (context != null ? context.getApplicationContext() : null);
        if (ctx != null) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(PREF_LOOK_OVERRIDE, normalized)
                    .apply();
        }
        refresh();
    }

    public String getLookOverride(Context context) {
        Context ctx = appContext != null ? appContext : (context != null ? context.getApplicationContext() : null);
        if (ctx == null) {
            return "auto";
        }
        String v = normalizeLookChoice(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(PREF_LOOK_OVERRIDE, "auto"));
        return v.isEmpty() ? "auto" : v;
    }

    /** Reads again on the worker thread, including owner settings overrides. */
    public void refresh() {
        worker.removeCallbacks(read);
        worker.post(read);
    }

    private void applyDecisionOnWorker(CarLightDebouncer.Decision d) {
        if (d.cancelPending) {
            worker.removeCallbacks(debounceConfirm);
        }
        if (d.applyNow) {
            worker.removeCallbacks(debounceConfirm);
            final boolean targetDay = d.newDay;
            ui.post(new Runnable() {
                @Override
                public void run() {
                    set(targetDay);
                }
            });
        } else if (d.scheduleDelayMs > 0L) {
            worker.removeCallbacks(debounceConfirm);
            worker.postDelayed(debounceConfirm, d.scheduleDelayMs);
        }
    }

    private void set(boolean now) {
        Context ctx = appContext;
        if (ctx != null) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(PREF_LAST_DAY, now)
                    .apply();
        }
        if (day == now) {
            return;
        }
        day = now;
        Log.i(TAG, now ? "day" : "night");
        if (listener != null) {
            listener.onCarLight(now);
        }
    }

    private Reading readNow() {
        String prefChoice = readPrefsChoice();
        if ("day".equals(prefChoice)) {
            return Reading.immediate(true);
        }
        if ("night".equals(prefChoice)) {
            return Reading.immediate(false);
        }
        String nemesisChoice = readNemesisSettingsChoice();
        if ("day".equals(nemesisChoice)) {
            return Reading.immediate(true);
        }
        if ("night".equals(nemesisChoice)) {
            return Reading.immediate(false);
        }
        try {
            if (service == null) {
                connect();
            }
            if (service == null) {
                return Reading.invalid();
            }
            Class<?> api = Class.forName("com.hkmc.setup.IVideoSetupService");
            int mode = ((Integer) api.getMethod("getDim").invoke(service)).intValue();
            if (mode == MODE_DAY || mode == MODE_NIGHT) {
                return Reading.immediate(mode == MODE_DAY);
            }
            boolean isDaySensor = ((Boolean) api.getMethod("getIlluminateStatus").invoke(service)).booleanValue();
            return Reading.auto(isDaySensor);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            Log.w(TAG, "read: " + e + " " + cause);
            if (cause instanceof RemoteException) {
                clearServiceOnWorker();
                scheduleReconnectOnWorker();
            }
            return Reading.invalid();
        } catch (Exception e) {
            Log.w(TAG, "read: " + e + " " + e.getCause());
            // One failed question is no reason to change what is on screen.
            return Reading.invalid();
        } catch (LinkageError e) {
            Log.w(TAG, "read: " + e);
            return Reading.invalid();
        }
    }

    private void connect() throws Exception {
        String name = (String) Class.forName("com.hkmc.Service").getField("VIDEOSETUP_SERVICE").get(null);
        IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("checkService", String.class).invoke(null, name);
        if (binder == null) {
            // Right after a restart the launcher can be earlier than the car's services.
            scheduleReconnectOnWorker();
            return;
        }
        Class<?> watcherApi = Class.forName("com.hkmc.setup.IVideoSetupListener");
        Object found = asInterface("com.hkmc.setup.IVideoSetupService$Stub", binder);
        try {
            binder.linkToDeath(deathRecipient, 0);
        } catch (RemoteException re) {
            Log.w(TAG, "linkToDeath failed: " + re);
            scheduleReconnectOnWorker();
            return;
        }
        try {
            Class.forName("com.hkmc.setup.IVideoSetupService").getMethod("addListener", watcherApi)
                    .invoke(found, asInterface("com.hkmc.setup.IVideoSetupListener$Stub", watcher));
        } catch (Exception ex) {
            try {
                binder.unlinkToDeath(deathRecipient, 0);
            } catch (Throwable ignored) {
            }
            throw ex;
        }
        serviceBinder = binder;
        service = found;
        looks = 0;
    }

    private void clearServiceOnWorker() {
        IBinder oldBinder = serviceBinder;
        serviceBinder = null;
        service = null;
        if (oldBinder != null) {
            try {
                oldBinder.unlinkToDeath(deathRecipient, 0);
            } catch (Throwable ignored) {
            }
        }
    }

    private void scheduleReconnectOnWorker() {
        if (looks++ < LOOKS) {
            worker.postDelayed(read, LOOK_AGAIN_MS);
        }
    }

    private static Object asInterface(String stub, IBinder binder) throws Exception {
        return Class.forName(stub).getMethod("asInterface", IBinder.class).invoke(null, binder);
    }

    private String readPrefsChoice() {
        Context ctx = appContext;
        if (ctx == null) {
            return "";
        }
        try {
            return normalizeLookChoice(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(PREF_LOOK_OVERRIDE, ""));
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String readNemesisSettingsChoice() {
        String found = "";
        try {
            BufferedReader in = new BufferedReader(new FileReader(SETTINGS));
            try {
                for (String line = in.readLine(); line != null; line = in.readLine()) {
                    if (line.startsWith("pagelook=")) {
                        found = normalizeLookChoice(line.substring("pagelook=".length()));
                    }
                }
            } finally {
                in.close();
            }
        } catch (IOException e) {
            // No setting made yet.
        }
        return found;
    }

    private static String normalizeLookChoice(String raw) {
        if (raw == null) {
            return "";
        }
        String low = raw.trim().toLowerCase(Locale.US);
        if ("day".equals(low) || "night".equals(low) || "auto".equals(low)) {
            return low;
        }
        return "";
    }
}
