package com.gen5w.launcher.render;

import android.content.Context;
import android.view.TextureView;

/**
 * Keeps the pictures on a page still while the pager slides it. Everything that would redraw a page
 * by itself asks active() first; the pager starts and ends the hold and never keeps it for long.
 */
final class SwipeHold {
    private static volatile Object owner;

    private SwipeHold() {
    }

    static boolean active() {
        return owner != null;
    }

    static void begin(Object by) {
        owner = by;
    }

    static void end(Object by) {
        if (owner == by) owner = null;
    }

    /** A live picture that keeps its last frame during a swipe. */
    static class LiveTexture extends TextureView {
        private boolean missed;
        /** Not null while the owner wants the pictures counted. */
        MapMeter meter;

        LiveTexture(Context context) {
            super(context);
        }

        /** Android 4.4 calls this for each new picture, after noting that there is one to fetch. */
        @Override
        public void invalidate() {
            if (meter != null) meter.onSent();
            if (active()) {
                if (!missed) {
                    missed = true;
                    postDelayed(catchUp, CHECK_MS);
                }
                return;
            }
            super.invalidate();
        }

        @Override
        protected void onDetachedFromWindow() {
            removeCallbacks(catchUp);
            missed = false;
            super.onDetachedFromWindow();
        }

        private static final long CHECK_MS = 50L;
        private final Runnable catchUp = new Runnable() {
            @Override
            public void run() {
                if (active()) {
                    postDelayed(this, CHECK_MS);
                    return;
                }
                missed = false;
                invalidate();
            }
        };
    }
}
