package com.gen5w.launcher.render;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;
import android.view.TextureView;

import java.io.FileOutputStream;
import java.io.IOException;

/**
 * The phone's own navigation map, sent over Android Auto as a second display.
 *
 * The picture comes from the car's Android Auto app via Gen5W Theme Launcher's built-in LivePatch
 * hook. Without Android Auto connected (or if the firmware has no HKMC_GPM), this view stays idle
 * and the card shows the car's map.
 */
final class PhoneMap extends SwipeHold.LiveTexture implements TextureView.SurfaceTextureListener {
    interface Host {
        /** Whether the card should show this map instead of the car's own. */
        void onPhoneMap(boolean showing);

        /** Why the phone's map is missing although Android Auto is connected, or null. */
        void onPhoneMapNote(String text);
    }

    /** What the phone draws. Part of it is empty margin, half on each side. */
    private int pictureW = 800;
    private int pictureH = 480;

    private static final String TAG = "Gen5WPhoneMap";
    /** The size of the card, for the car-side part: it asks the phone for this shape when it connects. */
    private static final String CARD = "home-map-card";
    /** A card this much off the shape of the phone's picture cuts off too much of it. */
    private static final float MISFIT = 1.2f;
    private static volatile String savedCard;
    private static final String SERVICE = "gen5w.aamap";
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
    /** The car-side part gets the map going by itself, which takes a while. */
    private static final int STARTING = 5;

    private static final long LOOK_AGAIN_MS = 3000L;
    private static final long PROBE_MS = 250L;
    /** How long the last picture may stand in for a new one after coming back to the page. */
    private static final long GRACE_MS = 5000L;
    private static final long NOTE_AFTER_MS = 12000L;
    private static final long NOTE_FOR_MS = 20000L;
    private static final int PROBE_W = 32;
    private static final int PROBE_H = 16;
    /** A picture whose brightness varies less than this is an empty surface, not a map. */
    private static final int MIN_CONTRAST = 10;
    /** Mean brightness that tells Google's light map from its dark one, with room between the two. */
    private static final int DAY_ABOVE = 150;
    private static final int NIGHT_BELOW = 110;
    /** Reading the picture back holds up drawing for a moment, so it is done rarely. */
    private static final long DAY_CHECK_MS = 10000L;
    /** With the car's day or night signal, which starts checks of its own, the regular ones matter less. */
    private static final long DAY_CHECK_WITH_SIGNAL_MS = 30000L;
    /** The phone draws the other colors shortly after the car's day or night signal. */
    private static final long LIGHT_CHECK_MS = 150L;
    private static final long LIGHT_CHECKS_FOR_MS = 6000L;

    private static final int LOOK_DARK = 1;
    private static final int LOOK_PLAIN_DAY = 2;

    /** Turns Google's light map dark: brightness upside down, and its blue route orange. */
    private static final float[] DARKEN = {
            -0.539f, -0.587f, 0.126f, 0f, 255f,
            -0.159f, -0.587f, -0.254f, 0f, 255f,
            0.091f, -0.587f, -0.504f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f};

    private final Host host;
    private final Handler worker;
    private Bitmap probeBitmap;
    private Surface surface;
    private Link link;
    private boolean wanted;
    private boolean showing;
    /** The phone has sent a picture since this card came on screen. */
    private boolean fresh;
    private int updates;
    /** The first version of the car-side package does not say, and leaves this margin. */
    private int marginW = 0;
    private int marginH = 224;
    private volatile int cardW;
    private volatile int cardH;
    private int brightness;
    private boolean day;
    private Paint nightPaint;
    private Paint dayPaint;
    /** For the light map when the theme colors only the dark one, or the owner wants it dark all day. */
    private Paint darkenedPaint;
    private boolean dayColored;
    private final Paint plainPaint = new Paint();
    /** The owner's choice of colors, as the car-side part sends it. */
    private int colors;
    /** What the car last told the phone: 0 nothing yet, 1 day, 2 night. */
    private int light;
    private long lightChecksEnd;
    private int state;
    private String problem;
    private String theme = "";

    private final Runnable look = new Runnable() {
        @Override
        public void run() {
            sync();
        }
    };

    private final Runnable probe = new Runnable() {
        @Override
        public void run() {
            if (link == null || state != STREAMING || fresh) return;
            if (updates > 0 && readContrast() >= MIN_CONTRAST) onPicture();
            else postDelayed(this, PROBE_MS);
        }
    };

    private final Runnable dayCheck = new Runnable() {
        @Override
        public void run() {
            if (!fresh) return;
            if (readContrast() >= MIN_CONTRAST) applyColors();
            postDelayed(this, light == 0 ? DAY_CHECK_MS : DAY_CHECK_WITH_SIGNAL_MS);
        }
    };

    /** The picture decides, not the signal: the phone can be set to keep its map dark or light. */
    private final Runnable lightCheck = new Runnable() {
        @Override
        public void run() {
            if (!fresh) return;
            if (readContrast() >= MIN_CONTRAST) applyColors();
            if (day != (light == 1) && SystemClock.uptimeMillis() < lightChecksEnd) postDelayed(this, LIGHT_CHECK_MS);
        }
    };

    private final Runnable graceOver = new Runnable() {
        @Override
        public void run() {
            if (!fresh) show(false);
        }
    };

    private final Runnable noteDue = new Runnable() {
        @Override
        public void run() {
            String text = note();
            if (text == null) return;
            Log.w(TAG, text);
            host.onPhoneMapNote(text);
            postDelayed(noteOver, NOTE_FOR_MS);
        }
    };

    private final Runnable noteOver = new Runnable() {
        @Override
        public void run() {
            host.onPhoneMapNote(null);
        }
    };

    PhoneMap(Context context, Handler worker, Host host) {
        super(context);
        this.worker = worker;
        this.host = host;
        setOpaque(true);
        setPivotX(0f);
        setPivotY(0f);
        setSurfaceTextureListener(this);
    }

    /** Fills a card of this size with the part that carries the map. */
    void place(int w, int h) {
        cardW = w;
        cardH = h;
        float scale = Math.max(w / (float) (pictureW - marginW), h / (float) (pictureH - marginH));
        layout(0, 0, pictureW, pictureH);
        setScaleX(scale);
        setScaleY(scale);
        setTranslationX((w - pictureW * scale) / 2f);
        setTranslationY((h - pictureH * scale) / 2f);
        if (wanted) saveCard();
    }

    void setTheme(String id) {
        theme = id == null ? "" : id;
    }

    void setColors(float[] night, float[] day) {
        nightPaint = paintFor(night);
        dayPaint = paintFor(day);
        darkenedPaint = night != null ? paintFor(DARKEN) : dayPaint;
        dayColored = day != null;
        if (fresh) {
            applyColors();
        }
    }

    private static Paint paintFor(float[] matrix) {
        Paint paint = new Paint();
        if (matrix != null) paint.setColorFilter(new ColorMatrixColorFilter(matrix));
        return paint;
    }

    /** The brightness read from the picture is Google's own: copies do not carry the filter. */
    private void applyColors() {
        if (nightPaint == null) return;
        day = brightness > (day ? NIGHT_BELOW : DAY_ABOVE);
        Paint paint = nightPaint;
        if (day) paint = colors == LOOK_PLAIN_DAY ? plainPaint : colors == LOOK_DARK || !dayColored ? darkenedPaint : dayPaint;
        setLayerPaint(paint);
    }

    private void setLight(int value) {
        if (light == value) return;
        light = value;
        if (value == 0 || !fresh) return;
        lightChecksEnd = SystemClock.uptimeMillis() + LIGHT_CHECKS_FOR_MS;
        removeCallbacks(lightCheck);
        post(lightCheck);
    }

    int pictureW() {
        return pictureW;
    }

    int pictureH() {
        return pictureH;
    }

    private void setMargins(int w, int h, int ofW, int ofH) {
        if (w == marginW && h == marginH && ofW == pictureW && ofH == pictureH) return;
        if (w < 0 || h < 0 || w >= ofW || h >= ofH) return;
        pictureW = ofW;
        pictureH = ofH;
        marginW = w;
        marginH = h;
        place(cardW, cardH);
    }

    void setWanted(boolean value) {
        if (wanted == value) return;
        wanted = value;
        if (value) saveCard();
        sync();
    }

    /** The file belongs to the launcher, so it goes away with it. The car's Android Auto app reads it. */
    private void saveCard() {
        if (cardW <= 0 || cardH <= 0) return;
        final String card = cardW + "x" + cardH;
        if (card.equals(savedCard)) return;
        savedCard = card;
        final Context app = getContext().getApplicationContext();
        worker.post(new Runnable() {
            @Override
            public void run() {
                try {
                    FileOutputStream out = app.openFileOutput(CARD, Context.MODE_WORLD_READABLE);
                    try {
                        out.write((card + "\n").getBytes("US-ASCII"));
                    } finally {
                        out.close();
                    }
                } catch (IOException e) {
                    Log.w(TAG, "card size: " + e);
                    savedCard = null;
                }
            }
        });
    }

    private boolean misfit() {
        if (cardW <= 0 || cardH <= 0) return false;
        float ratio = (float) (pictureW - marginW) / (pictureH - marginH) * cardH / cardW;
        return ratio > MISFIT || ratio < 1f / MISFIT;
    }

    boolean isShowing() {
        return showing;
    }

    private void sync() {
        removeCallbacks(look);
        if (wanted && surface != null) {
            if (link != null) return;
            link = new Link(surface);
            link.open();
        } else if (link != null) {
            close();
        }
    }

    private void close() {
        Link old = link;
        link = null;
        state = OFF;
        fresh = false;
        updates = 0;
        removeCallbacks(probe);
        removeCallbacks(dayCheck);
        removeCallbacks(lightCheck);
        removeCallbacks(graceOver);
        removeCallbacks(noteDue);
        removeCallbacks(noteOver);
        host.onPhoneMapNote(null);
        old.close();
    }

    /** Android Auto is not there, or went away. The card uses the car's map until it is back. */
    private void lost(Link from) {
        if (link != from) return;
        close();
        show(false);
        if (wanted) postDelayed(look, LOOK_AGAIN_MS);
    }

    private void onAttached(Link from) {
        if (link != from) return;
        if (showing) postDelayed(graceOver, GRACE_MS);
        postDelayed(noteDue, NOTE_AFTER_MS);
    }

    private void onState(Link from, int next, String why) {
        if (link != from) return;
        if (state != next && (state == OFF || state == STARTING) && next != OFF) {
            removeCallbacks(noteDue);
            postDelayed(noteDue, NOTE_AFTER_MS);
        }
        state = next;
        problem = why;
        if (next != STREAMING) {
            fresh = false;
            updates = 0;
        }
        if (next == STREAMING) {
            removeCallbacks(probe);
            post(probe);
        } else if (next == OFF) {
            if (showing) noteOver.run();
            show(false);
        }
    }

    private void show(boolean value) {
        if (showing == value) return;
        showing = value;
        Log.i(TAG, value ? "phone map on the card" : "phone map gone");
        host.onPhoneMap(value);
    }

    private String note() {
        if (fresh) return null;
        if (problem != null) return "Phone map: " + problem;
        switch (state) {
            case WAITING_FOR_PHONE: return "Phone map: the phone did not open it";
            case WAITING_FOR_MAIN: return "Phone map: open Android Auto once to start it";
            case ASKED: return "Phone map: asked, the phone sent nothing";
            case STREAMING: return "Phone map: blank picture";
            default: return null;
        }
    }

    /** Pictures from before the phone was asked are leftovers. */
    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {
        if (state == ASKED || state == STREAMING) updates++;
        if (meter != null) meter.onDrawn(st);
    }

    private void onPicture() {
        fresh = true;
        removeCallbacks(graceOver);
        removeCallbacks(noteDue);
        noteOver.run();
        applyColors();
        if (link != null) link.seen();
        removeCallbacks(dayCheck);
        postDelayed(dayCheck, DAY_CHECK_MS);
        show(true);
        if (misfit() && link != null) link.refit();
    }

    private int readContrast() {
        try {
            if (probeBitmap == null) probeBitmap = Bitmap.createBitmap(PROBE_W, PROBE_H, Bitmap.Config.ARGB_8888);
            probeBitmap.eraseColor(0);
            getBitmap(probeBitmap);
            int[] px = new int[PROBE_W * PROBE_H];
            probeBitmap.getPixels(px, 0, PROBE_W, 0, 0, PROBE_W, PROBE_H);
            int lo = 255;
            int hi = 0;
            int sum = 0;
            int count = 0;
            // Only the part that carries the map: the edge of the empty margin is not a picture.
            int safePicW = Math.max(1, pictureW);
            int safePicH = Math.max(1, pictureH);
            int skipX = marginW == 0 ? 0 : Math.round(PROBE_W * marginW / 2f / safePicW) + 1;
            int skipY = marginH == 0 ? 0 : Math.round(PROBE_H * marginH / 2f / safePicH) + 1;
            skipX = Math.max(0, Math.min((PROBE_W - 1) / 2, skipX));
            skipY = Math.max(0, Math.min((PROBE_H - 1) / 2, skipY));
            for (int row = skipY; row < PROBE_H - skipY; row++) {
                for (int col = skipX; col < PROBE_W - skipX; col++) {
                    int c = px[row * PROBE_W + col];
                    int y = (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8;
                    lo = Math.min(lo, y);
                    hi = Math.max(hi, y);
                    sum += y;
                    count++;
                }
            }
            if (count <= 0) {
                return 0;
            }
            brightness = sum / count;
            return Math.max(0, hi - lo);
        } catch (RuntimeException e) {
            Log.w(TAG, "probe: " + e);
            return 0;
        }
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
        surface = new Surface(st);
        sync();
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
    }

    @Override
    public boolean onSurfaceTextureDestroyed(final SurfaceTexture st) {
        final Surface old = surface;
        surface = null;
        sync();
        show(false);
        // Behind the message that tells Android Auto to stop drawing.
        worker.post(new Runnable() {
            @Override
            public void run() {
                if (old != null) old.release();
                st.release();
            }
        });
        return false;
    }

    /** One stay with the Android Auto app. Its calls run on the worker, results on the UI thread. */
    private final class Link extends Binder implements IBinder.DeathRecipient {
        private final Surface target;
        private volatile boolean closed;
        /** Worker thread only. */
        private IBinder service;

        Link(Surface target) {
            this.target = target;
        }

        void open() {
            worker.post(new Runnable() {
                @Override
                public void run() {
                    if (closed) return;
                    boolean ok = false;
                    try {
                        IBinder found = (IBinder) Class.forName("android.os.ServiceManager")
                                .getMethod("checkService", String.class).invoke(null, SERVICE);
                        if (found != null && target.isValid()) {
                            found.linkToDeath(Link.this, 0);
                            service = found;
                            call(CALL_ATTACH);
                            ok = true;
                        }
                    } catch (Exception e) {
                        Log.w(TAG, "attach: " + e);
                    }
                    final boolean attached = ok;
                    PhoneMap.this.post(new Runnable() {
                        @Override
                        public void run() {
                            if (attached) onAttached(Link.this);
                            else lost(Link.this);
                        }
                    });
                }
            });
        }

        void close() {
            closed = true;
            worker.post(new Runnable() {
                @Override
                public void run() {
                    if (service == null) return;
                    try {
                        service.unlinkToDeath(Link.this, 0);
                        call(CALL_DETACH);
                    } catch (Exception e) {
                        Log.w(TAG, "detach: " + e);
                    }
                    service = null;
                }
            });
        }

        /** Without this the car-side part takes a sharp picture for failed and asks for the small one next time. */
        void seen() {
            worker.post(new Runnable() {
                @Override
                public void run() {
                    if (service == null) return;
                    try {
                        call(CALL_PICTURE);
                    } catch (Exception e) {
                        Log.w(TAG, "seen: " + e);
                    }
                }
            });
        }

        /** The phone learns the shape only when it connects. The car-side part says whether it sees to that. */
        void refit() {
            worker.post(new Runnable() {
                @Override
                public void run() {
                    boolean will = false;
                    try {
                        will = service != null && call(CALL_REFIT) == 1;
                    } catch (Exception e) {
                        Log.w(TAG, "refit: " + e);
                    }
                    final String text = will ? "Android Auto will reconnect to fit the map to this theme"
                            : "Reconnect the phone to fit the map to this theme";
                    PhoneMap.this.post(new Runnable() {
                        @Override
                        public void run() {
                            if (link == Link.this && fresh) host.onPhoneMapNote(text);
                        }
                    });
                }
            });
        }

        private int call(int code) throws RemoteException {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(SERVICE);
                data.writeStrongBinder(this);
                if (code == CALL_ATTACH) {
                    target.writeToParcel(data, 0);
                    data.writeInt(cardW);
                    data.writeInt(cardH);
                }
                if (code == CALL_REFIT) data.writeString(theme);
                if (!service.transact(code, data, reply, 0)) throw new RemoteException("call " + code);
                reply.readException();
                return reply.dataAvail() >= 4 ? reply.readInt() : 0;
            } finally {
                data.recycle();
                reply.recycle();
            }
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code != CALL_STATE) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(SERVICE);
            final int next = data.readInt();
            final String why = data.readString();
            final boolean sized = data.dataAvail() >= 8;
            final int w = sized ? data.readInt() : 0;
            final int h = sized ? data.readInt() : 0;
            // Older versions of the car-side part do not send this.
            final int wanted = data.dataAvail() >= 4 ? data.readInt() : 0;
            final int now = data.dataAvail() >= 4 ? data.readInt() : 0;
            final boolean larger = data.dataAvail() >= 8;
            final int ofW = larger ? data.readInt() : 800;
            final int ofH = larger ? data.readInt() : 480;
            PhoneMap.this.post(new Runnable() {
                @Override
                public void run() {
                    if (link == Link.this) {
                        colors = wanted;
                        setLight(now);
                    }
                    if (sized && link == Link.this) setMargins(w, h, ofW, ofH);
                    onState(Link.this, next, why);
                }
            });
            return true;
        }

        @Override
        public void binderDied() {
            PhoneMap.this.post(new Runnable() {
                @Override
                public void run() {
                    lost(Link.this);
                }
            });
        }
    }
}
