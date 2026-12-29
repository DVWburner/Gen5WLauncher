import com.gen5w.launcher.ipc.RadioAudio;
import com.gen5w.launcher.ipc.RadioLevel;
import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class RadioLevelTest {
    public static class Param { public String mName = "FM"; public int mVolumeGroup = 5; }
    public static class Mock {
        int st = 8, v = 7, writes;
        boolean muted = false;
        final Param p = new Param();
        public boolean getUserMuteState() { return muted; }
        public int getCurrentStreamType() { return st; }
        public int getVolume(int s) { if (s != st) throw new AssertionError(); return v; }
        public Param getStreamTypeParameter(int s) { return p; }
        public String getUserVolumeGroupName(int g, int i) { return "VOLUMEGROUP_MEDIA"; }
        public void muteAV() { throw new AssertionError(); }
    }
    public static class Two extends Mock {
        public void setVolume(int s, int value) { if (s != st) throw new AssertionError(); v = value; writes++; }
    }
    public static class Three extends Mock {
        public boolean setVolume(int s, int value, int flag) {
            if (s != st || flag != 0) throw new AssertionError();
            v = value;
            writes++;
            return true;
        }
    }
    public static class Denied extends Two {
        public void setVolume(int s, int v) { writes++; throw new SecurityException(); }
    }
    public static class Ignored extends Two {
        public void setVolume(int s, int v) { writes++; }
    }
    public static class Slow extends Two {
        final CountDownLatch wrote = new CountDownLatch(1);
        @Override
        public void setVolume(int s, int value) {
            writes++;
            wrote.countDown();
            // Never moves v so tap() sleeps through the full 690ms readback window.
        }
    }
    public static class NoMuteGetter {}
    public static class DeniedMuteGetter {
        int calls;
        public boolean getUserMuteState() { calls++; throw new SecurityException("denied"); }
    }
    public static class FlakyMuteGetter {
        int calls;
        public boolean getUserMuteState() { calls++; throw new IllegalStateException("transient"); }
    }
    static void setStatic(Class<?> cls, String name, Object val) throws Exception {
        Field f = cls.getDeclaredField(name);
        f.setAccessible(true);
        f.set(null, val);
    }
    static RadioLevel l = new RadioLevel();
    static boolean tap(Mock a, String source) { return l.tap(a, source, () -> true).ok; }

    public static void main(String[] args) throws Exception {
        Two a = new Two();
        assert tap(a, "radio") && a.v == 0 && l.held("radio");
        assert tap(a, "radio") && a.v == 7 && !l.held("radio") && a.writes == 2;
        Three b = new Three(); b.p.mName = "SXM";
        assert tap(b, "sxm") && b.v == 0;
        b.st = 9; assert !tap(b, "sxm") && b.writes == 1;
        b.st = 8; assert tap(b, "sxm") && b.v == 7 && b.writes == 2;
        for (String n : new String[] { "NAVI", "TTS", "PHONE", "GSA", "AVOFF", "MIC", "SXM", "" }) {
            a.p.mName = n;
            assert !tap(a, "radio");
        }
        a.p.mName = "RADIO";
        assert !tap(a, "android_auto") && !tap(a, "usb_music");
        a.muted = true; assert !tap(a, "radio"); a.muted = false;
        for (int i : new int[] { -1, 0, 46 }) { a.v = i; assert !tap(a, "radio"); }
        a.v = 4; int[] cnt = { 0 };
        assert !l.tap(a, "radio", () -> ++cnt[0] < 2).ok && a.writes == 2;
        assert tap(a, "radio"); a.v = 3; l.observe(a); assert !l.held("radio");
        assert tap(a, "radio"); l.forget(); assert !tap(a, "radio") && a.v == 0;
        Denied d = new Denied(); assert !tap(d, "radio") && d.writes == 1;
        Ignored x = new Ignored(); assert !tap(x, "radio") && x.writes == 1 && !l.held("radio");
        assert !tap(new Mock(), "radio");

        // Verify observe() never stalls while tap() is sleeping in readback.
        RadioLevel concurrent = new RadioLevel();
        Two prime = new Two();
        assert concurrent.tap(prime, "radio", () -> true).ok && concurrent.held("radio");
        Slow slow = new Slow();
        slow.v = 5;
        Thread worker = new Thread(() -> concurrent.tap(slow, "radio", () -> true));
        worker.start();
        assert slow.wrote.await(2, TimeUnit.SECONDS);
        long t0 = System.nanoTime();
        concurrent.observe(slow);
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        assert elapsedMs < 100L : "observe() stalled for " + elapsedMs + "ms";
        worker.join(3000L);
        assert !worker.isAlive();

        // Verify RadioAudio.read() disables permanently on NoSuchMethodException/SecurityException and throttles transient errors.
        try {
            setStatic(RadioAudio.class, "readDisabled", Boolean.FALSE);
            setStatic(RadioAudio.class, "nextReadRetryMs", Long.valueOf(0L));
            setStatic(RadioAudio.class, "manager", new NoMuteGetter());
            assert RadioAudio.read() == null;
            Field disabledField = RadioAudio.class.getDeclaredField("readDisabled");
            disabledField.setAccessible(true);
            assert disabledField.getBoolean(null) : "NoSuchMethodException must disable RadioAudio.read()";

            DeniedMuteGetter denied = new DeniedMuteGetter();
            setStatic(RadioAudio.class, "readDisabled", Boolean.FALSE);
            setStatic(RadioAudio.class, "nextReadRetryMs", Long.valueOf(0L));
            setStatic(RadioAudio.class, "manager", denied);
            assert RadioAudio.read() == null;
            assert RadioAudio.read() == null;
            assert denied.calls == 1 : "SecurityException must disable RadioAudio.read() after 1 call, got " + denied.calls;

            FlakyMuteGetter flaky = new FlakyMuteGetter();
            setStatic(RadioAudio.class, "readDisabled", Boolean.FALSE);
            setStatic(RadioAudio.class, "nextReadRetryMs", Long.valueOf(0L));
            setStatic(RadioAudio.class, "manager", flaky);
            assert RadioAudio.read() == null;
            assert RadioAudio.read() == null;
            assert flaky.calls == 1 : "Transient error must throttle immediate retry, got " + flaky.calls;
            android.os.SystemClock.now += 31000L;
            assert RadioAudio.read() == null;
            assert flaky.calls == 2 : "Transient error must allow retry after backoff, got " + flaky.calls;
        } finally {
            setStatic(RadioAudio.class, "manager", null);
            setStatic(RadioAudio.class, "readDisabled", Boolean.FALSE);
            setStatic(RadioAudio.class, "nextReadRetryMs", Long.valueOf(0L));
        }

        System.out.println("Radio volume tests passed: FM, SXM, wheel, knob, source, rejected writes, non-blocking observe, read throttle, no retries");
    }
}
