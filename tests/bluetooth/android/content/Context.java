package android.content;

public class Context {
    public Context getApplicationContext() { return this; }
    public boolean bindService(Intent i, ServiceConnection c, int flags) { return false; }
    public void unbindService(ServiceConnection c) {}
    public Object getSystemService(String name) { return new android.media.AudioManager(); }
    public void sendBroadcast(Intent intent) {}
}
