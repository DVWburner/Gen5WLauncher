package com.gen5w.launcher.render;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.Locale;

/**
 * Live map card. Supports configurable map source priority:
 *  - "auto"  (default): Phone AA map -> Car OEM Navigation map -> Fallback image/text
 *  - "car":             Car OEM Navigation map -> Fallback image/text
 *  - "phone":           Phone AA map -> Fallback image/text
 *
 * The car's own navigation app draws its home-screen map into a surface owned by
 * this view, the same way it does for the stock Home screen.
 *
 * The map is only connected while the card is really on screen (launcher resumed, page current, no
 * overlay). Every call into the navigation app runs on one worker thread, so a slow or missing
 * navigation app can never freeze the launcher; the card then shows its fallback image or text
 * strictly within the card's fixed layout bounds without shifting neighboring widgets.
 */
public final class LiveMapView extends FrameLayout
        implements TextureView.SurfaceTextureListener, PhoneMap.Host {
    public interface StateListener {
        /** Called on the UI thread whenever active map source ("phone" / "car" / "none") changes. */
        void onMapStateChanged();
    }

    public static final String SOURCE_AUTO = "auto";
    public static final String SOURCE_CAR = "car";
    public static final String SOURCE_PHONE = "phone";

    private static final String TAG = "Gen5WLiveMap";
    private static final String NAVI_PKG = "com.mnsoft.navi";
    private static final String NAVI_SERVICE = "com.mnsoft.navi.InterfaceService";
    private static final String NAVI_DESCRIPTOR = "com.mnsoft.navi.IInterfaceService";
    private static final int TX_CREATED = 1;
    private static final int TX_CHANGED = 2;
    private static final int TX_DESTROYED = 3;
    private static final int TX_CREATED_EX = 18;
    private static final int TX_DESTROYED_EX = 19;
    /** What the stock Home screen calls itself. The navigation app picks its home map layout by it. */
    private static final String HOME_PKG = "com.android.launcher3";
    private static final String HOME_CLASS = "com.android.launcher3.view.Launcher";
    /**
     * Ways to ask for the map, tried in turn: the call the EV6's stock Home screen makes, then the
     * older one used by other models. The one that produced a picture is remembered.
     */
    private static final String[] METHODS = {"home", "basic"};
    private static final String PREFS = "live_map";
    private static final String PREF_METHOD = "way";
    private static final long PROBE_INTERVAL_MS = 500L;
    private static final int PROBE_W = 32;
    private static final int PROBE_H = 16;
    /** A picture whose brightness varies less than this is an empty surface, not a map. */
    private static final int MIN_CONTRAST = 10;
    /** The navigation app always draws the home map at this size, whatever size it is told. */
    private static final int MAP_W = 836;
    private static final int MAP_H = 720;
    /** Height of the car's marker on the drawn map, measured on an EV6. */
    private static final float MARKER_Y = 588f;
    /** Where a card shorter than the map shows the marker: below the middle, to see the road ahead. */
    private static final float MARKER_IN_CARD = 0.66f;
    private static final long FRAME_TIMEOUT_MS = 5000L;
    /** The map is redrawn about 12 times a second, so a longer silence means the link was lost. */
    private static final long STALL_MS = 15000L;
    private static final long[] RETRY_DELAYS_MS = {5000L, 20000L, 60000L, 180000L};

    private static Handler worker;

    private final SwipeHold.LiveTexture texture;
    private final FrameLayout fallbackHost;
    private final ImageView fallbackImage;
    private final TextView fallbackText;
    private final PhoneMap phone;
    private final TextView note;
    /** Figures about the map, while the owner has them switched on in NEMESIS Manager. */
    private TextView figures;
    private boolean measuring;
    private final Path clipPath = new Path();
    private final RectF clipRect = new RectF();
    private final float cornerRadiusPx;
    private final Paint maskPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    /** How solid the card is at each spot, or null to draw it solid with round corners. */
    private Bitmap phoneMask;
    private Bitmap carMask;

    /** Hardware ColorMatrix paints for the car OEM map TextureView (zero per-frame CPU overhead). */
    private Paint carNightPaint;
    private Paint carDayPaint;
    private final Paint carPlainPaint = new Paint();
    private boolean carDayMode;

    private String mapSource = SOURCE_AUTO;
    private boolean hasFallbackImage;
    private StateListener stateListener;
    private String lastReportedSource = "none";

    private boolean paused = true;
    private boolean attachedToWindow;
    private boolean released;
    private boolean frameShown;
    private boolean retryPending;
    private boolean stalePicture;
    /** The car's map has a picture that can stand in while it reconnects. */
    private boolean carMapSeen;
    private float carMapX;
    private final String title;
    private final String[] results = new String[METHODS.length];
    private int method;
    private int tried;
    /** The full report stays readable while later rounds run behind it. */
    private boolean reported;
    private int updates;
    private int updatesSeen;
    private int contrast;
    private Bitmap probeBitmap;
    private int retryCount;
    private Surface surface;
    private int surfaceW;
    private int surfaceH;
    private Link link;

    private final Runnable frameTimeout = new Runnable() {
        @Override
        public void run() {
            if (frameShown || link == null) return;
            String what = !link.accepted ? "no answer"
                    : updates == 0 ? "accepted, no picture" : "accepted, blank picture (" + updates + ")";
            onLinkFailed(link, what);
        }
    };

    private final Runnable probe = new Runnable() {
        @Override
        public void run() {
            if (frameShown || link == null) return;
            boolean fresh = !stalePicture || updates > 0;
            if (link.offered && fresh && readContrast() >= MIN_CONTRAST) {
                onMapVisible();
            } else {
                postDelayed(this, PROBE_INTERVAL_MS);
            }
        }
    };

    /** Another home screen closing its own map also closes ours, so a silent map is asked for again. */
    private final Runnable stallCheck = new Runnable() {
        @Override
        public void run() {
            if (!frameShown || link == null) return;
            if (updates == updatesSeen) {
                Log.w(TAG, "map stopped, reconnecting");
                link.close();
                link = null;
                sync();
                return;
            }
            updatesSeen = updates;
            postDelayed(this, STALL_MS);
        }
    };

    private final Runnable retry = new Runnable() {
        @Override
        public void run() {
            retryPending = false;
            sync();
        }
    };

    private static final long FIGURES_MS = 2000L;

    private final Runnable showFigures = new Runnable() {
        @Override
        public void run() {
            if (!measuring) return;
            if (!SwipeHold.active()) {
                boolean fromPhone = allowsPhone() && phone.isShowing();
                String size = fromPhone ? " " + phone.pictureW() + "x" + phone.pictureH() : "";
                String text = (fromPhone ? phone : texture).meter.read((fromPhone ? "Phone map" : "Car map") + size);
                if (fromPhone) text += "; looked for every " + getSystemProperty("sys.gen5w.aamap.poll", "20") + " ms";
                figures.setText(text);
            }
            postDelayed(this, FIGURES_MS);
        }
    };

    /** The setting is read each time the map comes on screen. */
    private void measure(boolean onScreen) {
        if (!onScreen) {
            if (!measuring) return;
            measuring = false;
            removeCallbacks(showFigures);
            texture.meter = null;
            phone.meter = null;
            figures.setVisibility(INVISIBLE);
            return;
        }
        if (measuring || !MapMeter.wanted()) return;
        measuring = true;
        if (figures == null) {
            figures = new TextView(getContext());
            figures.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f);
            figures.setTextColor(0xFFFFFFFF);
            figures.setBackgroundColor(0xB0000000);
            figures.setPadding(12, 4, 12, 6);
            addView(figures, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.LEFT));
        }
        texture.meter = new MapMeter();
        phone.meter = new MapMeter();
        figures.setText("Counting");
        figures.setVisibility(VISIBLE);
        postDelayed(showFigures, FIGURES_MS);
    }

    public LiveMapView(
            Context context,
            float cornerRadiusPx,
            FrameLayout fallbackHost,
            ImageView fallbackImage,
            TextView fallbackText) {
        super(context);
        this.cornerRadiusPx = cornerRadiusPx;
        this.fallbackHost = fallbackHost;
        this.fallbackImage = fallbackImage;
        this.fallbackText = fallbackText;
        title = fallbackText != null ? String.valueOf(fallbackText.getText()) : "";
        method = Math.max(0, Math.min(METHODS.length - 1, prefs().getInt(PREF_METHOD, 0)));
        texture = new SwipeHold.LiveTexture(context);
        texture.setOpaque(true);
        texture.setPivotX(0f);
        texture.setPivotY(0f);
        texture.setSurfaceTextureListener(this);
        addView(texture, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        // Below the car's map, which moves aside while the phone's map is shown.
        phone = new PhoneMap(context, worker(), this);
        addView(phone, 0, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        note = new TextView(context);
        note.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f);
        note.setTextColor(0xFFFFFFFF);
        note.setBackgroundColor(0xB0000000);
        note.setPadding(12, 4, 12, 6);
        note.setVisibility(INVISIBLE);
        addView(note, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.LEFT));
        // The texture must stay drawable to receive pictures, so it is covered rather than hidden.
        maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        if (fallbackText != null) {
            fallbackText.setText("");
            fallbackText.setBackgroundColor(Color.TRANSPARENT);
        }
        if (fallbackImage != null) {
            fallbackImage.setVisibility(INVISIBLE);
        }
        addView(fallbackHost, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
    }

    public void setStateListener(StateListener listener) {
        this.stateListener = listener;
    }

    /** Configures which live map sources may run: "auto" (default), "car", or "phone". */
    public void setMapSource(String source) {
        String normalized = normalizeSource(source);
        if (normalized.equals(mapSource)) {
            return;
        }
        mapSource = normalized;
        if (!allowsCar()) {
            carMapSeen = false;
            frameShown = false;
        }
        placeCarMap();
        updateFallbackVisibility();
        sync();
        notifyStateIfChanged();
    }

    private static String normalizeSource(String raw) {
        if (raw == null) return SOURCE_AUTO;
        String low = raw.trim().toLowerCase(Locale.US);
        if (SOURCE_CAR.equals(low) || SOURCE_PHONE.equals(low)) {
            return low;
        }
        return SOURCE_AUTO;
    }

    private boolean allowsPhone() {
        return !SOURCE_CAR.equals(mapSource);
    }

    private boolean allowsCar() {
        return !SOURCE_PHONE.equals(mapSource);
    }

    /** Active live map source: "phone", "car", or "none" (when fallback is displayed). */
    public String getActiveSource() {
        if (allowsPhone() && phone.isShowing()) {
            return SOURCE_PHONE;
        }
        if (allowsCar() && carMapSeen) {
            return SOURCE_CAR;
        }
        return "none";
    }

    public boolean isMapActive() {
        return !"none".equals(getActiveSource());
    }

    /** Updates the fallback image in place (e.g. initial load or day/night look change). */
    public void setFallbackDrawable(Drawable drawable) {
        hasFallbackImage = (drawable != null);
        if (fallbackImage != null) {
            fallbackImage.setImageDrawable(drawable);
            fallbackImage.setVisibility(hasFallbackImage ? VISIBLE : INVISIBLE);
        }
        if (fallbackText != null) {
            if (hasFallbackImage && !MapMeter.wanted()) {
                fallbackText.setText("");
                fallbackText.setBackgroundColor(Color.TRANSPARENT);
                fallbackText.setVisibility(INVISIBLE);
            } else if (!hasFallbackImage) {
                fallbackText.setBackgroundColor(Color.TRANSPARENT);
                fallbackText.setVisibility(VISIBLE);
                if (!allowsCar() && !isMapActive() && !title.isEmpty()) {
                    fallbackText.setText(title);
                }
            }
        }
        updateFallbackVisibility();
    }

    /** Tells a change of theme from a theme that has maps of different shapes. */
    public void setTheme(String id) {
        phone.setTheme(id);
    }

    /** Color matrices for the phone's map, dark and bright. Null leaves its colors alone. */
    public void setPhoneColors(float[] night, float[] day) {
        phone.setColors(night, day);
    }

    /** Color matrices for the car's OEM map, night and day. Applied in GPU via TextureView layer paint. */
    public void setCarColors(float[] night, float[] day) {
        carNightPaint = paintForMatrix(night);
        carDayPaint = paintForMatrix(day);
        applyCarColors();
    }

    /** Switches the car OEM map between its night and day ColorMatrix in place. */
    public void setCarDayMode(boolean day) {
        if (carDayMode == day) {
            return;
        }
        carDayMode = day;
        applyCarColors();
    }

    private void applyCarColors() {
        Paint chosen = carDayMode
                ? (carDayPaint != null ? carDayPaint : carNightPaint)
                : carNightPaint;
        texture.setLayerPaint(chosen != null ? chosen : carPlainPaint);
    }

    private static Paint paintForMatrix(float[] matrix) {
        if (matrix == null || matrix.length != 20) {
            return null;
        }
        Paint p = new Paint();
        p.setColorFilter(new ColorMatrixColorFilter(matrix));
        return p;
    }

    /**
     * Pictures whose alpha says how solid the card is at each spot, so that what lies behind it
     * shows through at the edges. Without one for the car's map, the first serves both.
     */
    public void setMasks(Bitmap phoneMask, Bitmap carMask) {
        this.phoneMask = phoneMask;
        this.carMask = carMask == null ? phoneMask : carMask;
        invalidate();
    }

    public void setExternalPaused(boolean value) {
        if (paused == value) return;
        paused = value;
        retryCount = 0;
        tried = 0;
        cancelRetry();
        sync();
    }

    public void release() {
        released = true;
        sync();
    }

    // --- Layout -----------------------------------------------------------------------------

    /**
     * Strictly honors parent MeasureSpec dimensions so fallback images, diagnostic text, or live
     * map visibility transitions NEVER resize or push neighboring widgets.
     */
    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int measuredW = resolveSize(MeasureSpec.getSize(widthSpec), widthSpec);
        int measuredH = resolveSize(MeasureSpec.getSize(heightSpec), heightSpec);
        setMeasuredDimension(measuredW, measuredH);

        int exactCardW = MeasureSpec.makeMeasureSpec(measuredW, MeasureSpec.EXACTLY);
        int exactCardH = MeasureSpec.makeMeasureSpec(measuredH, MeasureSpec.EXACTLY);
        fallbackHost.measure(exactCardW, exactCardH);

        texture.measure(MeasureSpec.makeMeasureSpec(MAP_W, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(MAP_H, MeasureSpec.EXACTLY));
        phone.measure(MeasureSpec.makeMeasureSpec(phone.pictureW(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(phone.pictureH(), MeasureSpec.EXACTLY));

        int atMostW = MeasureSpec.makeMeasureSpec(measuredW, MeasureSpec.AT_MOST);
        int atMostH = MeasureSpec.makeMeasureSpec(measuredH, MeasureSpec.AT_MOST);
        note.measure(atMostW, atMostH);
        if (figures != null) {
            figures.measure(atMostW, atMostH);
        }
    }

    /** The map fills the card evenly; what does not fit is cut off. */
    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        int w = r - l;
        int h = b - t;
        fallbackHost.layout(0, 0, w, h);
        float scale = Math.max(w / (float) MAP_W, h / (float) MAP_H);
        texture.layout(0, 0, MAP_W, MAP_H);
        texture.setScaleX(scale);
        texture.setScaleY(scale);
        carMapX = (w - MAP_W * scale) / 2f;
        placeCarMap();
        float top = h * MARKER_IN_CARD - MARKER_Y * scale;
        texture.setTranslationY(Math.min(0f, Math.max(h - MAP_H * scale, top)));
        phone.place(w, h);
    }

    private void placeCarMap() {
        boolean hideCarTexture = !allowsCar() || (allowsPhone() && phone.isShowing());
        texture.setTranslationX(hideCarTexture ? -2f * MAP_W * texture.getScaleX() - getWidth() : carMapX);
    }

    // --- Phone's map --------------------------------------------------------------------------

    /** Whether a live map inside this view, or the view itself, shows the phone's map now. */
    public static boolean showsPhoneMap(View view) {
        if (view instanceof LiveMapView) {
            LiveMapView lmv = (LiveMapView) view;
            return lmv.allowsPhone() && lmv.phone.isShowing();
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (showsPhoneMap(group.getChildAt(i))) return true;
            }
        }
        return false;
    }

    @Override
    public void onPhoneMap(boolean showing) {
        placeCarMap();
        // The two maps can have different masks, and moving a view does not draw the card again.
        invalidate();
        // The car's map starts over when it is needed again.
        cancelRetry();
        retryCount = 0;
        tried = 0;
        updateFallbackVisibility();
        sync();
        notifyStateIfChanged();
    }

    @Override
    public void onPhoneMapNote(String text) {
        if (!allowsPhone()) {
            note.setVisibility(INVISIBLE);
            return;
        }
        if (text != null) note.setText(text);
        note.setVisibility(text != null ? VISIBLE : INVISIBLE);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        clipPath.reset();
        clipRect.set(0f, 0f, w, h);
        clipPath.addRoundRect(clipRect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        Bitmap mask = (allowsPhone() && phone.isShowing()) ? phoneMask : carMask;
        if (mask != null) {
            drawMasked(canvas, mask);
            return;
        }
        int save = canvas.save();
        if (cornerRadiusPx > 0f) canvas.clipPath(clipPath);
        else canvas.clipRect(clipRect);
        super.dispatchDraw(canvas);
        canvas.restoreToCount(save);
    }

    /** Draws the card off screen first, so that the mask only takes away from the card. */
    private void drawMasked(Canvas canvas, Bitmap mask) {
        int save = canvas.save();
        // Not the round clip: it costs more, and the mask can round the corners itself.
        canvas.clipRect(clipRect);
        canvas.saveLayer(clipRect, null, Canvas.ALL_SAVE_FLAG);
        super.dispatchDraw(canvas);
        // The maps are copied with whatever alpha their apps left in them, which does not matter on
        // a solid window but would here. This makes them solid and keeps their colors.
        if (isMapActive()) canvas.drawColor(Color.BLACK, PorterDuff.Mode.DST_OVER);
        canvas.drawBitmap(mask, null, clipRect, maskPaint);
        canvas.restoreToCount(save);
    }

    // --- Lifecycle --------------------------------------------------------------------------

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attachedToWindow = true;
        sync();
    }

    @Override
    protected void onDetachedFromWindow() {
        attachedToWindow = false;
        sync();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (phone != null) sync();
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
        surface = new Surface(st);
        surfaceW = width;
        surfaceH = height;
        applyCarColors();
        sync();
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
        surfaceW = width;
        surfaceH = height;
        if (link != null) link.resize(width, height);
    }

    @Override
    public boolean onSurfaceTextureDestroyed(final SurfaceTexture st) {
        final Surface old = surface;
        surface = null;
        sync();
        // The navigation app must be told to stop before the buffer goes away, and that message is
        // already queued on the worker. Free the surface behind it.
        worker().post(new Runnable() {
            @Override
            public void run() {
                if (old != null) old.release();
                st.release();
            }
        });
        return false;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {
        if (texture.meter != null) texture.meter.onDrawn(st);
        // Android 4.4 also reports an update, with no new picture, when a view becomes visible.
        if (link != null && link.offered && st.getTimestamp() != link.startTimestamp) updates++;
    }

    private void onMapVisible() {
        frameShown = true;
        stalePicture = true;
        carMapSeen = true;
        retryCount = 0;
        tried = 0;
        removeCallbacks(frameTimeout);
        reported = false;
        updateFallbackVisibility();
        invalidate();
        updatesSeen = 0;
        removeCallbacks(stallCheck);
        postDelayed(stallCheck, STALL_MS);
        prefs().edit().putInt(PREF_METHOD, method).apply();
        Log.i(TAG, "map visible via " + METHODS[method] + " " + surfaceW + "x" + surfaceH);
        notifyStateIfChanged();
    }

    /** Brightness range of the current picture, 0 for an empty surface. */
    private int readContrast() {
        contrast = 0;
        try {
            if (!texture.isAvailable()) return 0;
            if (probeBitmap == null) probeBitmap = Bitmap.createBitmap(PROBE_W, PROBE_H, Bitmap.Config.ARGB_8888);
            probeBitmap.eraseColor(0);
            texture.getBitmap(probeBitmap);
            int[] px = new int[PROBE_W * PROBE_H];
            probeBitmap.getPixels(px, 0, PROBE_W, 0, 0, PROBE_W, PROBE_H);
            int lo = 255;
            int hi = 0;
            for (int c : px) {
                int y = (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8;
                lo = Math.min(lo, y);
                hi = Math.max(hi, y);
            }
            contrast = Math.max(0, hi - lo);
        } catch (RuntimeException e) {
            Log.w(TAG, "map probe: " + e);
        }
        return contrast;
    }

    private SharedPreferences prefs() {
        return getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private void updateFallbackVisibility() {
        // NEVER use GONE: INVISIBLE preserves exact bounds without triggering parent relayout.
        fallbackHost.setVisibility(isMapActive() ? INVISIBLE : VISIBLE);
    }

    private void cover(String text) {
        if (fallbackText != null) {
            if (hasFallbackImage && !MapMeter.wanted()) {
                fallbackText.setText("");
                fallbackText.setBackgroundColor(Color.TRANSPARENT);
                fallbackText.setVisibility(INVISIBLE);
            } else {
                fallbackText.setBackgroundColor(hasFallbackImage ? 0xAA000000 : Color.TRANSPARENT);
                fallbackText.setText(text);
                fallbackText.setVisibility(VISIBLE);
            }
        }
        fallbackHost.setVisibility(VISIBLE);
    }

    private void notifyStateIfChanged() {
        String cur = getActiveSource();
        if (!cur.equals(lastReportedSource)) {
            lastReportedSource = cur;
            if (stateListener != null) {
                stateListener.onMapStateChanged();
            }
        }
    }

    /** What was tried and what came back, so a photo of the card is enough to diagnose it. */
    private String report() {
        StringBuilder sb = new StringBuilder(title);
        try {
            PackageInfo pi = getContext().getPackageManager().getPackageInfo(NAVI_PKG, 0);
            sb.append("\nnavi ").append(pi.versionName);
            ServiceInfo si = getContext().getPackageManager()
                    .getServiceInfo(new ComponentName(NAVI_PKG, NAVI_SERVICE), 0);
            sb.append(si.exported ? ", open" : ", closed");
            if (si.permission != null) sb.append(", needs ").append(si.permission);
        } catch (Exception e) {
            sb.append("\n").append(e.getClass().getSimpleName()).append(": ").append(e.getMessage());
        }
        if (getContext() instanceof Activity) {
            ComponentName front = ((Activity) getContext()).getIntent().getComponent();
            if (front == null || !HOME_CLASS.equals(front.getClassName())) {
                sb.append("\nstarted as ").append(front == null ? "?" : front.getClassName());
            }
        }
        sb.append(", ").append(surfaceW).append('x').append(surfaceH);
        for (int i = 0; i < METHODS.length; i++) {
            if (results[i] != null) sb.append('\n').append(METHODS[i]).append(": ").append(results[i]);
        }
        return sb.toString();
    }

    private void sync() {
        boolean onScreen = !released && !paused && attachedToWindow && isShown();
        phone.setWanted(onScreen && allowsPhone());
        measure(onScreen);
        boolean phoneActive = allowsPhone() && phone.isShowing();
        boolean wantCar = onScreen && allowsCar() && surface != null && !phoneActive;
        if (wantCar && link == null) {
            if (retryPending) return;
            // A reconnect keeps the last picture on screen until the first new one.
            frameShown = false;
            removeCallbacks(frameTimeout);
            postDelayed(frameTimeout, FRAME_TIMEOUT_MS);
            removeCallbacks(probe);
            postDelayed(probe, PROBE_INTERVAL_MS);
            updates = 0;
            link = new Link(METHODS[method], surface, surfaceW, surfaceH, texture.getSurfaceTexture().getTimestamp());
            link.open();
        } else if (!wantCar) {
            if (released || !attachedToWindow || !allowsCar()) cancelRetry();
            removeCallbacks(frameTimeout);
            removeCallbacks(probe);
            removeCallbacks(stallCheck);
            if (link != null) {
                link.close();
                link = null;
            }
            if (!allowsCar() && !phoneActive && !hasFallbackImage && fallbackText != null && !title.isEmpty()) {
                fallbackText.setText(title);
                fallbackText.setVisibility(VISIBLE);
            }
        }
        updateFallbackVisibility();
        notifyStateIfChanged();
    }

    private void onLinkFailed(Link failed, String why) {
        if (link != failed) return;
        Log.w(TAG, "map via " + METHODS[method] + ": " + why);
        results[method] = why.length() > 90 ? why.substring(0, 90) : why;
        link.close();
        link = null;
        frameShown = false;
        removeCallbacks(frameTimeout);
        removeCallbacks(probe);
        removeCallbacks(stallCheck);
        method = (method + 1) % METHODS.length;
        tried++;
        long delay;
        if (tried < METHODS.length) {
            if (!reported) cover("Looking for the map (" + (tried + 1) + " of " + METHODS.length + ")");
            delay = 300L;
        } else {
            cover(report());
            // Small enough for every line to fit the card when diagnostic text is visible.
            if (fallbackText != null && (!hasFallbackImage || MapMeter.wanted())) {
                fallbackText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 19f);
            }
            reported = true;
            tried = 0;
            delay = RETRY_DELAYS_MS[Math.min(retryCount, RETRY_DELAYS_MS.length - 1)];
            retryCount++;
        }
        // Start over with a fresh surface: the old one may still belong to the last attempt.
        stalePicture = false;
        carMapSeen = false;
        updateFallbackVisibility();
        notifyStateIfChanged();
        removeView(texture);
        addView(texture, 1);
        applyCarColors();
        cancelRetry();
        retryPending = true;
        postDelayed(retry, delay);
    }

    private void cancelRetry() {
        retryPending = false;
        removeCallbacks(retry);
    }

    private static String getSystemProperty(String key, String def) {
        try {
            Object val = Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class, String.class)
                    .invoke(null, key, def);
            return val instanceof String ? (String) val : def;
        } catch (Throwable ignored) {
            return def;
        }
    }

    private static synchronized Handler worker() {
        if (worker == null) {
            HandlerThread t = new HandlerThread("gen5w-live-map");
            t.start();
            worker = new Handler(t.getLooper());
        }
        return worker;
    }

    /** One connection to the navigation app, for one surface. Never reused after close(). */
    private final class Link implements ServiceConnection {
        private final Context app = getContext().getApplicationContext();
        private final String how;
        private final Surface target;
        private int width;
        private int height;
        private boolean bound;
        private boolean closed;
        private IBinder service;
        /** True once the navigation app accepted the surface. UI thread only. */
        boolean connected;
        volatile boolean accepted;
        /** The surface has been offered, so a new picture can only be the map. */
        volatile boolean offered;
        final long startTimestamp;
        /** Worker thread only. */
        private IBinder drawingInto;

        Link(String how, Surface target, int width, int height, long startTimestamp) {
            this.startTimestamp = startTimestamp;
            this.how = how;
            this.target = target;
            this.width = width;
            this.height = height;
        }

        private boolean stockCall() {
            return "home".equals(how);
        }

        void open() {
            boolean ok = false;
            String why = "navigation service not found";
            try {
                ok = app.bindService(new Intent().setComponent(new ComponentName(NAVI_PKG, NAVI_SERVICE)),
                        this, Context.BIND_AUTO_CREATE);
                bound = true;
            } catch (RuntimeException e) {
                why = e.toString();
            }
            if (!ok) failLater(why);
        }

        void resize(final int w, final int h) {
            width = w;
            height = h;
            if (!connected) return;
            worker().post(new Runnable() {
                @Override
                public void run() {
                    if (drawingInto == null) return;
                    try {
                        sendSize(drawingInto, w, h);
                    } catch (Exception e) {
                        failLater(e.toString());
                    }
                }
            });
        }

        void close() {
            if (closed) return;
            closed = true;
            connected = false;
            worker().post(new Runnable() {
                @Override
                public void run() {
                    IBinder b = drawingInto;
                    drawingInto = null;
                    if (b == null) return;
                    Parcel data = Parcel.obtain();
                    try {
                        data.writeInterfaceToken(NAVI_DESCRIPTOR);
                        if (stockCall()) {
                            data.writeString(HOME_PKG);
                            data.writeString(HOME_CLASS);
                            data.writeString("");
                            call(b, TX_DESTROYED_EX, data);
                        } else {
                            data.writeString(app.getPackageName());
                            call(b, TX_DESTROYED, data);
                        }
                    } catch (Exception e) {
                        Log.w(TAG, "map disconnect: " + e);
                    }
                }
            });
            if (bound) {
                bound = false;
                try {
                    app.unbindService(this);
                } catch (RuntimeException ignored) {
                }
            }
        }

        @Override
        public void onServiceConnected(ComponentName name, final IBinder binder) {
            if (closed) return;
            service = binder;
            final int w = width;
            final int h = height;
            worker().post(new Runnable() {
                @Override
                public void run() {
                    try {
                        String d = binder.getInterfaceDescriptor();
                        if (!NAVI_DESCRIPTOR.equals(d)) {
                            throw new IllegalStateException("unexpected service " + d);
                        }
                        if (!target.isValid()) {
                            throw new IllegalStateException("surface no longer valid");
                        }
                        // Set first: a call that fails half way must still be undone by close().
                        drawingInto = binder;
                        offered = true;
                        Parcel data = Parcel.obtain();
                        data.writeInterfaceToken(NAVI_DESCRIPTOR);
                        if (stockCall()) {
                            data.writeString(HOME_PKG);
                            data.writeString(HOME_CLASS);
                        }
                        data.writeInt(1);
                        target.writeToParcel(data, 0);
                        call(binder, stockCall() ? TX_CREATED_EX : TX_CREATED, data);
                        sendSize(binder, w, h);
                        accepted = true;
                        post(new Runnable() {
                            @Override
                            public void run() {
                                if (closed) return;
                                connected = true;
                                if (width != w || height != h) resize(width, height);
                            }
                        });
                    } catch (Exception e) {
                        failLater(e.toString());
                    }
                }
            });
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            if (closed || service == null) return;
            service = null;
            onLinkFailed(this, "navigation app stopped");
        }

        private void sendSize(IBinder b, int w, int h) throws Exception {
            Parcel data = Parcel.obtain();
            data.writeInterfaceToken(NAVI_DESCRIPTOR);
            data.writeString("");
            data.writeInt(stockCall() ? -1 : 0x3201); // values the stock Home screens pass
            data.writeInt(w);
            data.writeInt(h);
            call(b, TX_CHANGED, data);
        }

        private void call(IBinder b, int code, Parcel data) throws Exception {
            Parcel reply = Parcel.obtain();
            try {
                if (!b.transact(code, data, reply, 0)) {
                    throw new IllegalStateException("call " + code + " not supported");
                }
                reply.readException();
            } finally {
                data.recycle();
                reply.recycle();
            }
        }

        private void failLater(final String why) {
            LiveMapView.this.post(new Runnable() {
                @Override
                public void run() {
                    onLinkFailed(Link.this, why);
                }
            });
        }
    }
}
