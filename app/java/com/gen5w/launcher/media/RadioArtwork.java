package com.gen5w.launcher.media;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;
import com.gen5w.launcher.render.AssetResolver;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Map;

/** Main-thread station selection. All service calls and bitmap work run on a worker Looper. */
public final class RadioArtwork {
    public interface Output {
        void display(Bitmap image, String key, String origin);
    }

    private static final String TAG = "G5RadioArt";
    private static final int LIMIT = 2 * 1024 * 1024;
    private final Context context;
    private final Output output;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> logos = new LruCache<String, Bitmap>(1536) {
        @Override
        protected int sizeOf(String key, Bitmap image) {
            return (image.getByteCount() + 1023) / 1024;
        }
    };
    private HandlerThread thread;
    private Handler worker;
    private RadioFeed fm, sxm, active;
    private boolean fmUnavailable, sxmUnavailable;
    private volatile Session session;
    private boolean released;

    public RadioArtwork(Context context, Output output) {
        this.context = context.getApplicationContext();
        this.output = output;
    }

    private volatile String artStatus = "No channel received", lastStep = "No arrow pressed";
    private volatile String taps = "\u2014", playback = "\u2014";
    private int pressCount;

    // Capture on UI arrival, before queueing provider I/O. Never infer a press from tuning.
    void transport(String state) {
        playback = state;
    }

    public String diagnostics() {
        Session value = session;
        String permission;
        try {
            permission = context.checkCallingOrSelfPermission("com.hkmc.permission.ACCESS_RADIO") == 0
                    ? "granted" : "denied";
        } catch (RuntimeException e) {
            permission = "unknown";
        }
        return "Radio " + permission + "    CH " + (value != null && value.station.satellite ? value.station.number : "\u2014")
                + "    Keys    " + taps + "\nPresets    " + lastStep + "\nTransport    " + playback
                + "\nArtwork    " + artStatus
                + (value != null && value.station.satellite
                        ? "\nLogo    " + value.logo + "    Album    " + value.album
                                + "\nList    " + value.list + "    Listener    " + value.listener
                        : "");
    }

    public void stepSatellite(final boolean forward, final Runnable fallback) {
        taps = (++pressCount) + (forward ? " next" : " prev");
        lastStep = "Queued";
        final Session expected = session;
        final Handler w = worker;
        if (expected == null || !expected.station.satellite || w == null) {
            lastStep = "No channel";
            fallback.run();
            return;
        }
        w.post(new Runnable() {
            @Override
            public void run() {
                if (session != expected) {
                    lastStep = "Changed before query";
                    return;
                }
                String stage = "Read presets";
                lastStep = stage;
                try {
                    SatellitePresets bank = SatellitePresets.load(context);
                    int target = bank.adjacent(expected.station.number, forward);
                    if (session != expected) {
                        lastStep = "Changed during query";
                        return;
                    }
                    lastStep = bank.ordered().size() + " saved";
                    playback = "Preset";
                    if (target > 0 && active == sxm && sxm instanceof SatelliteControl) {
                        SatelliteControl tuner = (SatelliteControl) sxm;
                        stage = "Tune " + target;
                        lastStep = stage;
                        int result = tuner.tuneTo(target);
                        final String attempt = bank.ordered().size() + " saved \u2022 " + expected.station.number
                                + " \u2192 " + target + " \u2022 result " + result;
                        lastStep = attempt;
                        final SatelliteControl used = tuner;
                        w.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                if (lastStep != attempt || active != used) {
                                    return;
                                }
                                try {
                                    int actual = used.currentChannel();
                                    if (lastStep == attempt && actual > 0) {
                                        lastStep = attempt + " \u2022 tuner " + actual;
                                    }
                                } catch (LinkageError | RuntimeException ignored) {
                                }
                            }
                        }, 1300L);
                        return;
                    }
                    lastStep += target == 0 ? " \u2022 no next preset" : " \u2022 tuner not ready";
                } catch (RuntimeException | LinkageError e) {
                    lastStep = stage + " " + e.getClass().getSimpleName();
                }

                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (session == expected) {
                            fallback.run();
                        }
                    }
                });
            }
        });
    }

    public void stop() {
        if (session == null) {
            return;
        }
        session = null;
        Handler w = worker;
        if (w != null) {
            w.post(new Runnable() {
                @Override
                public void run() {
                    disconnect();
                }
            });
        }
    }

    public void release() {
        released = true;
        stop();
        if (thread != null) {
            thread.quitSafely();
        }
        logos.evictAll();
    }

    private void disconnect() {
        RadioFeed feed = active;
        active = null;
        if (feed != null) {
            try {
                feed.detach();
            } catch (Throwable e) {
                Log.w(TAG, "detach: " + e.getClass().getSimpleName());
            }
        }
    }

    // True when a new station or track invalidates the previous display.
    public boolean tune(boolean satellite, Map<String, Object> ex) {
        if (released) {
            return false;
        }
        Session old = session;
        Station station = Station.parse(satellite, ex, old == null ? null : old.station);
        if (station == null) {
            stop();
            return true;
        }
        boolean changed = old == null || !old.station.key.equals(station.key)
                || !old.station.song.equals(station.song);
        if (changed) {
            if (worker == null) {
                thread = new HandlerThread("gen5w-radio-art", android.os.Process.THREAD_PRIORITY_BACKGROUND);
                thread.start();
                worker = new Handler(thread.getLooper());
            }
            final Session next = new Session(station);
            session = next;
            if (satellite) {
                artStatus = "Waiting for channel art";
            }
            Bitmap cache = logos.get(station.key);
            if (cache != null) {
                next.publish(cache, Station.CACHE, "memory");
            }
            worker.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (session == next) {
                        next.start();
                    }
                }
            }, 180L);
        }
        Session activeSession = session;
        if (activeSession != null) {
            activeSession.extra(ex, Station.LOGO, "station_logo", "channel_logo", "station_logo_uri", "channel_logo_uri");
            if (satellite) {
                activeSession.extra(ex, Station.LOGO, "channel_image", "channel_art", "sxm_logo");
            }
            activeSession.extra(ex, Station.ALBUM, "artwork_raw_image", "artwork_uri", "album_art");
        }
        return changed;
    }

    private final class Session implements RadioFeed.Sink {
        final Station station;
        volatile String logo = "\u2014", album = "\u2014", list = "\u2014", listener = "\u2014";
        volatile int rank;
        volatile boolean reported;
        final int[] seen = new int[4];

        Session(Station value) {
            station = value;
        }

        void start() {
            disconnect();
            if (session != this) {
                return;
            }
            try {
                RadioFeed feed = station.satellite ? sxm : fm;
                boolean unavailable = station.satellite ? sxmUnavailable : fmUnavailable;
                if (feed == null && !unavailable) {
                    String type = station.satellite ? "SxmFeed" : "HdFeed";
                    try {
                        feed = (RadioFeed) Class.forName("com.gen5w.launcher.media." + type).newInstance();
                        feed.open(context);
                        if (station.satellite) {
                            sxm = feed;
                        } else {
                            fm = feed;
                        }
                    } catch (LinkageError le) {
                        if (station.satellite) {
                            sxmUnavailable = true;
                        } else {
                            fmUnavailable = true;
                        }
                        throw le;
                    }
                }
                if (feed != null) {
                    active = feed;
                    feed.listen(station, this);
                    feed.request();
                    if (!reported) {
                        status("requested");
                    }
                } else if (unavailable) {
                    status("OEM unavailable");
                }
            } catch (Throwable e) {
                status("OEM " + e.getClass().getSimpleName());
            }
            if (session != this) {
                return;
            }
            if (!station.satellite) {
                try {
                    File dir = new File("/data/data/hdradio/albumart");
                    File canonicalDir = dir.getCanonicalFile();
                    File[] files = dir.listFiles();
                    File newest = null;
                    if (files != null) {
                        for (File f : files) {
                            if (station.matchesFile(f.getName()) && f.isFile() && f.canRead()) {
                                File canonicalParent = f.getCanonicalFile().getParentFile();
                                if (canonicalParent != null && canonicalParent.equals(canonicalDir)
                                        && (newest == null || f.lastModified() > newest.lastModified())) {
                                    newest = f;
                                }
                            }
                        }
                    }
                    if (newest != null) {
                        image(Station.CACHE, null, newest.getPath(), "hd-cache");
                    }
                } catch (Exception ignored) {
                }
            }
            for (int i = 0; i < 3; i++) {
                File dir = new File("/storage/usb" + i + "/Gen5WLauncher/radio-logos");
                File f = new File(dir, station.key + ".png");
                try {
                    if (f.isFile() && f.canRead()) {
                        File canonicalParent = f.getCanonicalFile().getParentFile();
                        if (canonicalParent != null && canonicalParent.equals(dir.getCanonicalFile())) {
                            image(Station.CACHE, null, f.getPath(), "usb");
                            break;
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            Handler w = worker;
            if (w != null) {
                w.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (session != Session.this || rank == Station.LOGO) {
                            return;
                        }
                        try {
                            if (active != null) {
                                active.request();
                            }
                        } catch (Throwable e) {
                            status("retry " + e.getClass().getSimpleName());
                        }
                    }
                }, 1800L);
            }
        }

        @Override
        public void status(final String origin) {
            if (session != this) {
                return;
            }
            if (origin.startsWith("logo=")) {
                logo = origin.substring(5);
                return;
            }
            if (origin.startsWith("album=")) {
                album = origin.substring(6);
                return;
            }
            if (origin.startsWith("list=")) {
                list = origin.substring(5);
                return;
            }
            if (origin.startsWith("listener=")) {
                listener = origin.substring(9);
                return;
            }
            if (station.satellite && rank == 0 && (!reported || !origin.equals("SXM empty response"))) {
                artStatus = origin;
            }
            reported = true;
            Log.i(TAG, station.key + " " + origin);
            ui.post(new Runnable() {
                @Override
                public void run() {
                    if (session == Session.this && rank == 0) {
                        output.display(null, station.key, origin);
                    }
                }
            });
        }

        void extra(Map<String, Object> ex, int kind, String... keys) {
            for (String key : keys) {
                Object v = ex.get(key);
                if (station.satellite && v instanceof Bitmap) {
                    final Bitmap bm = (Bitmap) v;
                    if (!bm.isRecycled() && bm.getWidth() > 0 && bm.getHeight() > 0
                            && bm.getWidth() <= 640 && bm.getHeight() <= 640 && bm.getByteCount() <= LIMIT) {
                        publish(kind != Station.ALBUM ? square(bm) : bm, kind, "widget-" + key);
                    }
                } else if (v instanceof byte[]) {
                    byte[] data = (byte[]) v;
                    if (data.length > 0 && data.length <= LIMIT) {
                        image(kind, data, null, "widget-" + key);
                    }
                } else if (v instanceof String || v instanceof Uri) {
                    String s = v.toString();
                    if (s.startsWith("content://com.hkmc.") && s.length() <= 1024) {
                        image(kind, null, s, "widget-" + key);
                    }
                }
            }
        }

        @Override
        public void image(final int kind, final byte[] data, final String path, final String origin) {
            if (session != this || rank > kind) {
                return;
            }
            if (data != null && (data.length > LIMIT || data.length == 0)) {
                status(origin + " invalid size");
                return;
            }
            Handler w = worker;
            if (w == null) {
                return;
            }
            w.post(new Runnable() {
                @Override
                public void run() {
                    if (session != Session.this || rank > kind) {
                        return;
                    }
                    try {
                        byte[] bytes = data != null ? data : read(path);
                        if (bytes == null || bytes.length == 0) {
                            status(origin + " unreadable");
                            return;
                        }
                        int hash = Arrays.hashCode(bytes);
                        if (hash != 0 && seen[kind] == hash) {
                            return;
                        }
                        Bitmap bitmap = AssetResolver.decodeBitmapBounded(bytes, 320, 320);
                        if (bitmap == null) {
                            status(origin + " invalid image");
                            return;
                        }
                        seen[kind] = hash;
                        // Pad rectangular station marks for themes using cover mode.
                        if (kind != Station.ALBUM) {
                            bitmap = square(bitmap);
                        }
                        publish(bitmap, kind, origin);
                    } catch (Throwable e) {
                        status(origin + " " + e.getClass().getSimpleName());
                    }
                }
            });
        }

        void publish(final Bitmap bitmap, final int kind, final String origin) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    if (session != Session.this || kind < rank) {
                        return;
                    }
                    rank = kind;
                    if (station.satellite) {
                        artStatus = origin;
                    }
                    if (kind == Station.LOGO || "hd-cache".equals(origin)) {
                        logos.put(station.key, bitmap);
                    }
                    Log.i(TAG, station.key + " display " + origin);
                    output.display(bitmap, station.key, origin);
                }
            });
        }
    }

    private byte[] read(String path) throws IOException {
        if (path == null) {
            return null;
        }
        InputStream stream;
        if (path.startsWith("content://com.hkmc.")) {
            Uri uri = Uri.parse(path);
            String owner = uri.getAuthority();
            if (owner == null || !owner.matches("com[.]hkmc[.][a-zA-Z0-9_.]+")) {
                return null;
            }
            stream = context.getContentResolver().openInputStream(uri);
        } else {
            File f = new File(path);
            if (!f.isAbsolute() || !f.isFile() || f.length() <= 0 || f.length() > LIMIT) {
                return null;
            }
            stream = new FileInputStream(f);
        }
        if (stream == null) {
            return null;
        }
        try {
            ByteArrayOutputStream result = new ByteArrayOutputStream();
            byte[] block = new byte[8192];
            int n;
            while ((n = stream.read(block)) > 0) {
                if (result.size() + n > LIMIT) {
                    return null;
                }
                result.write(block, 0, n);
            }
            return result.toByteArray();
        } finally {
            stream.close();
        }
    }

    private static Bitmap square(Bitmap b) {
        int w = b.getWidth();
        int h = b.getHeight();
        int side = Math.max(w, h);
        if (w == h) {
            return b;
        }
        Bitmap out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        new Canvas(out).drawBitmap(b, (side - w) / 2f, (side - h) / 2f, null);
        return out;
    }
}
