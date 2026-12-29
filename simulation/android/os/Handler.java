package android.os;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class Handler {
    public static List<Runnable> ready = Collections.synchronizedList(new ArrayList<Runnable>());
    public static List<Runnable> delayed = Collections.synchronizedList(new ArrayList<Runnable>());

    public Handler(Looper l) {}

    public boolean post(Runnable r) {
        ready.add(r);
        return true;
    }

    public boolean postDelayed(Runnable r, long t) {
        delayed.add(r);
        return true;
    }

    public void removeCallbacks(Runnable r) {
        ready.remove(r);
        delayed.remove(r);
    }

    public static void flush() {
        while (true) {
            Runnable next;
            synchronized (ready) {
                if (ready.isEmpty()) {
                    return;
                }
                next = ready.remove(0);
            }
            next.run();
        }
    }

    public static void tick() {
        flush();
        List<Runnable> pending;
        synchronized (delayed) {
            pending = new ArrayList<Runnable>(delayed);
            delayed.clear();
        }
        ready.addAll(pending);
        flush();
    }
}
