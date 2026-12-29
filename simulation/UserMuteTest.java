import com.gen5w.launcher.ipc.UserMute;

public class UserMuteTest {
    public static class Mixer {
        int writes, reads, wait;
        boolean state, target;
        public boolean getUserMuteState() { reads++; if (wait > 0 && --wait == 0) state = target; return state; }
        public void setUserMuteState(boolean next) { writes++; target = next; if (wait == 0) state = next; }
    }
    public static class Denied extends Mixer {
        public void setUserMuteState(boolean next) { writes++; throw new SecurityException(); }
        public void setUserMute(boolean b) { throw new AssertionError("second write"); }
    }
    public static class Numeric {
        int state, writes;
        public int getUserMuteState() { return state; }
        public void setUserMute(int value) { state = value; writes++; }
    }
    public static class Toggle {
        boolean muted;
        public boolean getUserMuteState() { return muted; }
        public void toggleUserMute() { muted = !muted; }
    }
    public static class NoSetter {
        public boolean getUserMuteState() { return false; }
        public void muteAV() { throw new AssertionError("AV"); }
        public void setMicMute(boolean b) { throw new AssertionError("mic"); }
        public void setVolume(int value) { throw new AssertionError("volume"); }
    }
    static UserMute.Result toggle(Object m) { return UserMute.toggle(m.getClass(), m); }
    static int count;
    static void check(boolean b) { count++; if (!b) throw new AssertionError("Mute " + count); }
    public static void main(String[] args) {
        Mixer m = new Mixer();
        check(toggle(m).ok && m.state && m.writes == 1);
        check(toggle(m).ok && !m.state && m.writes == 2);
        m.state = true; // steering wheel
        check(toggle(m).ok && !m.state && m.writes == 3);
        m.wait = 4;
        check(toggle(m).ok && m.state && m.writes == 4);
        m.wait = 100;
        check(!toggle(m).ok && m.writes == 5);
        Denied d = new Denied();
        check(toggle(d).text.contains("SecurityException") && d.writes == 1);
        Numeric n = new Numeric();
        check(toggle(n).ok && n.state == 1 && toggle(n).ok && n.state == 0);
        n.state = -1;
        check(!toggle(n).ok && n.writes == 2);
        n.state = 2;
        check(!toggle(n).ok && n.writes == 2);
        Toggle t = new Toggle();
        check(toggle(t).ok && t.muted && toggle(t).ok && !t.muted);
        check(toggle(new NoSetter()).text.startsWith(UserMute.NO_API));
        for (String source : new String[] { "radio", "sxm" }) {
            check(UserMute.glyph(source, true, "1") == UserMute.Glyph.SILENT);
            check(UserMute.glyph(source, false, "0") == UserMute.Glyph.SPEAKER);
            check(UserMute.glyph(source, false, "--") == UserMute.Glyph.SILENT);
        }
        for (String source : new String[] { "usb_music", "android_auto", "bt_audio", "carplay" }) {
            check(UserMute.glyph(source, true, "1") == UserMute.Glyph.PAUSE);
            check(UserMute.glyph(source, false, "0") == UserMute.Glyph.PLAY);
        }
        System.out.println(count + " user mute checks passed (simulated audio service)");
    }
}
