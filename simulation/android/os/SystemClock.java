package android.os;

public class SystemClock {
    public static volatile long now = 5000L;
    public static long uptimeMillis() { return now; }
    public static long elapsedRealtime() { return now; }
}
