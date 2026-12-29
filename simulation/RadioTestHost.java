package com.gen5w.launcher.media;

import java.util.*;
import java.io.*;
import java.lang.reflect.*;
import android.graphics.Bitmap;
import android.os.Handler;
import com.hkmc.media.HDRadioListener;
import com.hkmc.media.HDRadioManager;
import com.hkmc.media.sxm65h.ChannelArt;
import com.hkmc.media.sxm65h.Listener;
import com.hkmc.media.sxm65h.Manager;

public class RadioTestHost implements RadioArtwork.Output {
    String shown = "";
    int checks;
    Bitmap last;
    RadioArtwork radio = new RadioArtwork(new android.content.Context(), this);

    public void display(Bitmap b, String key, String origin) {
        if (b != null) { shown = key + "/" + origin; last = b; }
    }

    void check(boolean v, String text) {
        checks++;
        if (!v) throw new AssertionError(text + " " + shown);
    }

    static Map<String, Object> data(Object... pairs) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], pairs[i + 1]);
        return m;
    }

    Object get(Object obj, String name) throws Exception {
        Field f = obj.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(obj);
    }

    void test() throws Exception {
        for (Object raw : new Object[] { 93.7f, "93.7 FM", "FM 93.7", 937, 9370, 93700 })
            check(Station.fm(raw) == 9370, "FM variants");
        check(Station.fm("NaN") == 0 && Station.fm(0) == 0, "no frequency");
        Map<String, Object> fm = data("frq_total", 93.7f, "HDradio_num", 1);
        Station q = Station.parse(false, fm, null);
        check(q.matchesFile("logo_937.png") && q.matchesFile("hd_9370.jpg"), "HD name");
        check(!q.matchesFile("logo_975.png") && !q.matchesFile("logo_junk.png"), "mismatched HD");
        check(!Station.parse(false, data("HDradio_num", 2), q).matchesFile("logo_937.png"), "HD2 separation");
        check(Station.parse(true, data("channel_no", "051"), null).accepts(51), "channel");
        check(Station.parse(true, data("channel_no", 0), null) == null, "invalid");

        // Verify HdFeed nulls listener when addListener fails.
        HDRadioManager.denyListen = true;
        HdFeed failingHd = new HdFeed();
        failingHd.open(new android.content.Context());
        boolean hdThrew = false;
        try {
            failingHd.listen(q, new RadioFeed.Sink() {
                public void status(String reason) {}
                public void image(int kind, byte[] bytes, String path, String origin) {}
            });
        } catch (SecurityException expected) {
            hdThrew = true;
        } finally {
            HDRadioManager.denyListen = false;
        }
        check(hdThrew && get(failingHd, "listener") == null, "HdFeed nulls listener on failure");

        check(radio.tune(false, fm), "enter radio");
        Handler.tick();
        HDRadioListener hd = (HDRadioListener) get(get(radio, "fm"), "listener");
        byte[] art = { 96, 40 };
        hd.onHDRadioID3AlbumArtReceived(art, "logo_947.png");
        Handler.flush();
        check(shown.isEmpty(), "wrong frequency");
        hd.onHDRadioID3AlbumArtReceived(art, null); Handler.flush();
        check(shown.endsWith("/hd-album"), "album");
        hd.onHDRadioID3AlbumArtReceived(art, "logo_937.png"); Handler.flush();
        check(shown.equals("fm-9370-hd1/hd-logo") && last.getHeight() == 96, "padded station");
        hd.onHDRadioID3AlbumArtReceived(new byte[] { 70, 70 }, null); Handler.flush();
        check(shown.endsWith("/hd-logo"), "logo priority");
        check(!radio.tune(false, data("radio_sound_off", true)), "partial update");
        hd.onHDRadioID3AlbumArtReceived(new byte[] { 80, 80 }, "logo_937.png");
        check(radio.tune(true, data("channel_no", 51)), "switch to SXM");
        shown = ""; Handler.tick();
        hd.onHDRadioID3AlbumArtReceived(art, "logo_937.png"); Handler.flush();
        check(shown.isEmpty(), "late HD callback");
        Listener sx = (Listener) get(get(radio, "sxm"), "listener");
        File file = File.createTempFile("sxm-art", ".png");
        try {
            try (FileOutputStream f = new FileOutputStream(file)) { f.write(art); }
            ChannelArt a = new ChannelArt(); a.mFilename = file.getAbsolutePath();
            ChannelArt[] entries = { null, a };
            sx.onChannelArtsReceived(52, entries); Handler.flush();
            check(shown.isEmpty(), "wrong channel");
            sx.onAlbumArtsReceived(51, entries); Handler.flush();
            check(shown.equals("sxm-51/sxm-album"), "SXM album");
            sx.onChannelArtsReceived(51, entries); Handler.flush();
            check(shown.equals("sxm-51/sxm-channel"), "SXM logo");
            com.hkmc.media.sxm65h.Channel row = new com.hkmc.media.sxm65h.Channel();
            row.mChannelID = 51; row.mImageName = file.getAbsolutePath();
            try (FileOutputStream f = new FileOutputStream(file)) { f.write(art); f.write(1); }
            sx.onAllAvailableChannelsImgReceived(new com.hkmc.media.sxm65h.Channel[] { row }, 1);
            Handler.flush(); check(shown.endsWith("/sxm-directory"), "SXM directory");
            Runnable fail = () -> { throw new AssertionError("unexpected fallback"); };
            radio.stepSatellite(true, fail); Handler.flush();
            check(Manager.last == 340, "next SXM");
            radio.stepSatellite(false, fail); Handler.flush();
            check(Manager.last == 341, "previous SXM wrap");
            SatellitePresets bank = new SatellitePresets();
            for (int[] slot : new int[][] { { 5, 3, 341 }, { 4, 3, 340 }, { 3, 3, 55 }, { 1, 2, 9330 }, { 6, 3, 113 }, { 7, 3, 114 }, { 8, 3, 55 }, { 9, 3, 0 } })
                bank.add(slot[0], slot[1], slot[2]);
            check(bank.adjacent(55, true) == 340 && bank.adjacent(340, false) == 55 && bank.adjacent(114, true) == 55, "Chill presets");
            check(Station.parse(true, data("channel_no", "CH 55 Chill"), null).number == 55, "CH text");
            radio.stepSatellite(true, fail);
            radio.tune(false, fm); Handler.flush();
            check(Manager.last == 341, "cancel stale command");
            check(shown.equals("fm-9370-hd1/memory"), "cached logo");
            radio.tune(false, data("frq_total", 93.7f, "HDradio_num", 1, "artwork_raw_image", art)); Handler.flush();
            check(shown.endsWith("/widget-artwork_raw_image"), "album over cache");
            // Recycled extra bitmap must be ignored.
            Bitmap recycled = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
            recycled.recycled = true;
            radio.tune(true, data("channel_no", 52, "channel_logo", recycled)); shown = ""; Handler.tick();
            check(shown.isEmpty(), "recycled bitmap ignored");
            radio.tune(true, data("channel_no", 52, "channel_logo", new byte[] { 0, 1 })); shown = ""; Handler.tick();
            check(shown.isEmpty(), "invalid image");
            radio.tune(true, data("channel_no", 52, "station_logo", new byte[2100000])); Handler.flush();
            check(shown.isEmpty(), "size limit");
            radio.tune(true, data("channel_no", 52, "station_logo", art)); radio.stop(); Handler.tick();
            sx.onChannelArtsReceived(51, entries); Handler.flush();
            check(shown.isEmpty(), "leave radio with pending artwork");
            Manager.denyAlbum = true;
            radio.tune(true, data("channel_no", 55)); Handler.tick(); Handler.tick();
            check(radio.diagnostics().contains("Album    denied") && radio.diagnostics().contains("Logo    result 0"), "album denial isolated");
            Manager.denyLogo = true;
            radio.tune(true, data("channel_no", 51)); Handler.tick();
            check(radio.diagnostics().contains("Logo    denied"), "logo separately reported");
            Manager.denyTune = true;
            final int[] calls = { 0 };
            radio.stepSatellite(true, () -> calls[0]++);
            check(radio.diagnostics().contains("next") && radio.diagnostics().contains("Queued"), "immediate tap");
            Handler.flush();
            check(calls[0] == 1 && radio.diagnostics().contains("Tune 340 SecurityException"), "single fallback after denial");
            radio.stepSatellite(false, fail); radio.stop(); Handler.tick();
            check(radio.diagnostics().contains("prev") && radio.diagnostics().contains("Changed before query"), "cancelled tap recorded");
            radio.release();
        } finally { file.delete(); }
        System.out.println("Passed " + checks + " station and simulated callback checks");
    }

    public static void main(String[] args) throws Exception { new RadioTestHost().test(); }
}
