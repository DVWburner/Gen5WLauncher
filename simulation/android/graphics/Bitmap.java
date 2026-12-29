package android.graphics;

public class Bitmap {
    public enum Config { ARGB_8888 }

    private int w, h;
    public boolean recycled;

    public static Bitmap createBitmap(int w, int h, Config c) {
        Bitmap b = new Bitmap();
        b.w = w;
        b.h = h;
        return b;
    }

    public int getWidth() { return w; }
    public int getHeight() { return h; }
    public int getByteCount() { return w * h * 4; }
    public boolean isRecycled() { return recycled; }
}
