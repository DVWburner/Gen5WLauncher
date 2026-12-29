package com.gen5w.launcher.ipc;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Locale;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Radio-only volume fallback. Never write on polling, expiry or source changes. */
public final class RadioLevel {
    public interface Guard {
        boolean active();
    }

    private static final class Saved {
        final String source;
        final int stream;
        final int level;
        final String name;

        Saved(String s, int st, int v, String n) {
            this.source = s;
            this.stream = st;
            this.level = v;
            this.name = n;
        }
    }

    private final AtomicReference<Saved> saved = new AtomicReference<Saved>(null);
    private final AtomicBoolean tapping = new AtomicBoolean(false);

    public boolean held(String source) {
        Saved s = saved.get();
        return s != null && s.source.equals(source);
    }

    public void forget() {
        saved.set(null);
    }

    private static int integer(Object v) {
        return v instanceof Integer ? ((Integer) v).intValue() : -1;
    }

    private static int stream(Object mgr) throws Exception {
        return integer(mgr.getClass().getMethod("getCurrentStreamType").invoke(mgr));
    }

    private static int volume(Object mgr, int st) throws Exception {
        return integer(mgr.getClass().getMethod("getVolume", int.class).invoke(mgr, Integer.valueOf(st)));
    }

    /**
     * Lock-free observer called from the 10Hz telemetry loop.
     * Returns immediately when no level is held or while tap() is running readback sleeps.
     */
    public void observe(Object mgr) {
        Saved s = saved.get();
        if (s == null || mgr == null || tapping.get()) {
            return;
        }
        try {
            if (stream(mgr) == s.stream && volume(mgr, s.stream) > 0 && !tapping.get()) {
                saved.compareAndSet(s, null);
            }
        } catch (Exception | LinkageError ignored) {
        }
    }

    static String signature(Class<?> c) {
        TreeSet<String> a = new TreeSet<String>();
        for (Method m : c.getMethods()) {
            String n = m.getName();
            if (!n.equals("setVolume") && !n.equals("setStreamVolume") && !n.equals("setMute")
                    && !n.equals("setUserMute") && !n.equals("setUserMuteState")) {
                continue;
            }
            StringBuilder args = new StringBuilder();
            for (Class<?> p : m.getParameterTypes()) {
                args.append(p == int.class ? 'i' : (p == boolean.class ? 'b' : '?'));
            }
            a.add(n + "(" + args.toString() + ")");
        }
        return a.isEmpty() ? "no setters" : a.toString();
    }

    private static String norm(String v) {
        return v.toUpperCase(Locale.US).replaceAll("[^A-Z0-9]", "");
    }

    private static boolean matches(String source, String name, String group) {
        String n = norm(name);
        if (n.matches("RADIO|TUNER|AVRADIO")) {
            return true;
        }
        if ("radio".equals(source)
                && n.matches("FM|AM|FMAM|AMFM|FMHD|HDRADIO|FMRADIO|AMRADIO|RADIOFM|RADIOAM")) {
            return true;
        }
        if ("sxm".equals(source)
                && n.matches("SXM|SIRIUSXM|SIRIUS|XM|SXMRADIO|SIRIUSXMRADIO|SATELLITERADIO")) {
            return true;
        }
        return n.matches("AV|MEDIA|MUSIC") && norm(group).matches("VOLUMEGROUP(AV|MEDIA|RADIO|MUSIC)");
    }

    private static Method writer(Class<?> c) {
        for (Class<?>[] p : new Class<?>[][] { { int.class, int.class }, { int.class, int.class, int.class } }) {
            try {
                Method w = c.getMethod("setVolume", p);
                if (!Modifier.isStatic(w.getModifiers()) && (w.getReturnType() == void.class
                        || w.getReturnType() == boolean.class || w.getReturnType() == int.class)) {
                    return w;
                }
            } catch (NoSuchMethodException absent) {
            }
        }
        return null;
    }

    private static UserMute.Result fail(String msg) {
        return new UserMute.Result(false, msg);
    }

    public UserMute.Result tap(Object mgr, String source, Guard guard) {
        if (!tapping.compareAndSet(false, true)) {
            return fail("Busy");
        }
        String info = source;
        String step = "stream";
        try {
            if (!UserMute.radio(source) || mgr == null || guard == null || !guard.active()) {
                return fail("Source changed");
            }
            Class<?> api = mgr.getClass();
            int st = stream(mgr);
            info += " S" + st;
            if (st < 0) {
                return fail(info + " unavailable");
            }
            step = "volume";
            int before = volume(mgr, st);
            info += " V" + before;
            if (before < 0 || before > 45) {
                return fail(info + " out of range");
            }
            step = "stream name";
            Object param = api.getMethod("getStreamTypeParameter", int.class).invoke(mgr, Integer.valueOf(st));
            if (param == null) {
                return fail(info + " no stream info");
            }
            String name = String.valueOf(param.getClass().getField("mName").get(param));
            String group = "";
            try {
                int g = param.getClass().getField("mVolumeGroup").getInt(param);
                if (g >= 0) {
                    group = String.valueOf(api.getMethod("getUserVolumeGroupName", int.class, int.class)
                            .invoke(mgr, Integer.valueOf(g), Integer.valueOf(0)));
                }
            } catch (Exception | LinkageError ignored) {
            }
            info += " " + name + " " + group.replace("VOLUMEGROUP_", "");
            if (!matches(source, name, group)) {
                return fail(info + " \u2022 skipped");
            }
            Method set = writer(api);
            if (set == null) {
                return fail(info + " \u2022 no setVolume");
            }
            step = "user mute";
            if (!Boolean.FALSE.equals(UserMute.read(api, mgr))) {
                return fail(info + " \u2022 check wheel mute");
            }
            Saved old = saved.get();
            if (before == 0 && (old == null || !source.equals(old.source) || old.stream != st
                    || !name.equals(old.name))) {
                return fail(info + " \u2022 no saved level");
            }
            int target = before == 0 ? old.level : 0;
            step = "recheck";
            if (stream(mgr) != st || volume(mgr, st) != before || !Boolean.FALSE.equals(UserMute.read(api, mgr))
                    || saved.get() != old || Thread.currentThread().isInterrupted() || !guard.active()) {
                return fail(info + " \u2022 changed");
            }
            step = "setVolume/" + set.getParameterTypes().length;
            if (before > 0) {
                saved.set(null);
            }
            Object rc = set.getParameterTypes().length == 2
                    ? set.invoke(mgr, Integer.valueOf(st), Integer.valueOf(target))
                    : set.invoke(mgr, Integer.valueOf(st), Integer.valueOf(target), Integer.valueOf(0));
            info += " \u2192 " + target + " " + step + (rc == null ? "" : " rc=" + rc);
            step = "readback";
            int after = -1;
            for (int delay : new int[] { 50, 120, 220, 300 }) {
                Thread.sleep(delay);
                if (!guard.active() || stream(mgr) != st) {
                    return fail(info + " \u2022 changed");
                }
                after = volume(mgr, st);
                if (after == target) {
                    if (target == 0) {
                        saved.set(new Saved(source, st, before, name));
                        if (!guard.active()) {
                            saved.set(null);
                            return fail(info + " \u2022 changed");
                        }
                    } else {
                        saved.set(null);
                    }
                    return new UserMute.Result(true, info + " OK");
                }
                if (after >= 0 && after != before) {
                    saved.set(null);
                    break;
                }
            }
            return fail(info + " read " + after);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return fail(info + " interrupted");
        } catch (Exception | LinkageError e) {
            Throwable t = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            return fail(info + " " + step + " " + t.getClass().getSimpleName());
        } finally {
            tapping.set(false);
        }
    }
}
