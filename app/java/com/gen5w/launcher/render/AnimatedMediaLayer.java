package com.gen5w.launcher.render;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Movie;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;

import com.gen5w.launcher.model.AnimSpeedSpec;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Shared animated media playback view for BOTH full-screen home backdrops and individual
 * animated tiles/panels.
 *
 * Supports:
 *  - "frames": JPEG/WebP/PNG frame sequence via 3-bitmap inBitmap ring (zero VPU/AudioFocus use!)
 *  - "gif":    Native Android Movie animated GIF rasterized via software canvas (safe on KitKat GLES20Canvas)
 *  - "video":  Silent muted MP4/WebM TextureView playback with automatic fallback to poster/frames
 */
public final class AnimatedMediaLayer extends FrameLayout {
    public enum Kind {
        NONE,
        FRAMES,
        GIF,
        VIDEO
    }

    private Kind kind = Kind.NONE;
    private AssetResolver assets;
    private int dimAlpha = 0;
    private float cornerRadiusPx = 0f;
    private boolean externalPaused = false;

    // Frame sequence state (3-buffer ring off UI thread so GLES20DisplayList never races inBitmap)
    private static final int MAX_FRAME_CACHE_BYTES = 4 * 1024 * 1024; // 4 MB cap per layer (KitKat Dalvik OOM guard)
    private final List<String> frameRefs = new ArrayList<String>();
    /** Packed frame bytes cached up to MAX_FRAME_CACHE_BYTES; larger animations stream cleanly from disk. */
    private byte[][] frameBytes;
    private int frameFps = 16;
    private boolean preferRgb565 = true;
    private volatile Thread decodeThread;
    private volatile Bitmap frontBitmap;
    private final Object bitmapLock = new Object();
    private final Object frameWaitLock = new Object();
    private volatile long dynamicFrameDelayMs = -1L; // -1 = static frameFps, 0 = paused on current frame, >0 = explicit delay ms
    private volatile int currentFrameIndex = 0;
    private final Paint drawPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint shaderPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect dstRect = new Rect();
    private final RectF boundsRect = new RectF();
    private final Matrix shaderMatrix = new Matrix();
    private Bitmap shaderSourceBmp;
    private BitmapShader cachedBmpShader;

    // Native Movie (GIF) state — drawn through software Bitmap to prevent KitKat GLES20Canvas native crash
    private Movie gifMovie;
    private long gifStartMs = 0L;
    private Bitmap gifSoftBitmap;
    private Canvas gifSoftCanvas;

    // Optional Video (silent TextureView) state
    private String videoRef = "";
    private Bitmap posterFallback;
    private TextureView textureView;
    private MediaPlayer mediaPlayer;
    private Surface videoSurface;
    private boolean videoPrepared = false;
    private int videoWidth = 0;
    private int videoHeight = 0;

    public AnimatedMediaLayer(Context context) {
        super(context);
        setWillNotDraw(false);
    }

    public void setCornerRadiusPx(float radiusPx) {
        float clamped = Math.max(0f, radiusPx);
        if (Math.abs(this.cornerRadiusPx - clamped) > 0.1f) {
            this.cornerRadiusPx = clamped;
            invalidate();
        }
    }

    public void setExternalPaused(boolean paused) {
        if (this.externalPaused == paused) {
            return;
        }
        this.externalPaused = paused;
        syncPlaybackState();
    }

    /**
     * Dynamically adjusts frame-sequence playback rate without reallocating bitmaps or
     * restarting the decode worker. Effective FPS &lt;= 0.05 pauses cleanly on the current
     * frame; frame-delay changes smaller than 2 ms are skipped to avoid scheduling churn.
     */
    public void setDynamicFps(float fps) {
        if (Float.isNaN(fps) || fps < 0f) {
            clearDynamicFps();
            return;
        }
        long nextDelay = AnimSpeedSpec.fpsToDelayMs(fps);
        synchronized (frameWaitLock) {
            if (!AnimSpeedSpec.shouldUpdateFrameDelay(dynamicFrameDelayMs, nextDelay)) {
                return;
            }
            dynamicFrameDelayMs = nextDelay;
            frameWaitLock.notifyAll();
        }
    }

    /** Reverts frame-sequence playback to its static configured FPS. */
    public void clearDynamicFps() {
        synchronized (frameWaitLock) {
            if (dynamicFrameDelayMs < 0L) {
                return;
            }
            dynamicFrameDelayMs = -1L;
            frameWaitLock.notifyAll();
        }
    }

    private long resolveActiveFrameDelayMs() {
        long dyn = dynamicFrameDelayMs;
        if (dyn >= 0L) {
            return dyn;
        }
        return Math.max(AnimSpeedSpec.MIN_FRAME_DELAY_MS, Math.round(1000.0 / Math.max(1, frameFps)));
    }

    public void clear() {
        stopPlayback();
        kind = Kind.NONE;
        frameRefs.clear();
        frameBytes = null;
        currentFrameIndex = 0;
        synchronized (frameWaitLock) {
            dynamicFrameDelayMs = -1L;
        }
        gifMovie = null;
        gifSoftCanvas = null;
        gifSoftBitmap = null;
        videoRef = "";
        posterFallback = null;
        shaderSourceBmp = null;
        cachedBmpShader = null;
        shaderPaint.setShader(null);
        synchronized (bitmapLock) {
            frontBitmap = null;
        }
        removeAllViews();
        invalidate();
    }

    public void setFrames(AssetResolver resolver, String refOrDir, int fpsOverride, boolean opaqueRgb565, int dimAlpha) {
        clear();
        if (resolver == null || refOrDir == null || refOrDir.trim().isEmpty()) {
            return;
        }
        this.assets = resolver;
        this.preferRgb565 = opaqueRgb565;
        this.dimAlpha = Math.max(0, Math.min(240, dimAlpha));
        this.dimPaint.setColor((this.dimAlpha << 24) | 0x060B12);

        String clean = refOrDir.trim().replaceAll("^/+|/+$", "");
        int fps = fpsOverride > 0 ? fpsOverride : 16;

        try {
            String manifestRef = clean.endsWith(".json") ? clean : (clean + "/frames.json");
            String baseDir = clean.endsWith(".json") ? clean.substring(0, Math.max(0, clean.lastIndexOf('/'))) : clean;
            String manifest = resolver.readTextAsset(manifestRef);
            if (manifest != null) {
                JSONObject j = new JSONObject(manifest);
                fps = Math.max(1, Math.min(30, j.optInt("fps", fps)));
                JSONArray arr = j.optJSONArray("frames");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        String f = arr.optString(i, "").trim();
                        if (!f.isEmpty()) {
                            frameRefs.add(baseDir.isEmpty() ? f : (baseDir + "/" + f));
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        if (frameRefs.isEmpty()) {
            frameRefs.addAll(resolver.listImageFrames(clean));
        }
        if (frameRefs.isEmpty()) {
            return;
        }
        this.frameFps = Math.max(1, Math.min(30, fps));
        this.frameBytes = new byte[frameRefs.size()][];
        this.kind = Kind.FRAMES;
        syncPlaybackState();
    }

    public void setGif(AssetResolver resolver, String gifAsset, int dimAlpha) {
        clear();
        if (resolver == null || gifAsset == null || gifAsset.trim().isEmpty()) {
            return;
        }
        this.assets = resolver;
        this.dimAlpha = Math.max(0, Math.min(240, dimAlpha));
        this.dimPaint.setColor((this.dimAlpha << 24) | 0x060B12);
        try {
            byte[] data = resolver.readAssetBytes(gifAsset.trim());
            if (data != null && data.length > 0) {
                Movie m = Movie.decodeByteArray(data, 0, data.length);
                if (m != null && m.width() > 0 && m.height() > 0
                        && m.width() <= 1920 && m.height() <= 1080) {
                    this.gifMovie = m;
                    this.gifStartMs = SystemClock.uptimeMillis();
                    this.kind = Kind.GIF;
                    syncPlaybackState();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public void setVideo(AssetResolver resolver, String videoAsset, String posterAsset, int dimAlpha) {
        clear();
        if (resolver == null || videoAsset == null || videoAsset.trim().isEmpty()) {
            return;
        }
        this.assets = resolver;
        this.videoRef = videoAsset.trim();
        this.posterFallback = (posterAsset != null && !posterAsset.isEmpty()) ? resolver.loadBitmap(posterAsset) : null;
        this.dimAlpha = Math.max(0, Math.min(240, dimAlpha));
        this.dimPaint.setColor((this.dimAlpha << 24) | 0x060B12);
        this.kind = Kind.VIDEO;

        textureView = new TextureView(getContext());
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                videoSurface = new Surface(surface);
                startMediaPlayer();
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                applyVideoCropTransform(width, height);
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                releaseMediaPlayer();
                videoSurface = null;
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture surface) {
            }
        });
        addView(textureView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
        syncPlaybackState();
    }

    public static boolean isGifAsset(String ref) {
        return ref != null && ref.toLowerCase(Locale.US).trim().endsWith(".gif");
    }

    public static boolean isVideoAsset(String ref) {
        if (ref == null) return false;
        String low = ref.toLowerCase(Locale.US).trim();
        return low.endsWith(".mp4") || low.endsWith(".m4v") || low.endsWith(".webm");
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        syncPlaybackState(visibility == VISIBLE && getWindowToken() != null && isShown());
    }

    /** Also called when a parent is shown or hidden, which is how visibleWhen rules hide a widget. */
    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (kind != null) syncPlaybackState();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncPlaybackState();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopPlayback();
        super.onDetachedFromWindow();
    }

    private void syncPlaybackState() {
        boolean visible = !externalPaused
                && getWindowVisibility() == VISIBLE
                && isShown()
                && getWindowToken() != null;
        syncPlaybackState(visible);
    }

    private void syncPlaybackState(boolean visible) {
        if (!visible || externalPaused || kind == Kind.NONE) {
            stopPlayback();
            return;
        }
        if (kind == Kind.FRAMES) {
            startFrameWorker();
        } else if (kind == Kind.GIF) {
            postInvalidateOnAnimation();
        } else if (kind == Kind.VIDEO && videoSurface != null && mediaPlayer == null) {
            startMediaPlayer();
        }
    }

    private void stopPlayback() {
        Thread worker = decodeThread;
        decodeThread = null;
        synchronized (frameWaitLock) {
            frameWaitLock.notifyAll();
        }
        if (worker != null) worker.interrupt();
        releaseMediaPlayer();
    }

    private void startFrameWorker() {
        if (decodeThread != null || frameRefs.isEmpty()) {
            return;
        }
        final String[] refs = frameRefs.toArray(new String[0]);
        final byte[][] packed = frameBytes;
        decodeThread = new Thread(new Runnable() {
            @Override
            public void run() {
                Bitmap[] pool = new Bitmap[3];
                int poolSlot = 0;
                byte[] tempStorage = new byte[16 * 1024];
                int index = refs.length > 0 ? (currentFrameIndex % refs.length) : 0;
                if (index < 0) index = 0;
                int cachedBytes = 0;
                if (packed != null) {
                    for (int i = 0; i < packed.length; i++) {
                        if (packed[i] != null) {
                            cachedBytes += packed[i].length;
                        }
                    }
                }
                boolean hasShownFrame;
                synchronized (bitmapLock) {
                    hasShownFrame = (frontBitmap != null && !frontBitmap.isRecycled());
                }
                long lastFrameStartMs = 0L;
                while (decodeThread == Thread.currentThread() && !Thread.currentThread().isInterrupted()) {
                    if (SwipeHold.active()) {
                        try {
                            Thread.sleep(20L);
                        } catch (InterruptedException ignored) {
                            break;
                        }
                        continue;
                    }
                    if (hasShownFrame) {
                        boolean waitedOnce = false;
                        synchronized (frameWaitLock) {
                            while (decodeThread == Thread.currentThread() && !Thread.currentThread().isInterrupted()) {
                                long delayMs = resolveActiveFrameDelayMs();
                                if (delayMs == 0L) {
                                    try {
                                        frameWaitLock.wait();
                                    } catch (InterruptedException ignored) {
                                        Thread.currentThread().interrupt();
                                        break;
                                    }
                                    waitedOnce = true;
                                    continue;
                                }
                                if (lastFrameStartMs == 0L) {
                                    break;
                                }
                                long elapsed = SystemClock.uptimeMillis() - lastFrameStartMs;
                                long remaining = delayMs - elapsed;
                                if (remaining <= 0L) {
                                    if (!waitedOnce) {
                                        try {
                                            frameWaitLock.wait(8L);
                                        } catch (InterruptedException ignored) {
                                            Thread.currentThread().interrupt();
                                            break;
                                        }
                                    }
                                    break;
                                }
                                long waitMs = waitedOnce ? remaining : Math.max(8L, remaining);
                                try {
                                    frameWaitLock.wait(waitMs);
                                } catch (InterruptedException ignored) {
                                    Thread.currentThread().interrupt();
                                    break;
                                }
                                waitedOnce = true;
                            }
                        }
                        if (decodeThread != Thread.currentThread() || Thread.currentThread().isInterrupted()) {
                            break;
                        }
                        if (SwipeHold.active()) {
                            continue;
                        }
                    }

                    long start = SystemClock.uptimeMillis();
                    byte[] frameData = (packed != null && index < packed.length) ? packed[index] : null;
                    if (frameData == null) {
                        frameData = readFrame(refs[index]);
                        if (frameData != null && frameData.length > 0
                                && packed != null && index < packed.length
                                && cachedBytes + frameData.length <= MAX_FRAME_CACHE_BYTES) {
                            packed[index] = frameData;
                            cachedBytes += frameData.length;
                        }
                    }
                    Bitmap candidate = pool[poolSlot];
                    synchronized (bitmapLock) {
                        if (candidate == frontBitmap) {
                            candidate = null;
                        }
                    }
                    Bitmap decoded = decodeFrame(frameData, candidate, tempStorage);
                    if (decoded != null) {
                        pool[poolSlot] = decoded;
                        poolSlot = (poolSlot + 1) % pool.length;
                        synchronized (bitmapLock) {
                            frontBitmap = decoded;
                        }
                        hasShownFrame = true;
                        postInvalidate();
                    }
                    index = (index + 1) % refs.length;
                    currentFrameIndex = index;
                    lastFrameStartMs = start;

                    if (!hasShownFrame) {
                        long fallbackDelay = resolveActiveFrameDelayMs();
                        if (fallbackDelay <= 0L) {
                            fallbackDelay = Math.max(AnimSpeedSpec.MIN_FRAME_DELAY_MS, 1000L / Math.max(1, frameFps));
                        }
                        try {
                            Thread.sleep(fallbackDelay);
                        } catch (InterruptedException ignored) {
                            break;
                        }
                    }
                }
            }
        }, "gen5w-anim-frames");
        decodeThread.setDaemon(true);
        decodeThread.start();
    }

    private byte[] readFrame(String ref) {
        AssetResolver from = assets;
        try {
            return from == null ? null : from.readAssetBytes(ref);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private Bitmap decodeFrame(byte[] bytes, Bitmap reusable, byte[] tempStorage) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inMutable = true;
            opts.inSampleSize = 1;
            opts.inTempStorage = tempStorage;
            opts.inPreferredConfig = preferRgb565 ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
            if (reusable != null && !reusable.isRecycled()) {
                opts.inBitmap = reusable;
                try {
                    return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
                } catch (IllegalArgumentException ignored) {
                    opts.inBitmap = null;
                }
            }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void startMediaPlayer() {
        if (mediaPlayer != null || videoSurface == null || videoRef.isEmpty() || assets == null) {
            return;
        }
        try {
            final MediaPlayer mp = new MediaPlayer();
            mp.setSurface(videoSurface);
            mp.setVolume(0f, 0f);
            mp.setLooping(true);
            File ext = assets.resolveExternalFile(videoRef);
            if (ext != null) {
                mp.setDataSource(ext.getAbsolutePath());
            } else {
                AssetFileDescriptor afd = assets.openAssetFd(videoRef);
                if (afd == null) {
                    mp.release();
                    return;
                }
                try {
                    mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                } finally {
                    afd.close();
                }
            }
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer ready) {
                    videoPrepared = true;
                    videoWidth = ready.getVideoWidth();
                    videoHeight = ready.getVideoHeight();
                    if (textureView != null) {
                        applyVideoCropTransform(textureView.getWidth(), textureView.getHeight());
                    }
                    ready.start();
                }
            });
            mp.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
                @Override
                public void onVideoSizeChanged(MediaPlayer m, int w, int h) {
                    videoWidth = w;
                    videoHeight = h;
                    if (textureView != null) {
                        applyVideoCropTransform(textureView.getWidth(), textureView.getHeight());
                    }
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer m, int what, int extra) {
                    releaseMediaPlayer();
                    invalidate();
                    return true;
                }
            });
            mediaPlayer = mp;
            mp.prepareAsync();
        } catch (Throwable ignored) {
            releaseMediaPlayer();
        }
    }

    private void releaseMediaPlayer() {
        videoPrepared = false;
        MediaPlayer mp = mediaPlayer;
        mediaPlayer = null;
        if (mp != null) {
            try {
                if (mp.isPlaying()) mp.stop();
            } catch (Throwable ignored) {
            }
            try {
                mp.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private void applyVideoCropTransform(int vw, int vh) {
        if (textureView == null || vw <= 0 || vh <= 0 || videoWidth <= 0 || videoHeight <= 0) {
            return;
        }
        float sx = (float) vw / videoWidth;
        float sy = (float) vh / videoHeight;
        float maxScale = Math.max(sx, sy);
        float scaleX = (videoWidth * maxScale) / vw;
        float scaleY = (videoHeight * maxScale) / vh;
        Matrix m = new Matrix();
        m.setScale(scaleX, scaleY, vw * 0.5f, vh * 0.5f);
        textureView.setTransform(m);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            super.dispatchDraw(canvas);
            return;
        }
        if (kind == Kind.FRAMES) {
            Bitmap bmp;
            synchronized (bitmapLock) {
                bmp = frontBitmap;
            }
            if (bmp != null && !bmp.isRecycled()) {
                drawCenterCrop(canvas, w, h, bmp, false);
            }
        } else if (kind == Kind.GIF && gifMovie != null) {
            int mw = gifMovie.width();
            int mh = gifMovie.height();
            if (mw > 0 && mh > 0) {
                if (gifSoftBitmap == null || gifSoftBitmap.getWidth() != mw || gifSoftBitmap.getHeight() != mh) {
                    gifSoftBitmap = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888);
                    gifSoftCanvas = new Canvas(gifSoftBitmap);
                }
                int dur = gifMovie.duration();
                if (dur <= 0) dur = 1000;
                int relTime = (int) ((SystemClock.uptimeMillis() - gifStartMs) % dur);
                gifMovie.setTime(relTime);
                gifSoftCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
                gifMovie.draw(gifSoftCanvas, 0f, 0f);
                drawCenterCrop(canvas, w, h, gifSoftBitmap, true);
                if (!externalPaused && getWindowVisibility() == VISIBLE && isShown()) {
                    postInvalidateOnAnimation();
                }
            }
        } else if (kind == Kind.VIDEO && !videoPrepared && posterFallback != null) {
            drawCenterCrop(canvas, w, h, posterFallback, false);
        }

        super.dispatchDraw(canvas);

        if (dimAlpha > 0) {
            boundsRect.set(0f, 0f, w, h);
            if (cornerRadiusPx > 0.5f) {
                canvas.drawRoundRect(boundsRect, cornerRadiusPx, cornerRadiusPx, dimPaint);
            } else {
                canvas.drawRect(boundsRect, dimPaint);
            }
        }
    }

    private void drawCenterCrop(Canvas canvas, int vw, int vh, Bitmap bmp, boolean mutableInPlace) {
        float scale = Math.max((float) vw / bmp.getWidth(), (float) vh / bmp.getHeight());
        float dw = bmp.getWidth() * scale;
        float dh = bmp.getHeight() * scale;
        float left = (vw - dw) * 0.5f;
        float top = (vh - dh) * 0.5f;
        if (cornerRadiusPx > 0.5f) {
            if (mutableInPlace || shaderSourceBmp != bmp || cachedBmpShader == null) {
                shaderSourceBmp = bmp;
                cachedBmpShader = new BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            }
            shaderMatrix.setScale(scale, scale);
            shaderMatrix.postTranslate(left, top);
            cachedBmpShader.setLocalMatrix(shaderMatrix);
            shaderPaint.setShader(cachedBmpShader);
            boundsRect.set(0f, 0f, vw, vh);
            canvas.drawRoundRect(boundsRect, cornerRadiusPx, cornerRadiusPx, shaderPaint);
            shaderPaint.setShader(null);
        } else {
            dstRect.set(Math.round(left), Math.round(top), Math.round(left + dw), Math.round(top + dh));
            canvas.drawBitmap(bmp, null, dstRect, drawPaint);
        }
    }
}
