package com.gen5w.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

import com.gen5w.launcher.ipc.DriverProfileNormalizer;
import com.gen5w.launcher.ipc.QuietFader;
import com.gen5w.launcher.ipc.TelemetryModel;

/** Front/rear position only. Read on demand and serialize changes across Home recreations. */
final class QuietModeController {
    interface Listener {
        void changed(String label, String notice);
    }

    // Some vendor managers require a Looper. Only initialize the worker on first use.
    private static final class Worker {
        static final Handler queue;
        private static Object manager;

        static {
            HandlerThread thread = new HandlerThread("gen5w-quiet-mode");
            thread.start();
            queue = new Handler(thread.getLooper());
        }

        static Object audio(Context app) {
            if (manager == null) {
                try {
                    manager = Class.forName("com.hkmc.media.MicomAudioManager")
                            .getConstructor(Context.class).newInstance(app);
                } catch (Exception | LinkageError unavailable) {
                    return null;
                }
            }
            return manager;
        }
    }

    private final Context app;
    private final TelemetryModel telemetry;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile int generation;
    private String profile = "";
    private boolean changing;

    QuietModeController(Context context, TelemetryModel telemetry, Listener listener) {
        this.app = context.getApplicationContext();
        this.telemetry = telemetry;
        this.listener = listener;
    }

    private String driver() {
        TelemetryModel.Snapshot snapshot = telemetry.getLatest();
        if (snapshot == null) return "";
        String key = snapshot.getRaw("profile.key");
        return snapshot.connected && DriverProfileNormalizer.isValidProfileKey(key) ? key : "";
    }

    void reset() {
        generation++;
        changing = false;
        profile = "";
        main.removeCallbacksAndMessages(null);
    }

    void profileChanged(boolean visible) {
        if (profile.equals(driver())) return;
        reset();
        profile = driver();
        if (visible) refresh();
    }

    void refresh() {
        request(false);
    }

    void toggle() {
        request(true);
    }

    private void request(final boolean write) {
        if (changing) {
            if (!write) listener.changed("\u2026", "");
            return;
        }
        final String key = driver();
        profile = key;
        final int ticket = ++generation;
        if (key.isEmpty()) {
            listener.changed("\u2014", write ? "Waiting for a driver profile" : "");
            return;
        }
        changing = write;
        listener.changed("\u2026", "");
        Worker.queue.post(new Runnable() {
            @Override
            public void run() {
                // Clear any stale interrupt flag left on the shared worker thread.
                Thread.interrupted();
                if (ticket != generation) return;
                Object manager = Worker.audio(app);
                if (!write) {
                    finish(ticket, key, QuietFader.status(manager), "");
                    return;
                }
                try {
                    final SharedPreferences prefs = app.getSharedPreferences("quiet_position", Context.MODE_PRIVATE);
                    QuietFader.Result result = QuietFader.tap(manager, new QuietFader.Session() {
                        @Override
                        public boolean current() {
                            return ticket == generation && key.equals(driver());
                        }

                        @Override
                        public int saved() {
                            return prefs.getInt(key, -1);
                        }

                        @Override
                        public boolean remember(int mark) {
                            if (!current()) return false;
                            SharedPreferences.Editor edit = prefs.edit();
                            return (mark < 0 ? edit.remove(key) : edit.putInt(key, mark)).commit();
                        }

                        @Override
                        public void sleep(int ms) throws InterruptedException {
                            Thread.sleep(ms);
                        }
                    });
                    String notice;
                    if ("Check".equals(result.label)) {
                        notice = (result.detail == null || result.detail.isEmpty())
                                ? "Check Sound \u2192 Position"
                                : "Check Sound \u2192 Position. " + result.detail;
                    } else {
                        notice = "Quiet Mode " + result.label;
                    }
                    finish(ticket, key, result.label, notice);
                } catch (RuntimeException e) {
                    finish(ticket, key, "Check", "Check Sound \u2192 Position");
                }
            }
        });
    }

    private void finish(final int ticket, final String key, final String state, final String notice) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (ticket != generation) return;
                changing = false;
                if (!key.equals(driver())) {
                    listener.changed("\u2014", "");
                    return;
                }
                listener.changed(state, notice);
            }
        });
    }
}
