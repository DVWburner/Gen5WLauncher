package com.gen5w.launcher.ipc;

import android.content.Context;
import android.os.SystemClock;
import java.lang.reflect.InvocationTargetException;

/** Optional public manager on builds with no user-mute setter in the service interface. */
public final class RadioAudio {
    private static final long READ_ERROR_BACKOFF_MS = 30000L;
    private static volatile Object manager;
    private static boolean tried;
    private static volatile boolean readDisabled;
    private static volatile long nextReadRetryMs;

    private RadioAudio() {}

    public static synchronized void prepare(Context context) {
        if (tried || context == null) {
            return;
        }
        tried = true;
        try {
            manager = Class.forName("com.hkmc.media.MicomAudioManager")
                    .getConstructor(Context.class).newInstance(context.getApplicationContext());
        } catch (Exception ignored) {
        } catch (LinkageError ignored) {
        }
    }

    public static Boolean read() {
        if (readDisabled) {
            return null;
        }
        Object m = manager;
        if (m == null) {
            return null;
        }
        long retryAt = nextReadRetryMs;
        if (retryAt > 0L && SystemClock.elapsedRealtime() < retryAt) {
            return null;
        }
        try {
            Boolean v = UserMute.read(m.getClass(), m);
            nextReadRetryMs = 0L;
            return v;
        } catch (NoSuchMethodException unsupported) {
            readDisabled = true;
            return null;
        } catch (SecurityException denied) {
            readDisabled = true;
            return null;
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof SecurityException || cause instanceof NoSuchMethodException) {
                readDisabled = true;
            } else {
                nextReadRetryMs = SystemClock.elapsedRealtime() + READ_ERROR_BACKOFF_MS;
            }
            return null;
        } catch (LinkageError unsupported) {
            readDisabled = true;
            return null;
        } catch (Exception ignored) {
            nextReadRetryMs = SystemClock.elapsedRealtime() + READ_ERROR_BACKOFF_MS;
            return null;
        }
    }

    private static final RadioLevel level = new RadioLevel();

    public static void forget() {
        level.forget();
    }

    public static boolean held(String source) {
        return level.held(source);
    }

    public static void observe() {
        level.observe(manager);
    }

    public static UserMute.Result toggle(String source, RadioLevel.Guard guard) {
        Object m = manager;
        if (m == null) {
            return new UserMute.Result(false, "Manager unavailable");
        }
        UserMute.Result nativeResult = UserMute.toggle(m.getClass(), m);
        if (nativeResult.ok || !nativeResult.text.startsWith(UserMute.NO_API)) {
            return nativeResult;
        }
        UserMute.Result r = level.tap(m, source, guard);
        if (r.ok) {
            return r;
        }
        try {
            return new UserMute.Result(false, r.text + "\nMgr " + RadioLevel.signature(m.getClass()));
        } catch (Exception | LinkageError ignored) {
            return r;
        }
    }
}
