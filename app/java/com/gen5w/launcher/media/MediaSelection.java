package com.gen5w.launcher.media;

import com.gen5w.launcher.ipc.NowPlayingNormalizer;
import com.gen5w.launcher.ipc.NowPlayingNormalizer.State;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;

/** Main-thread routing. Mode changes select a source, widget packets describe it. */
final class MediaSelection {
    static final String MODE = "com.hkmc.intent.action.MODE_CHANGED";
    static final String AVAILABLE = "com.hkmc.intent.action.MEDIA_MODE_AVAILABLE";
    static final String DETACH = "android.hardware.usb.action.USB_DEVICE_DETACHED";
    static final String ATTACH = "android.hardware.usb.action.USB_DEVICE_ATTACHED";
    private static final String BT_REQUEST = "com.hkmc.intent.action.MEDIA_BLUETOOTH_SHORTCUT";
    static final String[] SIGNALS = {AVAILABLE, DETACH, ATTACH, BT_REQUEST};
    private long bluetoothRequestUntil;
    private long tunerGuardUntil;
    private static final String PREFIX = "com.hkmc.mode.EXTRA_";
    private static final String BT = "com.hkmc.audio.btaudio.widgetupdate";
    private String selected = "";
    private String disconnected = "";
    private long detachedAt;
    private boolean refresh;
    // Keep a single early tuner or Android Auto packet briefly in memory. Some units send it
    // just before MODE_CHANGED. Never use old station data as a fallback.
    private Map<String,Object> early;
    private String earlyKey, earlyAction;
    private long earlyAt;

    void expireEarlyPacket(long now) {
        if (early != null && now - earlyAt >= 1200L) early = null;
    }

    private boolean receivedEarly;
    boolean receivedEarlyPacket() { return receivedEarly; }
    private boolean replay;

    String packetAction(String fallback) { return replay ? earlyAction : fallback; }
    Map<String,Object> packetData(Map<String,Object> fallback) {
        if (!replay) return fallback;
        Map<String,Object> packet = early;
        early = null;
        return packet;
    }

    boolean needsRefresh() { return refresh; }

    private static String mode(Map<String,Object> data) {
        for (String key : new String[]{"CHANGED_MODE", "CURRENT_MODE", "MODE", "MODE_TYPE"}) {
            Object field = data.get(PREFIX + key);
            if (!(field instanceof Number || field instanceof String)) continue;
            String value = field.toString().trim().toUpperCase(Locale.US);
            // Numeric values from US Gen5W ModeManagerService. Do not infer other IDs.
            switch (value) {
                case "2": case "FM": case "FM1": case "FM2": return "fm";
                case "AM": case "AM1": return "am";
                case "13": case "SXM": case "SIRIUSXM": return "sxm";
                case "54": case "BLUETOOTH STREAMING": case "BLUETOOTH_STREAMING":
                case "BT_AUDIO": return "bt_audio";
                case "116": case "GPM": case "ANDROID_AUTO": return "android_auto";
                case "129": case "NATURE_SOUND": return "nature_sound";
                case "DIPO": case "CARPLAY": return "carplay";
                case "USB_AUDIO": case "USB_MUSIC": return "usb_music";
                case "POWER_OFF": case "AV_OFF": case "OFF": return "off";
                default: break;
            }
        }
        return "";
    }

    private static boolean projection(String id) {
        return "android_auto".equals(id) || "carplay".equals(id);
    }

    private static String key(State state) {
        if ("radio".equals(state.sourceId)) {
            if ("FM Radio".equals(state.sourceLabel)) return "fm";
            if ("AM Radio".equals(state.sourceLabel)) return "am";
        }
        return state.sourceId;
    }

    private static State pending(String source) {
        State s = new State();
        s.sourceId = source;
        switch (source) {
            case "fm": case "am":
                s.sourceId = "radio";
                s.album = "fm".equals(source) ? "FM" : "AM";
                s.sourceLabel = s.album + " Radio";
                break;
            case "sxm": s.sourceLabel = "SiriusXM"; break;
            case "bt_audio": s.sourceLabel = "Bluetooth"; break;
            case "android_auto": s.sourceLabel = "Android Auto"; break;
            case "carplay": s.sourceLabel = "CarPlay"; break;
            case "usb_music": s.sourceLabel = "USB Music"; break;
            case "nature_sound": s.sourceLabel = "Nature Sounds"; break;
            default: return new State();
        }
        s.title = s.sourceLabel;
        return s;
    }

    // null means ignore the whole packet, including its artwork and remote binding.
    State accept(State base, String action, Map<String,Object> extras, long now) {
        Map<String,Object> data = extras == null ? Collections.emptyMap() : extras;
        receivedEarly = false;
        refresh = false;
        replay = false;
        expireEarlyPacket(now);
        String current = key(base);
        if (BT_REQUEST.equals(action)) {
            // A shortcut alone is never proof that the switch succeeded.
            bluetoothRequestUntil = now + 2500;
            return null;
        }
        if (ATTACH.equals(action)) {
            disconnected = "";
            return null;
        }
        if (DETACH.equals(action) || AVAILABLE.equals(action)) {
            String source = DETACH.equals(action) ? current : mode(data);
            if (!projection(source)) return null;
            if (AVAILABLE.equals(action)) {
                Object enabled = data.get(PREFIX + "ENABLE");
                if (enabled == null) enabled = data.get(PREFIX + "AVAILABLE");
                if (Boolean.TRUE.equals(enabled) || Integer.valueOf(1).equals(enabled)) {
                    disconnected = "";
                    return null;
                }
                if (!Boolean.FALSE.equals(enabled) && !Integer.valueOf(0).equals(enabled)) return null;
            }
            early = null;
            disconnected = source;
            detachedAt = now;
            if (!source.equals(current)) return null;
            selected = "";
            refresh = true;
            return new State();
        }
        if (MODE.equals(action)) {
            selected = mode(data);
            bluetoothRequestUntil = 0;
            if (selected.isEmpty()) {
                early = null;
                return NowPlayingNormalizer.applyBroadcast(base, action, data, now);
            }
            if ("off".equals(selected)) {
                selected = "";
                early = null;
                return new State();
            }
            if (selected.equals(disconnected)) disconnected = "";
            if (selected.equals(current)) {
                early = null;
                return null;
            }
            if (early != null && selected.equals(earlyKey)) {
                replay = true;
                return NowPlayingNormalizer.applyBroadcast(State.IDLE, earlyAction, early, now);
            }
            early = null;
            refresh = true;
            return pending(selected);
        }
        State next = NowPlayingNormalizer.applyBroadcast(base, action, data, now);
        String incoming = key(next);
        if (next == base) return null;
        boolean stale = incoming.equals(disconnected) && now - detachedAt < 3000L;
        boolean background = !selected.isEmpty() && !selected.equals(incoming);
        // On firmware without a readable mode, guard the transition and reject
        // passive updates. Still allow real playback or a requested BT switch.
        boolean passive = BT.equals(action) && ("radio".equals(base.sourceId) || "sxm".equals(current))
                && now >= bluetoothRequestUntil && (now < tunerGuardUntil || !next.playing
                || next.title.isEmpty() || Boolean.FALSE.equals(data.get("valid_media")));
        if (stale || background || passive) {
            if (background && !stale && ("com.hkmc.gpmaudio.widgetupdate".equals(action)
                    || "com.hkmc.radio.widgetupdate".equals(action)
                    || "com.hkmc.sxmradio.widgetupdate".equals(action))) {
                receivedEarly = true;
                early = data;
                earlyAction = action;
                earlyKey = incoming;
                earlyAt = now;
            }
            return null;
        }
        if (!incoming.equals(current) && ("radio".equals(next.sourceId) || "sxm".equals(incoming))) {
            tunerGuardUntil = now + 3000L;
            bluetoothRequestUntil = 0;
        }
        return next;
    }
}
