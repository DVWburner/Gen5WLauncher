package android.view;

public class KeyEvent {
    public final int action, key;
    public KeyEvent(long down, long t, int a, int k, int repeat) {
        action = a;
        key = k;
    }
}
