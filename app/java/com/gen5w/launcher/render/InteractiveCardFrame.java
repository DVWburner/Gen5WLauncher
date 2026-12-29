package com.gen5w.launcher.render;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;

import com.gen5w.launcher.ipc.TelemetryModel;
import com.gen5w.launcher.model.AnimSpeedSpec;
import com.gen5w.launcher.model.AnimationSpec;
import com.gen5w.launcher.model.WidgetStyle;

import java.util.Collections;
import java.util.Map;

/**
 * Interactive card/panel host supporting gradient backgrounds, static bitmap fills,
 * animated tile frame loops / GIFs, and subtle border glow or diagonal shimmer animations.
 */
public final class InteractiveCardFrame extends FrameLayout {
    private Bitmap bgBitmap;
    private BitmapShader bgBitmapShader;
    private String currentBgBitmapRef = "";
    private String currentBgAnimRef = "";
    private final Matrix bgMatrix = new Matrix();
    private final Rect bgDstRect = new Rect();
    private AnimatedMediaLayer animLayer;
    private AnimSpeedSpec fallbackAnimSpeed;
    private AnimSpeedSpec activeAnimSpeed;
    private int activeStaticFps = 15;
    private TelemetryModel.Snapshot lastSnapshot = TelemetryModel.Snapshot.EMPTY;
    private boolean lastPreferMph = false;
    private boolean shimmerEnabled = false;
    private boolean glowEnabled = false;
    private boolean externalPaused = false;
    private float animSpeed = 1.0f;
    private int glowColor = 0xFF38BDF8;
    private int dimAlpha = 80;

    private float phase = 0f;
    private ValueAnimator fxAnimator;
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint fxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix shimmerMatrix = new Matrix();
    private final LinearGradient shimmerShader = new LinearGradient(
            -140f, 0f, 140f, 1f,
            new int[] { 0x00FFFFFF, 0x22FFFFFF, 0x00FFFFFF },
            null, Shader.TileMode.CLAMP);
    private final RectF cardRect = new RectF();
    private float cornerRadiusPx = 20f;

    public InteractiveCardFrame(Context context) {
        super(context);
        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeWidth(3f);
    }

    public void configureVisualEffects(WidgetStyle style, AnimationSpec anim, AssetResolver assets, float scaledRadiusPx) {
        configureVisualEffects(style, anim, null, assets, scaledRadiusPx);
    }

    public void configureVisualEffects(
            WidgetStyle style,
            AnimationSpec anim,
            AnimSpeedSpec fallbackSpeed,
            AssetResolver assets,
            float scaledRadiusPx) {
        this.cornerRadiusPx = scaledRadiusPx;
        String effect = (anim != null && anim.idleEffect != null) ? anim.idleEffect : "none";
        this.shimmerEnabled = "shimmer".equals(effect);
        this.glowEnabled = "glow".equals(effect) || "border_glow".equals(effect) || "ev_reactive".equals(effect);
        this.animSpeed = anim != null ? anim.idleSpeed : 1.0f;
        this.fallbackAnimSpeed = fallbackSpeed;
        this.glowColor = style != null ? style.accentColor : 0xFF38BDF8;
        this.dimAlpha = style != null ? style.bgDimAlpha : 85;
        this.bgBitmap = null;
        this.bgBitmapShader = null;
        this.currentBgBitmapRef = "";
        this.currentBgAnimRef = "";

        applyBackgroundMedia(style, assets);

        if (shimmerEnabled || glowEnabled || bgBitmap != null) {
            setWillNotDraw(false);
        }
        syncAnimator();
    }

    /** Updates day/night style overrides (glow color, dim alpha, bgBitmapAsset, bgAnimAsset) strictly in place. */
    public void applyDayStyle(WidgetStyle style, AssetResolver assets) {
        applyDayStyle(style, assets, true);
    }

    public void applyDayStyle(WidgetStyle style, AssetResolver assets, boolean updateGlowColor) {
        if (style == null) {
            return;
        }
        if (updateGlowColor) {
            this.glowColor = style.accentColor;
        }
        int nextDim = style.bgDimAlpha;
        String nextAnim = style.bgAnimAsset == null ? "" : style.bgAnimAsset.trim();
        String nextBmp = style.bgBitmapAsset == null ? "" : style.bgBitmapAsset.trim();
        String prevBmp = this.currentBgBitmapRef;
        boolean dimChanged = (this.dimAlpha != nextDim);
        boolean mediaChanged = !nextAnim.equals(this.currentBgAnimRef)
                || !nextBmp.equals(this.currentBgBitmapRef)
                || (dimChanged && !nextAnim.isEmpty());
        this.dimAlpha = nextDim;

        if (mediaChanged) {
            applyBackgroundMedia(style, assets);
            if (assets != null && !prevBmp.isEmpty() && !prevBmp.equals(this.currentBgBitmapRef)) {
                assets.forget(prevBmp);
            }
        } else {
            updateActiveAnimSpeed(style);
            applySpeedLinkedFps(lastSnapshot, lastPreferMph);
        }
        if (shimmerEnabled || glowEnabled || bgBitmap != null) {
            setWillNotDraw(false);
        }
        invalidate();
    }

    private void applyBackgroundMedia(WidgetStyle style, AssetResolver assets) {
        String animRef = (style != null && style.bgAnimAsset != null) ? style.bgAnimAsset.trim() : "";
        String bmpRef = (style != null && style.bgBitmapAsset != null) ? style.bgBitmapAsset.trim() : "";
        this.currentBgAnimRef = animRef;
        this.currentBgBitmapRef = bmpRef;
        updateActiveAnimSpeed(style);

        if (style != null && assets != null && !animRef.isEmpty()) {
            this.bgBitmap = null;
            this.bgBitmapShader = null;
            ensureAnimLayer();
            animLayer.setVisibility(VISIBLE);
            animLayer.setCornerRadiusPx(cornerRadiusPx);
            animLayer.setExternalPaused(externalPaused);
            if (AnimatedMediaLayer.isGifAsset(animRef)) {
                animLayer.setGif(assets, animRef, dimAlpha);
            } else if (AnimatedMediaLayer.isVideoAsset(animRef)) {
                animLayer.setVideo(assets, animRef, bmpRef, dimAlpha);
            } else {
                animLayer.setFrames(assets, animRef, style.bgAnimFps, true, dimAlpha);
                applySpeedLinkedFps(lastSnapshot, lastPreferMph);
            }
        } else {
            if (animLayer != null) {
                animLayer.clear();
                animLayer.setVisibility(GONE);
            }
            if (style != null && assets != null && !bmpRef.isEmpty()) {
                this.bgBitmap = assets.loadBitmap(bmpRef);
                this.bgBitmapShader = this.bgBitmap != null
                        ? new BitmapShader(this.bgBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                        : null;
            } else {
                this.bgBitmap = null;
                this.bgBitmapShader = null;
            }
        }
    }

    private void updateActiveAnimSpeed(WidgetStyle style) {
        this.activeStaticFps = style != null ? style.bgAnimFps : 15;
        if (style != null && style.animSpeed != null && style.animSpeed.hasSpeedKey()) {
            this.activeAnimSpeed = style.animSpeed;
        } else {
            this.activeAnimSpeed = fallbackAnimSpeed;
        }
    }

    public void updateTelemetry(TelemetryModel.Snapshot snapshot, boolean preferMph) {
        this.lastSnapshot = snapshot != null ? snapshot : TelemetryModel.Snapshot.EMPTY;
        this.lastPreferMph = preferMph;
        applySpeedLinkedFps(this.lastSnapshot, preferMph);
    }

    private void applySpeedLinkedFps(TelemetryModel.Snapshot snapshot, boolean preferMph) {
        if (animLayer == null || animLayer.getVisibility() != VISIBLE || currentBgAnimRef.isEmpty()) {
            return;
        }
        if (AnimatedMediaLayer.isGifAsset(currentBgAnimRef) || AnimatedMediaLayer.isVideoAsset(currentBgAnimRef)) {
            return;
        }
        if (activeAnimSpeed != null && activeAnimSpeed.isActive()) {
            Map<String, String> values = snapshot != null ? snapshot.allValues : Collections.<String, String>emptyMap();
            float effFps = activeAnimSpeed.evaluateFps(values, preferMph, (float) activeStaticFps);
            animLayer.setDynamicFps(effFps);
        } else {
            animLayer.clearDynamicFps();
        }
    }

    public void setExternalPaused(boolean paused) {
        if (this.externalPaused == paused) {
            return;
        }
        this.externalPaused = paused;
        if (animLayer != null) {
            animLayer.setExternalPaused(paused);
        }
        syncAnimator();
    }

    private void ensureAnimLayer() {
        if (animLayer == null) {
            animLayer = new AnimatedMediaLayer(getContext());
            addView(animLayer, 0, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }
    }

    public void setDynamicGlowColor(int color) {
        if (this.glowColor == color) {
            return;
        }
        this.glowColor = color;
        invalidate();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        syncAnimator(visibility == VISIBLE && getWindowToken() != null && isShown());
    }

    /** Also called when an ancestor panel changes visibility (e.g. visibleWhen rules). */
    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        syncAnimator();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncAnimator();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimator();
        super.onDetachedFromWindow();
    }

    private void syncAnimator() {
        syncAnimator(!externalPaused
                && getWindowVisibility() == VISIBLE
                && isShown()
                && getWindowToken() != null);
    }

    private void syncAnimator(boolean visible) {
        if (!visible || externalPaused || (!shimmerEnabled && !glowEnabled)) {
            stopAnimator();
            return;
        }
        if (fxAnimator != null) {
            return;
        }
        long dur = (long) Math.max(900f, 3200f / Math.max(0.2f, animSpeed));
        fxAnimator = ValueAnimator.ofFloat(0f, 1f);
        fxAnimator.setDuration(dur);
        fxAnimator.setRepeatCount(ValueAnimator.INFINITE);
        fxAnimator.setInterpolator(new LinearInterpolator());
        fxAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                if (SwipeHold.active()) return;
                phase = ((Float) animation.getAnimatedValue()).floatValue();
                invalidate();
            }
        });
        fxAnimator.start();
    }

    private void stopAnimator() {
        if (fxAnimator != null) {
            fxAnimator.cancel();
            fxAnimator = null;
        }
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w > 0 && h > 0 && bgBitmap != null && !bgBitmap.isRecycled()) {
            float scale = Math.max((float) w / bgBitmap.getWidth(), (float) h / bgBitmap.getHeight());
            float dw = bgBitmap.getWidth() * scale;
            float dh = bgBitmap.getHeight() * scale;
            float left = (w - dw) * 0.5f;
            float top = (h - dh) * 0.5f;
            cardRect.set(0f, 0f, w, h);
            if (cornerRadiusPx > 0.5f && bgBitmapShader != null) {
                bgMatrix.setScale(scale, scale);
                bgMatrix.postTranslate(left, top);
                bgBitmapShader.setLocalMatrix(bgMatrix);
                bmpPaint.setShader(bgBitmapShader);
                canvas.drawRoundRect(cardRect, cornerRadiusPx, cornerRadiusPx, bmpPaint);
                bmpPaint.setShader(null);
            } else {
                bgDstRect.set(Math.round(left), Math.round(top), Math.round(left + dw), Math.round(top + dh));
                canvas.drawBitmap(bgBitmap, null, bgDstRect, bmpPaint);
            }
            if (dimAlpha > 0) {
                fxPaint.setShader(null);
                fxPaint.setColor((dimAlpha << 24) | 0x060B12);
                canvas.drawRoundRect(cardRect, cornerRadiusPx, cornerRadiusPx, fxPaint);
            }
        }

        super.dispatchDraw(canvas);

        if (w <= 0 || h <= 0) {
            return;
        }
        if (shimmerEnabled) {
            cardRect.set(0f, 0f, w, h);
            float x = -w * 0.4f + (w * 1.8f) * phase;
            shimmerMatrix.setScale(1f, Math.max(1f, h * 0.7f));
            shimmerMatrix.postTranslate(x, 0f);
            shimmerShader.setLocalMatrix(shimmerMatrix);
            fxPaint.setShader(shimmerShader);
            canvas.drawRoundRect(cardRect, cornerRadiusPx, cornerRadiusPx, fxPaint);
            fxPaint.setShader(null);
        }
        if (glowEnabled) {
            cardRect.set(2f, 2f, w - 2f, h - 2f);
            float pulse = 0.35f + 0.65f * (float) (0.5 + 0.5 * Math.sin(phase * Math.PI * 2.0));
            int alpha = Math.round(pulse * 120f);
            glowPaint.setColor((glowColor & 0x00FFFFFF) | (alpha << 24));
            canvas.drawRoundRect(cardRect, cornerRadiusPx, cornerRadiusPx, glowPaint);
        }
    }
}
