package com.gen5w.launcher.ipc;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** Only changes the factory front/rear sound position. No global volume, mute, source or EQ commands. */
public final class QuietFader {
    private static final int FADE = 5, BALANCE = 6, FRONT = 0, CENTER = 10;

    public interface Session {
        boolean current();
        int saved();
        boolean remember(int state);
        void sleep(int ms) throws InterruptedException;
    }

    public static final class Result {
        public final String label, detail;

        Result(String label, String detail) {
            this.label = label;
            this.detail = detail;
        }
    }

    private static Result failure(String message) {
        return new Result("Check", message);
    }

    private static int read(Object manager, Method get, int key) throws Exception {
        Object value = get.invoke(manager, key);
        if (!(value instanceof Integer) || ((Integer) value).intValue() < 0 || ((Integer) value).intValue() > 20) {
            throw new IllegalStateException("Invalid position");
        }
        return ((Integer) value).intValue();
    }

    /** Read only. Manual full-front is also the restore position on the next tap. */
    public static String status(Object manager) {
        if (manager == null) return "Check";
        try {
            Method get = manager.getClass().getMethod("getSoundSetting", int.class);
            return read(manager, get, FADE) == FRONT ? "ON" : "OFF";
        } catch (Exception | LinkageError e) {
            return "Check";
        }
    }

    // The high part is the previous position, the low part the last confirmed step.
    private static int mark(int previous, int progress) {
        return previous * 32 + progress;
    }

    public static Result tap(Object manager, Session s) {
        if (manager == null) return failure("Audio manager unavailable");
        if (s == null) return failure("Session unavailable");
        try {
            Method get = manager.getClass().getMethod("getSoundSetting", int.class);
            Method set = manager.getClass().getMethod("setFadeBalance", int.class, int.class);
            if (!s.current()) return failure("Profile unavailable");
            int start = read(manager, get, FADE), balance = read(manager, get, BALANCE);
            int stored = s.saved(), original = stored / 32;
            boolean saved = stored >= 0 && original > 0 && original <= 20 && stored % 32 <= 20;
            boolean restoring = start == FRONT || (saved && stored % 32 == start && original != start);
            // A full-front position set by hand has no known previous value.
            if (!restoring) original = start;
            else if (!saved) original = CENTER;
            int target = restoring ? original : FRONT;
            if (!s.current() || !s.remember(mark(original, start))) return failure("Could not save position");
            int position = start;
            while (position != target) {
                if (!s.current()) return failure("Interrupted");
                if (read(manager, get, FADE) != position || read(manager, get, BALANCE) != balance) {
                    return failure("Position changed externally");
                }
                int next = position + Integer.signum(target - position);
                if (!s.current()) return failure("Profile changed");
                Object rc = set.invoke(manager, next, balance);
                int actual = position;
                // Allow a slow amp to acknowledge each step, without issuing duplicate writes.
                for (int poll = 0; poll < 5 && actual == position; poll++) {
                    s.sleep(65);
                    if (!s.current()) return failure("Interrupted");
                    actual = read(manager, get, FADE);
                    if (read(manager, get, BALANCE) != balance) return failure("Balance changed externally");
                }
                if (actual != next) return failure("Fader " + position + " to " + next + " read " + actual + " rc=" + rc);
                position = actual;
                if (!s.remember(mark(original, position))) return failure("Position storage unavailable");
            }
            s.sleep(140);
            if (!s.current() || read(manager, get, FADE) != target || read(manager, get, BALANCE) != balance) {
                return failure("Position not confirmed");
            }
            if (restoring && !s.remember(-1)) return failure("Could not clear saved position");
            return new Result(restoring ? "OFF" : "ON", "Fader " + start + " to " + target + " \u2022 Balance " + balance);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failure("Interrupted");
        } catch (Exception | LinkageError e) {
            Throwable reason = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            return failure(reason.getClass().getSimpleName());
        }
    }
}
