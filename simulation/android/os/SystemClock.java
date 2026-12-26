package android.os;
public class SystemClock { public static long uptimeMillis(){return elapsedRealtime();} public static long elapsedRealtime(){return System.nanoTime()/1000000L;} }
