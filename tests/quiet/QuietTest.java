import com.gen5w.launcher.ipc.QuietFader;

public class QuietTest {
    public static class Amp implements QuietFader.Session {
        int f, b, last = -1, writes, polls, interrupt = -1, delay, waiting, next;
        boolean noSave, ignore, denied, external;
        int stopAfterSave = -1;

        Amp(int fade, int bal) {
            f = fade;
            b = bal;
        }

        public int getSoundSetting(int type) {
            if (denied) throw new SecurityException();
            if (type != 5 && type != 6) throw new AssertionError("unrelated read");
            return type == 5 ? f : b;
        }

        public boolean setFadeBalance(int f2, int b2) {
            if (b2 != b || Math.abs(f - f2) != 1 || f2 < 0 || f2 > 20 || waiting > 0) {
                throw new AssertionError("not one step");
            }
            writes++;
            if (ignore) return false;
            next = f2;
            waiting = delay + 1;
            return true;
        }

        public boolean current() {
            return polls != interrupt;
        }

        public int saved() {
            return last;
        }

        public boolean remember(int v) {
            last = v;
            if (polls == stopAfterSave) interrupt = polls;
            return !noSave;
        }

        public void sleep(int ms) {
            polls++;
            if (waiting > 0 && --waiting == 0) f = next;
            if (external) b++;
        }

        void tap(String want) {
            QuietFader.Result r = QuietFader.tap(this, this);
            if (!want.equals(r.label)) throw new AssertionError(r.label + " " + r.detail);
        }
    }

    public static void main(String[] argv) {
        for (int f = 1; f <= 20; f++) {
            for (int b = 0; b <= 20; b++) {
                Amp a = new Amp(f, b);
                a.delay = 2;
                assert QuietFader.status(a).equals("OFF") && a.writes == 0;
                a.tap("ON");
                assert a.f == 0 && a.b == b && a.writes == f;
                Amp restart = new Amp(0, b);
                restart.last = a.last;
                assert QuietFader.status(restart).equals("ON") && restart.writes == 0;
                restart.tap("OFF");
                assert restart.f == f && restart.b == b && restart.last == -1;
                assert QuietFader.status(restart).equals("OFF") && restart.writes == f;
            }
        }
        Amp a = new Amp(0, 7);
        a.tap("OFF");
        assert a.f == 10 && a.b == 7;
        a = new Amp(7, 8);
        a.tap("ON");
        a.f = 14;
        a.b = 18;
        a.tap("ON");
        a.tap("OFF");
        assert a.f == 14 && a.b == 18;
        a = new Amp(10, 10);
        a.denied = true;
        assert QuietFader.status(a).equals("Check");
        a.tap("Check");
        assert a.writes == 0;
        a = new Amp(10, 10);
        a.noSave = true;
        a.tap("Check");
        assert a.writes == 0;
        a = new Amp(10, 10);
        a.ignore = true;
        a.tap("Check");
        assert a.writes == 1;
        a = new Amp(10, 10);
        a.external = true;
        a.tap("Check");
        assert a.writes == 1;
        a = new Amp(10, 10);
        a.interrupt = 4;
        a.tap("Check");
        assert a.writes == 4;
        // An interrupted transition with a confirmed partial position can be restored.
        a = new Amp(15, 12);
        a.tap("ON");
        a.stopAfterSave = a.polls + 4;
        a.tap("Check");
        assert a.f == 4 && a.b == 12;
        // Restore the last confirmed intermediate position after a simulated restart.
        Amp known = new Amp(a.f, a.b);
        known.last = a.last;
        known.tap("OFF");
        assert known.f == 15 && known.b == 12 && known.last == -1;
        Amp other = new Amp(6, 9);
        other.tap("ON");
        Amp first = new Amp(17, 5);
        first.tap("ON");
        other.tap("OFF");
        first.tap("OFF");
        assert other.f == 6 && other.b == 9 && first.f == 17 && first.b == 5;
        for (int bad : new int[]{-1, 21, 255}) {
            a = new Amp(bad, 10);
            assert QuietFader.status(a).equals("Check");
            a.tap("Check");
            assert a.writes == 0;
            a = new Amp(10, bad);
            a.tap("Check");
            assert a.writes == 0;
        }
        assert QuietFader.status(null).equals("Check");
        assert QuietFader.tap(null, new Amp(10, 10)).label.equals("Check");
        assert QuietFader.tap(new Amp(10, 10), null).label.equals("Check");
        System.out.println("Quiet: read-only OFF/ON/OFF and 420 position round trips including saved restore, manual, denial, ignored, external and interrupted writes OK");
    }
}
