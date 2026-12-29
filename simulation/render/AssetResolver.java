package com.gen5w.launcher.render;

import android.graphics.Bitmap;

public class AssetResolver {
    public static Bitmap decodeBitmapBounded(byte[] b, int w, int h) {
        if (b.length < 2 || b[0] == 0) {
            return null;
        }
        return Bitmap.createBitmap(b[0], b[1], Bitmap.Config.ARGB_8888);
    }
}
