package android.media;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class AudioManager {
    public static final List<String> events = Collections.synchronizedList(new ArrayList<String>());

    public void dispatchMediaKeyEvent(android.view.KeyEvent e) {
        events.add(e.key + "/" + e.action);
    }
}
