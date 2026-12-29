package com.gen5w.launcher.ipc;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Locale;
import java.util.TreeSet;

/** Toggle the driver's mute only. Never touch AV, microphone, volume or a raw mute latch. */
public final class UserMute {
    private UserMute() {}

    public static boolean radio(String id) {
        return "sxm".equals(id) || "radio".equals(id);
    }

    public enum Glyph { SPEAKER, SILENT, PLAY, PAUSE }

    public static Glyph glyph(String id, boolean playing, String userMute) {
        if (!radio(id)) {
            return playing ? Glyph.PAUSE : Glyph.PLAY;
        }
        boolean muted = "1".equals(userMute) || (!"0".equals(userMute) && !playing);
        return muted ? Glyph.SILENT : Glyph.SPEAKER;
    }

    public static final String NO_API = "No user API ";

    public static final class Result {
        public final boolean ok;
        public final String text;

        Result(boolean ok, String text) {
            this.ok = ok;
            this.text = text;
        }
    }

    public static Boolean read(Class<?> api, Object target) throws Exception {
        Object value = api.getMethod("getUserMuteState").invoke(target);
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (Integer.valueOf(1).equals(value)) {
            return Boolean.TRUE;
        }
        if (Integer.valueOf(0).equals(value)) {
            return Boolean.FALSE;
        }
        return null;
    }

    private static Method writer(Class<?> api) {
        for (String name : new String[] { "setUserMuteState", "setUserMute" }) {
            for (Class<?> type : new Class<?>[] { boolean.class, int.class }) {
                try {
                    Method m = api.getMethod(name, type);
                    if (!Modifier.isStatic(m.getModifiers())) {
                        return m;
                    }
                } catch (NoSuchMethodException absent) {
                }
            }
        }
        for (String name : new String[] { "toggleUserMute", "toggleUserMuteState" }) {
            try {
                Method m = api.getMethod(name);
                if (!Modifier.isStatic(m.getModifiers())) {
                    return m;
                }
            } catch (NoSuchMethodException absent) {
            }
        }
        return null;
    }

    // Only report short method signatures when a firmware lacks the expected API.
    public static String describe(Class<?> api) {
        TreeSet<String> names = new TreeSet<String>();
        for (Method m : api.getMethods()) {
            String low = m.getName().toLowerCase(Locale.US);
            if (!low.equals("setvolume") && !low.equals("setstreamvolume") && !low.equals("setmute")
                    && !low.equals("setusermute") && !low.equals("setusermutestate")) {
                continue;
            }
            StringBuilder s = new StringBuilder(m.getName()).append('(');
            for (Class<?> type : m.getParameterTypes()) {
                s.append(type == int.class ? 'i' : type == boolean.class ? 'b' : '?');
            }
            names.add(s.append(')').toString());
        }
        StringBuilder out = new StringBuilder();
        for (String name : names) {
            out.append(name).append(' ');
        }
        return out.length() == 0 ? "\u2014" : out.toString().trim();
    }

    public static Result toggle(Class<?> api, Object target) {
        String step = "read";
        try {
            Method action = writer(api);
            if (action == null) {
                return new Result(false, NO_API + describe(api));
            }
            Boolean before;
            try {
                before = read(api, target);
            } catch (NoSuchMethodException missing) {
                return new Result(false, NO_API + "no getter");
            }
            if (before == null) {
                return new Result(false, "Mute state unknown");
            }
            if (Thread.currentThread().isInterrupted()) {
                return new Result(false, "Cancelled");
            }
            boolean desired = !before.booleanValue();
            step = action.getName();
            Class<?>[] args = action.getParameterTypes();
            if (args.length == 0) {
                action.invoke(target);
            } else if (args[0] == boolean.class) {
                action.invoke(target, Boolean.valueOf(desired));
            } else {
                action.invoke(target, Integer.valueOf(desired ? 1 : 0));
            }
            // Retry reads only. A slow acknowledgement must never trigger a second write.
            for (int delay : new int[] { 0, 60, 120, 220 }) {
                if (delay > 0) {
                    Thread.sleep(delay);
                }
                if (Boolean.valueOf(desired).equals(read(api, target))) {
                    return new Result(true, step + (desired ? " OFF \u2192 ON" : " ON \u2192 OFF"));
                }
            }
            return new Result(false, step + " unconfirmed");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(false, "Interrupted");
        } catch (Exception e) {
            Throwable cause = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            return new Result(false, step + " " + cause.getClass().getSimpleName());
        } catch (LinkageError e) {
            return new Result(false, "Mute interface unavailable");
        }
    }
}
