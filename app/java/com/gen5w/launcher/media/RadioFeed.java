package com.gen5w.launcher.media;

import android.content.Context;

// Kept free of vendor types so firmware without one of the two APIs can
// load the launcher normally. Implementations are loaded independently.
interface RadioFeed {
    interface Sink {
        void status(String reason);
        void image(int kind, byte[] bytes, String path, String origin);
    }
    void open(Context context);
    void listen(Station station, Sink target);
    void request();
    void detach();
}
