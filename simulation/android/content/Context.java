package android.content;

public class Context {
    public static final String AUDIO_SERVICE = "audio";
    public static final int BIND_AUTO_CREATE = 1;
    public static boolean radioGranted = true;
    private final ContentResolver resolver = new ContentResolver();

    public int checkCallingOrSelfPermission(String permission) {
        return radioGranted && "com.hkmc.permission.ACCESS_RADIO".equals(permission) ? 0 : -1;
    }

    public Object getSystemService(String name) {
        return "audio".equals(name) ? new android.media.AudioManager() : null;
    }

    public Context getApplicationContext() {
        return this;
    }

    public ContentResolver getContentResolver() {
        return resolver;
    }

    public android.content.pm.PackageManager getPackageManager() {
        return null;
    }

    public boolean bindService(Intent i, ServiceConnection c, int flags) {
        return false;
    }

    public void unbindService(ServiceConnection c) {}

    public void sendBroadcast(Intent intent) {}

    public Intent registerReceiver(BroadcastReceiver r, IntentFilter f) {
        return null;
    }

    public void unregisterReceiver(BroadcastReceiver r) {}
}
