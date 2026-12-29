package com.gen5w.launcher.media;

import com.hkmc.media.HDRadioListener;
import com.hkmc.media.HDRadioManager;

public final class HdFeed implements RadioFeed {
    private HDRadioManager manager;
    private HDRadioListener listener;

    @Override
    public void open(android.content.Context ctx) {
        manager = new HDRadioManager(ctx);
    }

    @Override
    public void listen(final Station station, final Sink sink) {
        HDRadioListener l = new HDRadioListener() {
            @Override
            public void onHDRadioID3AlbumArtReceived(byte[] data, String name) {
                if (data == null || data.length == 0) {
                    sink.status("HD empty frame");
                    return;
                }
                if (name == null || name.isEmpty()) {
                    sink.image(Station.ALBUM, data, null, "hd-album");
                } else if (station.matchesFile(name)) {
                    sink.image(Station.LOGO, data, null, "hd-logo");
                } else {
                    sink.status("HD station identifier mismatch");
                }
            }
        };
        listener = l;
        try {
            manager.addListener(l);
        } catch (RuntimeException e) {
            listener = null;
            throw e;
        } catch (LinkageError e) {
            listener = null;
            throw e;
        }
    }

    @Override
    public void request() {
        manager.requestHDAlbumArt();
    }

    @Override
    public void detach() {
        HDRadioListener old = listener;
        listener = null;
        if (old != null && manager != null) {
            manager.removeListener(old);
        }
    }
}
