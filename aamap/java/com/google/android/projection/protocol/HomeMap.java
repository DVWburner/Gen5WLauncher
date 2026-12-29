// SPDX-License-Identifier: Apache-2.0
package com.google.android.projection.protocol;

import android.content.Context;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.os.SystemProperties;
import android.util.Log;
import android.view.Surface;
import com.google.android.projection.proto.Protos;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.lang.reflect.Field;

/**
 * The phone's navigation map, on a second Android Auto display. It lives in the car's Android Auto
 * app and draws into a surface that Gen5W Launcher lends it while its map card is on screen.
 *
 * Nothing here may disturb the normal Android Auto session: every failure leaves the second display
 * out, and the main display's code path is only listened to.
 *
 * Hardened by Gen5W Launcher contributors for the optional companion NEMESIS package (gen5w.aamap):
 *   - Dual libaamap.so lookup (/data/nemesis/apps/gen5w.aamap/files/libaamap.so first, then
 *     /data/data/com.gen5w.launcher/files/libaamap.so and legacy launcher path fallback) with
 *     silent disable on missing library or UnsatisfiedLinkError.
 *   - Dual NEMESIS settings lookup (/data/nemesis/settings/gen5w.aamap + gen5w.launcher),
 *     supporting both aamap_enabled/aamap_hd and legacy aamap/aasharp keys.
 *   - Defensive reflection guard around obfuscated mUtils.cB() so NoSuchMethodException on other
 *     firmwares returns false cleanly instead of aborting refit().
 */
public final class HomeMap extends VideoSink {
    private static final String TAG = "Gen5WHomeMap";
    private static final String SERVICE = "gen5w.aamap";
    private static final String[] LIBRARIES = {
        "/data/nemesis/apps/gen5w.aamap/files/libaamap.so",
        "/data/data/com.gen5w.launcher/files/libaamap.so",
        "/data/nemesis/apps/gen5w.launcher/files/libaamap.so"
    };
    private static String SETTINGS = "/data/nemesis/settings/gen5w.aamap";
    private static String SETTINGS_FALLBACK = "/data/nemesis/settings/gen5w.launcher";
    private static final String CLIENT = "com.gen5w.launcher";

    // Same numbers as native/rewrite.h. The car's own services end at 21.
    private static final int VIDEO_SERVICE = 22;
    private static final int INPUT_SERVICE = 23;
    private static final int ADD = 1;
    private static final int DROP_VIDEO = 2;
    private static final int DROP_INPUT = 4;

    // The two smallest sizes Android Auto has. In 1280x720 a card 720 high or 1206 wide gets one
    // pixel of the phone's picture for each of its own; in 800x480 the same map is enlarged 1.5
    // times. The phone keeps the margin empty, half on each side, which leaves the shape of the
    // theme's map card. The launcher notes the size of the card it shows; the phone learns the
    // shape when it connects.
    private static int width = 800;
    private static int height = 480;
    private static String CARD = "/data/data/com.gen5w.launcher/files/home-map-card";
    /** The same, told directly by the launcher; gone after a restart of the car, unlike the file. */
    private static final String CARD_NOW = "sys.gen5w.aamap.card";
    private static final int CARD_W = 800;
    private static final int CARD_H = 720;
    /** At least this much of each side carries the map, whatever the card says. */
    private static final int LEAST = 200;
    private static int marginW;
    private static int marginH;
    /** The numbers below are for 800x480; the sharp picture has this many times more of everything. */
    private static final float SHARP = 1.5f;
    private static final int DENSITY = 120;
    /** Fewer dp across: Google then has no room for the turn box beside the car. */
    private static final int DENSITY_LARGE = 160;

    // The part Google keeps the car and its boxes in. In a part this narrow the turn box goes above
    // the car instead of beside it, and the space at the top and bottom keeps both out of the edges
    // that themes fade. A wide card gets the same column in its middle, with map on both sides. It is
    // low, so nearly all of its height is needed.
    private static final int KEEP_WIDTH = 334;
    private static final int KEEP_END = 64;
    private static final int KEEP_END_LOW = 8;
    private static final int LOW = 400;
    private static final int THEME_AUTOMATIC = 0;
    private static final int THEME_DARK = 2;

    private static final int FOCUS_PROJECTED = 1;
    private static final int FOCUS_NATIVE = 2;
    /** Asked for sooner, the phone can leave the main screen on "Android Auto is starting". */
    private static final long AFTER_MAIN_MS = 1500L;

    // The phone starts the second display only after its main screen has streamed once. The car can
    // ask for that stream while Home stays in front: without a surface, the car's own library confirms
    // each picture and throws it away. So nothing is shown or decoded, and the car's app still counts
    // Android Auto as closed.
    private static final int AUTO_OFF = 0;
    /** Waits for the connection to settle and for Home to show the map card. */
    private static final int AUTO_DUE = 1;
    /** The main screen streams unseen. */
    private static final int AUTO_UNSEEN = 2;
    /** The main screen is let go again, the map comes next. */
    private static final int AUTO_NEXT = 3;
    /** The map is asked for, no picture of it yet. */
    private static final int AUTO_ASKED = 4;
    private static final long SETTLE_MS = 4000L;
    private static final long UNSEEN_MS = 3000L;
    private static final long UNSEEN_WITHIN_MS = 10000L;
    private static final long NEXT_MS = 500L;
    /** The car does not open Android Auto before the driver has confirmed its start screen. */
    private static final String CONFIRMED = "sys.boot.confirm_screen";
    private static final long CONFIRM_LOOK_MS = 2000L;
    private static final int CONFIRM_LOOKS = 60;

    /**
     * Sessions started in a row that did not last. Kept outside the app, so that a crash counts too,
     * and gone after a restart of the car.
     */
    private static final String SHORT_SESSIONS = "sys.gen5w.aamap.short";
    private static final int MAX_SHORT_SESSIONS = 3;
    private static final long LASTING_MS = 30000L;

    private static final int CALL_ATTACH = 1;
    private static final int CALL_DETACH = 2;
    private static final int CALL_PICTURE = 3;
    private static final int CALL_REFIT = 4;
    private static final int CALL_STATE = 1;

    private static final int OFF = 0;
    private static final int WAITING_FOR_PHONE = 1;
    private static final int WAITING_FOR_MAIN = 2;
    private static final int ASKED = 3;
    private static final int STREAMING = 4;
    private static final int STARTING = 5;

    /** Set when the phone sent no sharp picture. The next connection asks for the small one. */
    private static final String NOT_SHARP = "sys.gen5w.aamap.plain";
    private static final long SHARP_WITHIN_MS = 10000L;

    // The phone learns the shape of the card only when it connects. When the owner changes to a theme
    // whose card has another shape, the connection is ended and started again, the way the car does it
    // around an emergency call: goodbye to the phone, and its own message for connecting again later.
    /** The theme this was last done for. Not twice in a row for one theme, so it cannot go round. */
    private static final String REFITTED = "sys.gen5w.aamap.refit";
    private static final long REFIT_AFTER_MS = 5000L;
    private static final long REFIT_LOOK_MS = 5000L;
    private static final int USER_SELECTION = 1;
    private static final int WIRELESS = 2;
    private static final int MSG_WIFI_RECONNECT = 7;
    private static final long CONNECT_AFTER_MS = 3000L;
    private static final long CONNECT_LOOK_MS = 2000L;
    private static final int CONNECT_LOOKS = 30;

    private static final Object LOCK = new Object();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static boolean published;
    private static boolean libraryLoaded;
    private static Context context;
    private static HomeMap session;
    /** Colors of the map, for the launcher: by day and night, always dark, or Google's own by day. */
    private static final int LOOK_FOLLOW = 0;
    private static final int LOOK_DARK = 1;
    private static final int LOOK_PLAIN_DAY = 2;
    private static int colors;
    /** What the car last told the phone: 0 nothing yet, 1 day, 2 night. */
    private static int light;
    private static String problem;
    private static IBinder owner;
    private static Surface surface;
    private static int told = -1;
    private static Object car;
    private static String refit;

    private InputSource input;
    private boolean opened;
    private boolean mainShown;
    private boolean running;
    private boolean streaming;
    /** The launcher has seen a picture of this session's size. */
    private boolean seen;
    private VideoSink screen;
    private int auto = AUTO_OFF;
    private boolean settled;
    /** Whether the car itself shows full-screen Android Auto. */
    private boolean carShowsMain;
    private int confirmLooks;

    private HomeMap(GalReceiver receiver, Listener listener) {
        super(receiver, listener);
        listener.sink = this;
    }

    private static native int announce(int mode);

    private static native void look(int theme, int ownTurns, int marginX, int marginY, int side, int top, int bottom);

    // --- Called by the car's GalReceiver -------------------------------------------------------

    /** Just before the car starts talking to the phone. */
    public static void start(GalReceiver receiver, long nativeReceiver) {
        synchronized (LOCK) {
            session = null;
            problem = null;
            if (!enabled()) {
                Log.i(TAG, "switched off in NEMESIS Manager");
                tell();
                return;
            }
            if (!loadLibrary()) {
                problem = "native hook library unavailable";
                tell();
                return;
            }
            try {
                if (context == null) context = receiver.getContext();
                car = null;
                try {
                    car = field(receiver, "mService");
                } catch (Exception e) {
                    Log.w(TAG, "no reconnecting: " + e);
                }
                publish();
                int error = announce(0);
                if (error != 0) throw new IllegalStateException("hook " + error);
                open(receiver, nativeReceiver);
            } catch (Throwable t) {
                problem = String.valueOf(t.getMessage());
                Log.e(TAG, "second display left out", t);
            }
            tell();
        }
    }

    /**
     * Loads libaamap.so from the companion add-on package first, falling back to the launcher's
     * files directory. Fails silently without crashing HKMC_GPM if missing or unlinkable.
     */
    private static boolean loadLibrary() {
        if (libraryLoaded) return true;
        for (int i = 0; i < LIBRARIES.length; i++) {
            String path = LIBRARIES[i];
            try {
                File f = new File(path);
                if (!f.isFile()) continue;
                System.load(path);
                libraryLoaded = true;
                Log.i(TAG, "loaded " + path);
                return true;
            } catch (UnsatisfiedLinkError e) {
                Log.w(TAG, "cannot link " + path + ": " + e.getMessage());
            } catch (SecurityException e) {
                Log.w(TAG, "cannot read " + path + ": " + e.getMessage());
            } catch (Throwable t) {
                Log.w(TAG, "load failed for " + path + ": " + t.getMessage());
            }
        }
        Log.w(TAG, "libaamap.so not found or failed to link; second display disabled");
        return false;
    }

    /** Read at every connection. On unless switched off in either gen5w.aamap or gen5w.launcher settings. */
    static boolean enabled() {
        return !isDisabled("aamap_enabled", "aamap");
    }

    /** Single-file check kept for backwards compatibility and unit tests. */
    static boolean enabled(String path) {
        return !"0".equals(readKey(path, "aamap_enabled")) && !"0".equals(readKey(path, "aamap"));
    }

    private static boolean isDisabled(String primaryKey, String legacyKey) {
        String primaryVal = readKey(SETTINGS, primaryKey);
        if (primaryVal != null) {
            if ("0".equals(primaryVal)) return true;
            if ("0".equals(readKey(SETTINGS, legacyKey))) return true;
            return "0".equals(readKey(SETTINGS_FALLBACK, legacyKey));
        }
        return "0".equals(readKey(SETTINGS, legacyKey))
                || "0".equals(readKey(SETTINGS_FALLBACK, primaryKey))
                || "0".equals(readKey(SETTINGS_FALLBACK, legacyKey));
    }

    private static String setting(String key) {
        String v = readKey(SETTINGS, key);
        if (v != null) return v;
        return readKey(SETTINGS_FALLBACK, key);
    }

    private static String readKey(String path, String key) {
        if (path == null || key == null) return null;
        File file = new File(path);
        if (!file.isFile()) return null;
        try {
            BufferedReader in = new BufferedReader(new FileReader(file));
            try {
                for (String line; (line = in.readLine()) != null; ) {
                    if (line.length() == 0 || line.charAt(0) == '#') continue;
                    int eq = line.indexOf('=');
                    if (eq <= 0) continue;
                    if (key.equals(line.substring(0, eq).trim())) {
                        return line.substring(eq + 1).trim();
                    }
                }
            } finally {
                in.close();
            }
        } catch (IOException e) {
            Log.w(TAG, "settings " + path + ": " + e);
        }
        return null;
    }

    /** Leaves out what the card would cut off, evenly on both sides and in whole pairs of pixels. */
    private static void shape() {
        int w = CARD_W;
        int h = CARD_H;
        String now = SystemProperties.get(CARD_NOW, "");
        try {
            BufferedReader in = new BufferedReader(now.isEmpty() ? new FileReader(CARD) : new java.io.StringReader(now));
            try {
                String line = in.readLine();
                String[] size = line == null ? new String[0] : line.split("x");
                if (size.length == 2) {
                    int cardW = Integer.parseInt(size[0]);
                    int cardH = Integer.parseInt(size[1]);
                    if (cardW > 0 && cardH > 0 && cardW <= 4096 && cardH <= 4096) {
                        w = cardW;
                        h = cardH;
                    }
                }
            } finally {
                in.close();
            }
        } catch (IOException e) {
            Log.i(TAG, "no card size yet");
        } catch (NumberFormatException e) {
            Log.w(TAG, "card size: " + e);
        }
        int mapW = Math.max(LEAST, Math.min(width, even(height * w / (float) h)));
        int mapH = Math.max(LEAST, Math.min(height, even(width * h / (float) w)));
        marginW = width - mapW;
        marginH = height - mapH;
        Log.i(TAG, "map " + mapW + "x" + mapH + " for a card of " + w + "x" + h);
    }

    private static int even(float v) {
        return (int) Math.ceil(v / 2f) * 2;
    }

    private static void open(GalReceiver receiver, long nativeReceiver) throws Exception {
        int attempts = SystemProperties.getInt(SHORT_SESSIONS, 0);
        if (attempts >= MAX_SHORT_SESSIONS) {
            throw new IllegalStateException("off until the car restarts, Android Auto kept dropping");
        }
        SystemProperties.set(SHORT_SESSIONS, String.valueOf(attempts + 1));
        final HomeMap map = new HomeMap(receiver, new Listener());
        if (!map.init(VIDEO_SERVICE, nativeReceiver)) throw new IllegalStateException("video sink");
        String lookSetting = setting("aalook");
        colors = "dark".equals(lookSetting) ? LOOK_DARK : "plain".equals(lookSetting) ? LOOK_PLAIN_DAY : LOOK_FOLLOW;
        String place = setting("aaplace");
        boolean large = "large".equals(place);
        boolean noTurns = "none".equals(place);
        boolean above = !large && !noTurns && !"side".equals(place);
        // Not again after a connection that did not last or brought no picture.
        boolean sharp = !isDisabled("aamap_hd", "aasharp") && attempts < 2
                && !"1".equals(SystemProperties.get(NOT_SHARP, ""));
        width = sharp ? 1280 : 800;
        height = sharp ? 720 : 480;
        float by = sharp ? SHARP : 1f;
        int density = Math.round((large ? DENSITY_LARGE : DENSITY) * by);
        shape();
        int side = above ? Math.max(0, (width - marginW - Math.round(KEEP_WIDTH * by)) / 2) : 0;
        int end = !above ? 0 : Math.round((height - marginH < LOW * by ? KEEP_END_LOW : KEEP_END) * by);
        look(colors == LOOK_DARK ? THEME_DARK : THEME_AUTOMATIC, noTurns ? 1 : 0, marginW / 2, marginH / 2, side, end, end);
        int size = (sharp ? Protos.VideoCodecResolutionType.VIDEO_1280x720
                : Protos.VideoCodecResolutionType.VIDEO_800x480).getNumber();
        int rate = "60".equals(setting("aarate")) ? 60 : 30;
        if (SystemProperties.getInt("ro.protocol.version", 14) >= 15) {
            map.nativeAddSupportedConfiguration(size, rate, marginW, marginH, density, density, 0, 750, 10000);
        } else {
            map.nativeAddSupportedConfiguration(size, rate, marginW, marginH, density, density, 0, 10000);
        }
        map.nativeSetCodecType(Protos.MediaCodecType.MEDIA_CODEC_VIDEO_H264_BP.getNumber());
        map.screen = receiver.mDisplay;
        // Not right after a connection that did not last: this could have been the reason.
        if (attempts == 0 && !"0".equals(setting("aaauto"))) map.auto = AUTO_DUE;
        watchMain(receiver.mDisplay, map);
        if (!map.register()) throw new IllegalStateException("video service taken");
        // The phone ends the session over a display that has no input service.
        InputSource source = new InputSource(receiver, null);
        if (!source.init(INPUT_SERVICE, nativeReceiver)) {
            announce(DROP_VIDEO);
            throw new IllegalStateException("input service taken");
        }
        map.input = source;
        int error = announce(ADD);
        if (error != 0) throw new IllegalStateException("hook " + error);
        session = map;
        main.postDelayed(map.lasted, LASTING_MS);
        Log.i(TAG, "second display offered");
    }

    private final Runnable lasted = new Runnable() {
        @Override
        public void run() {
            synchronized (LOCK) {
                if (session == HomeMap.this) SystemProperties.set(SHORT_SESSIONS, "0");
            }
        }
    };

    /** Just before the car tells the phone that it is day or night. */
    public static void night(final boolean value) {
        main.post(new Runnable() {
            @Override
            public void run() {
                synchronized (LOCK) {
                    int next = value ? 2 : 1;
                    if (light == next) return;
                    light = next;
                    told = -1;
                    tell();
                }
            }
        });
    }

    /** While the car ends the session: the connection is already down, the services still exist. */
    public static void stop() {
        synchronized (LOCK) {
            HomeMap map = session;
            session = null;
            if (map == null) return;
            try {
                map.running = false;
                map.auto = AUTO_OFF;
                if (map.input != null) map.input.shutdown();
                map.shutdown();
            } catch (Throwable t) {
                Log.e(TAG, "stop", t);
            }
            tell();
        }
    }

    // --- Second display ------------------------------------------------------------------------

    /** The stock version looks the size up in a list that this display does not fill. */
    @Override
    public void sourceVideoConfigCallback(int index) {
        main.post(new Runnable() {
            @Override
            public void run() {
                synchronized (LOCK) {
                    if (session != HomeMap.this || !running) return;
                    streaming = true;
                    tell();
                }
            }
        });
    }

    /** Asks the phone for the map while there is somewhere to draw it. Holds LOCK. */
    private static void update() {
        HomeMap map = session;
        if (map != null) {
            map.startUnseen();
            boolean want = surface != null && map.opened && map.mainShown && map.auto != AUTO_NEXT;
            if (want && !map.running) {
                map.running = true;
                map.streaming = false;
                map.setVideoFocus(FOCUS_PROJECTED, -1, true);
                map.setSurface(surface, width, height);
                if (!map.seen && (width > 800 || map.auto == AUTO_ASKED)) main.postDelayed(map.noPicture, SHARP_WITHIN_MS);
            } else if (!want && map.running) {
                map.halt();
            }
        }
        tell();
    }

    private final Runnable noPicture = new Runnable() {
        @Override
        public void run() {
            synchronized (LOCK) {
                if (session != HomeMap.this || !running || seen) return;
                if (auto == AUTO_ASKED) {
                    // Not the fault of the sharp picture. Wait for the driver to open Android Auto.
                    Log.w(TAG, "no map after the unseen start");
                    halt();
                    auto = AUTO_OFF;
                    mainShown = false;
                    tell();
                    return;
                }
                Log.w(TAG, "no sharp picture");
                SystemProperties.set(NOT_SHARP, "1");
                problem = "no sharp picture, reconnect the phone for the normal one";
                told = -1;
                tell();
            }
        }
    };

    private void halt() {
        main.removeCallbacks(noPicture);
        running = false;
        streaming = false;
        setVideoFocus(FOCUS_NATIVE, -1, true);
    }

    /** Holds LOCK, on the main thread or the launcher's call. */
    private void startUnseen() {
        if (auto != AUTO_DUE || surface == null || !opened || !settled || carShowsMain || mainShown) return;
        String confirmed = SystemProperties.get(CONFIRMED, "");
        if (!"true".equals(confirmed) && !"1".equals(confirmed)) {
            main.removeCallbacks(again);
            if (++confirmLooks > CONFIRM_LOOKS) auto = AUTO_OFF;
            else main.postDelayed(again, CONFIRM_LOOK_MS);
            return;
        }
        // If the phone drops the connection over this, the next one goes without.
        SystemProperties.set(SHORT_SESSIONS, "1");
        main.removeCallbacks(lasted);
        main.postDelayed(lasted, LASTING_MS);
        auto = AUTO_UNSEEN;
        Log.i(TAG, "main screen asked for, unseen");
        // Past setVideoFocus: that would also tell the car's app that Android Auto is open.
        screen.nativeSetVideoFocus(FOCUS_PROJECTED, true);
        main.postDelayed(unseenOver, UNSEEN_WITHIN_MS);
    }

    private final Runnable again = new Runnable() {
        @Override
        public void run() {
            synchronized (LOCK) {
                if (session == HomeMap.this) update();
            }
        }
    };

    /** The main screen did not come. */
    private final Runnable unseenOver = new Runnable() {
        @Override
        public void run() {
            synchronized (LOCK) {
                if (session != HomeMap.this || auto != AUTO_UNSEEN) return;
                Log.w(TAG, "no main screen");
                endUnseen(AUTO_OFF);
                tell();
            }
        }
    };

    private final Runnable unseenDone = new Runnable() {
        @Override
        public void run() {
            synchronized (LOCK) {
                if (session != HomeMap.this || auto != AUTO_UNSEEN) return;
                endUnseen(AUTO_NEXT);
                mainShown = true;
                main.postDelayed(next, NEXT_MS);
            }
        }
    };

    private final Runnable next = new Runnable() {
        @Override
        public void run() {
            synchronized (LOCK) {
                if (session != HomeMap.this || auto != AUTO_NEXT) return;
                auto = AUTO_ASKED;
                update();
            }
        }
    };

    private void endUnseen(int then) {
        main.removeCallbacks(unseenOver);
        main.removeCallbacks(unseenDone);
        auto = then;
        screen.nativeSetVideoFocus(FOCUS_NATIVE, true);
    }

    private static void watchMain(VideoSink display, HomeMap map) throws Exception {
        Field f = VideoSink.class.getDeclaredField("mProjectionListener");
        f.setAccessible(true);
        ProjectionListener stock = (ProjectionListener) f.get(display);
        if (stock == null) throw new IllegalStateException("no main display");
        f.set(display, new MainWatch(stock, map));
    }

    /** Passes everything on to the car's own listener. */
    private static final class MainWatch implements ProjectionListener {
        private final ProjectionListener stock;
        private final HomeMap map;

        MainWatch(ProjectionListener stock, HomeMap map) {
            this.stock = stock;
            this.map = map;
        }

        @Override
        public void onSourceVideoConfigChanged(int w, int h, Protos.VideoConfiguration c) {
            stock.onSourceVideoConfigChanged(w, h, c);
            main.post(new Runnable() {
                @Override
                public void run() {
                    synchronized (LOCK) {
                        if (session != map) return;
                        if (map.auto == AUTO_UNSEEN) {
                            main.removeCallbacks(map.unseenOver);
                            main.removeCallbacks(map.unseenDone);
                            main.postDelayed(map.unseenDone, UNSEEN_MS);
                        } else {
                            main.postDelayed(shown, AFTER_MAIN_MS);
                        }
                    }
                }
            });
        }

        /** Full-screen Android Auto is open for real. */
        private final Runnable shown = new Runnable() {
            @Override
            public void run() {
                synchronized (LOCK) {
                    if (session != map || map.mainShown && map.auto == AUTO_OFF) return;
                    map.auto = AUTO_OFF;
                    if (map.running && !map.seen) map.halt();
                    map.mainShown = true;
                    update();
                }
            }
        };

        @Override
        public void onPreparedVideo() {
            stock.onPreparedVideo();
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    synchronized (LOCK) {
                        if (session != map) return;
                        map.settled = true;
                        update();
                    }
                }
            }, SETTLE_MS);
        }

        /** Comes just before the car tells the phone. */
        @Override
        public void onVideoFocusModeChange(int mode, int reason) {
            synchronized (LOCK) {
                map.carShowsMain = mode == FOCUS_PROJECTED;
                if (session == map) {
                    // The phone would take a second yes for no change and not send the start of the picture.
                    if (map.carShowsMain && map.auto == AUTO_UNSEEN) map.endUnseen(AUTO_OFF);
                    else if (!map.carShowsMain && map.auto == AUTO_DUE) main.postDelayed(map.again, AFTER_MAIN_MS);
                }
            }
            stock.onVideoFocusModeChange(mode, reason);
        }

        @Override public void onCodecConfig(byte[] data) { stock.onCodecConfig(data); }
        @Override public void onCodecSetup() { stock.onCodecSetup(); }
        @Override public void onProjectionUpdate(VideoFrame frame) { stock.onProjectionUpdate(frame); }
        @Override public void onVideoFocusRequest(int mode, int reason) { stock.onVideoFocusRequest(mode, reason); }
    }

    private static final class Listener implements ProjectionListener {
        private HomeMap sink;

        /** The phone opened the second display. The car's answer goes out right after this call. */
        @Override
        public void onPreparedVideo() {
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    synchronized (LOCK) {
                        if (session != sink) return;
                        sink.opened = true;
                        update();
                    }
                }
            }, 300L);
        }

        @Override
        public void onVideoFocusRequest(int mode, int reason) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    synchronized (LOCK) {
                        if (session != sink) return;
                        sink.setVideoFocus(sink.running ? FOCUS_PROJECTED : FOCUS_NATIVE, -1, false);
                    }
                }
            });
        }

        @Override public void onProjectionUpdate(VideoFrame frame) { }
        @Override public void onCodecConfig(byte[] data) { }
        @Override public void onCodecSetup() { }
        @Override public void onSourceVideoConfigChanged(int w, int h, Protos.VideoConfiguration c) { }
        @Override public void onVideoFocusModeChange(int mode, int reason) { }
    }

    // --- Another shape ------------------------------------------------------------------------

    /** Whether the connection will be started again for this theme. Holds LOCK. */
    private static boolean refit(String theme) {
        main.removeCallbacks(refitDue);
        refit = null;
        if (theme == null || theme.isEmpty() || session == null || car == null) return false;
        if ("0".equals(setting("aarefit")) || theme.equals(SystemProperties.get(REFITTED, ""))) return false;
        try {
            if (!wireless()) return false;
        } catch (Exception e) {
            Log.w(TAG, "no reconnecting: " + e);
            return false;
        }
        refit = theme;
        main.postDelayed(refitDue, REFIT_AFTER_MS);
        return true;
    }

    /** Leaving the page or the theme calls it off, see release(). */
    private static final Runnable refitDue = new Runnable() {
        @Override
        public void run() {
            synchronized (LOCK) {
                if (refit == null || session == null || car == null) return;
                try {
                    if (!wireless()) {
                        refit = null;
                        return;
                    }
                    Object utils = field(car, "mUtils");
                    // A connection this young would count as dropped.
                    if (session.carShowsMain || !"0".equals(SystemProperties.get(SHORT_SESSIONS, ""))
                            || yesOptional(utils, "isCalling") || yesOptional(utils, "cB")
                            || yesOptional(car, "isGSAStarted")) {
                        main.postDelayed(this, REFIT_LOOK_MS);
                        return;
                    }
                    Object explorer = field(car, "mWirelessExplorer");
                    String phone = (String) call(explorer, "getConnectedDevice");
                    if (phone == null || phone.isEmpty()) throw new IllegalStateException("no address");
                    SystemProperties.set(REFITTED, refit);
                    refit = null;
                    Log.i(TAG, "connecting again for another shape of map");
                    main.postDelayed(new Reconnect(car, explorer, phone, session), CONNECT_AFTER_MS);
                    car.getClass().getMethod("setWirelessReconnectAddress", String.class, boolean.class).invoke(car, phone, false);
                    Object wifi = field(car, "mWifiTransport");
                    if (wifi != null) wifi.getClass().getMethod("disconnectCallbackRelease", boolean.class).invoke(wifi, true);
                    car.getClass().getMethod("requestByeByeMsg", int.class, long.class).invoke(car, USER_SELECTION, 0L);
                } catch (Exception e) {
                    refit = null;
                    Log.e(TAG, "not connecting again", e);
                }
            }
        }
    };

    /** Asks the car to connect once the old connection is gone and the phone can be reached. */
    private static final class Reconnect implements Runnable {
        private final Object car;
        private final Object explorer;
        private final String phone;
        private final HomeMap old;
        private int looks;

        Reconnect(Object car, Object explorer, String phone, HomeMap old) {
            this.car = car;
            this.explorer = explorer;
            this.phone = phone;
            this.old = old;
        }

        @Override
        public void run() {
            synchronized (LOCK) {
                try {
                    if (session != null && session != old) return;
                    if (++looks > CONNECT_LOOKS) {
                        Log.w(TAG, "the phone did not come back by itself");
                        return;
                    }
                    boolean over = session == null && number(car, "getGpmConnectMode") == 0;
                    // Something else is connecting already.
                    if (session == null && number(car, "getGpmStartMode") != 0) return;
                    boolean ready = (Boolean) explorer.getClass().getMethod("isReadyWirelessConnect", String.class).invoke(explorer, phone);
                    Object utils = null;
                    try {
                        utils = field(car, "mUtils");
                    } catch (Exception ignored) {
                    }
                    if (!over || !ready || yesOptional(utils, "cB")) {
                        main.postDelayed(this, CONNECT_LOOK_MS);
                        return;
                    }
                    ((Handler) field(car, "mConnectionHandler")).sendEmptyMessage(MSG_WIFI_RECONNECT);
                } catch (Exception e) {
                    Log.e(TAG, "not connecting again", e);
                }
            }
        }
    }

    private static boolean wireless() throws Exception {
        return number(car, "getGpmSessionConnectMode") == WIRELESS && number(car, "getGpmStartMode") == 0;
    }

    private static Object field(Object of, String name) throws Exception {
        Field f = of.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(of);
    }

    private static Object call(Object of, String name) throws Exception {
        return of.getClass().getMethod(name).invoke(of);
    }

    private static int number(Object of, String name) throws Exception {
        return (Integer) call(of, name);
    }

    private static boolean yes(Object of, String name) throws Exception {
        return (Boolean) call(of, name);
    }

    /** Defensive reflection helper: returns false cleanly on missing/obfuscated methods across firmwares. */
    private static boolean yesOptional(Object of, String name) {
        if (of == null) return false;
        try {
            return yes(of, name);
        } catch (NoSuchMethodException e) {
            return false;
        } catch (Exception e) {
            Log.w(TAG, "optional check " + name + ": " + e);
            return false;
        }
    }

    // --- Launcher ------------------------------------------------------------------------------

    private static final Binder service = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code != CALL_ATTACH && code != CALL_DETACH && code != CALL_PICTURE && code != CALL_REFIT) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(SERVICE);
            if (!fromLauncher()) throw new SecurityException("not " + CLIENT);
            IBinder who = data.readStrongBinder();
            synchronized (LOCK) {
                if (code == CALL_REFIT) {
                    boolean will = who == owner && owner != null && refit(data.readString());
                    if (reply != null) {
                        reply.writeNoException();
                        reply.writeInt(will ? 1 : 0);
                    }
                    return true;
                }
                if (code == CALL_PICTURE) {
                    HomeMap map = session;
                    if (who == owner && map != null && !map.seen) {
                        map.seen = true;
                        if (map.auto == AUTO_ASKED) map.auto = AUTO_OFF;
                        main.removeCallbacks(map.noPicture);
                        // It came after all.
                        if (width > 800) SystemProperties.set(NOT_SHARP, "0");
                        problem = null;
                    }
                } else if (code == CALL_DETACH) {
                    if (who == owner) release();
                } else {
                    Surface next = Surface.CREATOR.createFromParcel(data);
                    if (who == null || next == null) throw new IllegalArgumentException("no surface");
                    if (data.dataAvail() >= 8) {
                        int cardW = data.readInt();
                        int cardH = data.readInt();
                        if (cardW > 0 && cardH > 0) SystemProperties.set(CARD_NOW, cardW + "x" + cardH);
                    }
                    release();
                    who.linkToDeath(death, 0);
                    owner = who;
                    surface = next;
                    told = -1;
                    update();
                }
            }
            if (reply != null) reply.writeNoException();
            return true;
        }
    };

    private static final IBinder.DeathRecipient death = new IBinder.DeathRecipient() {
        @Override
        public void binderDied() {
            synchronized (LOCK) {
                if (owner != null && !owner.isBinderAlive()) release();
            }
        }
    };

    private static boolean fromLauncher() {
        if (context == null) return false;
        String[] names = context.getPackageManager().getPackagesForUid(Binder.getCallingUid());
        if (names != null) for (String name : names) if (CLIENT.equals(name)) return true;
        return false;
    }

    /** The phone has stopped drawing into the surface when this returns. Holds LOCK. */
    private static void release() {
        if (owner == null) return;
        main.removeCallbacks(refitDue);
        refit = null;
        owner.unlinkToDeath(death, 0);
        owner = null;
        Surface old = surface;
        surface = null;
        update();
        if (old != null) old.release();
    }

    private static void publish() {
        if (published) return;
        ServiceManager.addService(SERVICE, service);
        published = true;
    }

    private static void tell() {
        if (owner == null) return;
        HomeMap map = session;
        int state = map == null ? OFF : map.streaming ? STREAMING : map.running ? ASKED
                : !map.opened ? WAITING_FOR_PHONE : map.auto != AUTO_OFF ? STARTING : WAITING_FOR_MAIN;
        if (state == told) return;
        told = state;
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE);
            data.writeInt(state);
            data.writeString(problem);
            data.writeInt(marginW);
            data.writeInt(marginH);
            data.writeInt(colors);
            data.writeInt(light);
            data.writeInt(width);
            data.writeInt(height);
            owner.transact(CALL_STATE, data, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException e) {
            Log.w(TAG, "launcher gone");
        } finally {
            data.recycle();
        }
    }
}
