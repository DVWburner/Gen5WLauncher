package com.gen5w.launcher.ipc;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java normalizer for Hyundai/Kia Gen5W OEM AV widget broadcasts and standard Android
 * media broadcasts. Decodes OEM {@code update_key} bitmasks safely so partial time-tick intents
 * never overwrite active track title, artist, play state, or album artwork.
 */
public final class NowPlayingNormalizer {
    // Verified from Launcher_WP3 com.android.launcher3.utils.W bitmask checks:
    public static final int MASK_ARTWORK = 0x0001;
    public static final int MASK_REPEAT = 0x0002;
    public static final int MASK_TITLE = 0x0004;
    public static final int MASK_CUR_TIME = 0x0008;
    public static final int MASK_TOTAL_TIME = 0x0010;
    public static final int MASK_HIGHLIGHT = 0x0020;
    public static final int MASK_INVISIBLE = 0x0040;
    public static final int MASK_SHUFFLE = 0x0080;
    public static final int MASK_ARTIST = 0x0200;
    public static final int MASK_BT_DEVICE = 0x0400;
    public static final int MASK_PLAYSTATE = 0x2000;
    private static final long MAX_INTERPOLATION_MS = 6L * 3600L * 1000L;

    public static final String[] ALL_MEDIA_BROADCAST_ACTIONS = new String[] {
            "com.hkmc.dipoaudio.widgetupdate",
            "com.hkmc.gpmaudio.widgetupdate",
            "com.hkmc.audio.btaudio.widgetupdate",
            "com.hkmc.radio.widgetupdate",
            "com.hkmc.radio.dab.widgetupdate",
            "com.hkmc.sxmradio.widgetupdate",
            "com.hkmc.audio.usb.widgetupdate",
            "com.hkmc.audio.mymusic.widgetupdate",
            "com.hkmc.audio.ipod.widgetupdate",
            "com.hkmc.audio.mp3cd.widgetupdate",
            "com.hkmc.audio.audiocd.widgetupdate",
            "com.hkmc.audio.carlife.widgetupdate",
            "com.hkmc.audio.mirrorlink.widgetupdate",
            "com.hkmc.audio.mconnect.widgetupdate",
            "com.hkmc.nature_sound.widgetupdate",
            "com.hkmc.pandora.widgetupdate",
            "com.hkmc.pandora.timeupdate",
            "com.hkmc.genie_music.widgetupdate",
            "com.hkmc.melon_music.widgetupdate",
            "com.hkmc.qqmusic.widgetupdate",
            "com.hkmc.kaolafm.widgetupdate",
            "com.hkmc.jiosaavn.widgetupdate",
            "com.hkmc.audio.timeupdate",
            "com.hkmc.audiocd.timeupdate",
            "com.hkmc.intent.action.MODE_CHANGED",
            // Standard Android / sideloaded media player broadcasts (Spotify, VLC, Poweramp, AOSP)
            "com.android.music.metachanged",
            "com.android.music.playstatechanged",
            "com.spotify.music.metadatachanged",
            "com.spotify.music.playbackstatechanged"
    };

    public static final class State {
        public static final State IDLE = new State();

        public String sourceId = "none";
        public String sourceLabel = "Media";
        public String activePackage = "";
        public String title = "";
        public String artist = "";
        public String album = "";
        public String btDeviceName = "";
        public boolean playing = false;
        public boolean isLiveStream = false;
        public boolean timeInvisible = false;
        public long elapsedMs = 0L;
        public long durationMs = 0L;
        public long lastTimeSampleAtMs = 0L;
        public byte[] artworkRawBytes = null;
        public String artworkUri = "";
        public boolean hasArtwork = false;
        public boolean artworkChanged = false;

        public State copy() {
            State c = new State();
            c.sourceId = this.sourceId;
            c.sourceLabel = this.sourceLabel;
            c.activePackage = this.activePackage;
            c.title = this.title;
            c.artist = this.artist;
            c.album = this.album;
            c.btDeviceName = this.btDeviceName;
            c.playing = this.playing;
            c.isLiveStream = this.isLiveStream;
            c.timeInvisible = this.timeInvisible;
            c.elapsedMs = this.elapsedMs;
            c.durationMs = this.durationMs;
            c.lastTimeSampleAtMs = this.lastTimeSampleAtMs;
            c.artworkRawBytes = this.artworkRawBytes;
            c.artworkUri = this.artworkUri;
            c.hasArtwork = this.hasArtwork;
            c.artworkChanged = false;
            return c;
        }

        public boolean hasActiveMedia() {
            return !"none".equals(sourceId) && (!title.isEmpty() || !artist.isEmpty() || playing);
        }

        public long interpolatedElapsedMs(long nowRealtimeMs) {
            if (isLiveStream || timeInvisible) {
                return 0L;
            }
            long cur = Math.max(0L, elapsedMs);
            if (playing && lastTimeSampleAtMs > 0L && nowRealtimeMs > lastTimeSampleAtMs) {
                long delta = Math.min(MAX_INTERPOLATION_MS, nowRealtimeMs - lastTimeSampleAtMs);
                cur += delta;
            }
            if (durationMs > 0L && cur > durationMs) {
                cur = durationMs;
            }
            return cur;
        }

        public Map<String, String> toTelemetryMap(long nowRealtimeMs) {
            Map<String, String> out = new LinkedHashMap<String, String>();
            boolean active = hasActiveMedia();
            String dispTitle = !title.isEmpty() ? title : (active ? sourceLabel : "Not Playing");
            String dispArtist = !artist.isEmpty() ? artist
                    : (!btDeviceName.isEmpty() ? btDeviceName : (active ? sourceLabel : "Tap to open media"));
            String dispAlbum = !album.isEmpty() ? album : (active ? sourceLabel : "");

            long curMs = interpolatedElapsedMs(nowRealtimeMs);
            long totMs = Math.max(0L, durationMs);
            int pct = 0;
            String elapsedStr;
            String durationStr;

            if (isLiveStream) {
                pct = playing ? 100 : 0;
                elapsedStr = playing ? "LIVE" : "PAUSED";
                durationStr = sourceLabel;
            } else if (timeInvisible || totMs <= 0L) {
                pct = playing ? 100 : 0;
                elapsedStr = curMs > 0L ? formatDurationMs(curMs) : (playing ? "LIVE" : "0:00");
                durationStr = "--:--";
            } else {
                pct = Math.max(0, Math.min(100, Math.round((curMs * 100f) / totMs)));
                elapsedStr = formatDurationMs(curMs);
                durationStr = formatDurationMs(totMs);
            }

            out.put("media.title", dispTitle);
            out.put("media.artist", dispArtist);
            out.put("media.album", dispAlbum);
            out.put("media.source", sourceLabel);
            out.put("media.source_id", sourceId);
            out.put("media.playing", playing ? "1" : "0");
            out.put("media.state", !active ? "IDLE" : (playing ? "PLAYING" : "PAUSED"));
            out.put("media.elapsed", elapsedStr);
            out.put("media.duration", durationStr);
            out.put("media.progress", String.valueOf(pct));
            out.put("media.has_art", hasArtwork ? "1" : "0");
            return out;
        }
    }

    private NowPlayingNormalizer() {}

    public static String formatDurationMs(long ms) {
        if (ms <= 0L) {
            return "0:00";
        }
        long totalSec = ms / 1000L;
        long hours = totalSec / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        long secs = totalSec % 60L;
        if (hours > 0L) {
            return String.format(Locale.US, "%d:%02d:%02d", Long.valueOf(hours), Long.valueOf(mins), Long.valueOf(secs));
        }
        return String.format(Locale.US, "%d:%02d", Long.valueOf(mins), Long.valueOf(secs));
    }

    public static boolean isFullUpdateKey(int updateKey) {
        return updateKey == -1 || updateKey == 0x7FFFFFFF || (updateKey & 0x80000000) != 0;
    }

    private static boolean hasMaskedField(Map<String, Object> ex, boolean hasMask, int mask, int bit, String key) {
        if (!ex.containsKey(key)) {
            return false;
        }
        return !hasMask || isFullUpdateKey(mask) || (mask & bit) != 0;
    }

    public static State applyBroadcast(State prev, String action, Map<String, Object> rawExtras, long nowRealtimeMs) {
        State base = prev == null ? State.IDLE : prev;
        if (action == null || action.isEmpty()) {
            return base;
        }
        Map<String, Object> ex = rawExtras == null ? Collections.<String, Object>emptyMap() : rawExtras;

        if ("com.hkmc.intent.action.MODE_CHANGED".equals(action)) {
            return applyModeChanged(base, ex);
        }
        if ("com.hkmc.audio.timeupdate".equals(action)
                || "com.hkmc.audiocd.timeupdate".equals(action)
                || "com.hkmc.pandora.timeupdate".equals(action)) {
            return applyTimeOnly(base, ex, nowRealtimeMs);
        }
        if ("com.hkmc.radio.widgetupdate".equals(action)) {
            return applyRadio(base, ex, false);
        }
        if ("com.hkmc.radio.dab.widgetupdate".equals(action)) {
            return applyRadio(base, ex, true);
        }
        if ("com.hkmc.sxmradio.widgetupdate".equals(action)) {
            return applySxm(base, ex);
        }
        if ("com.hkmc.nature_sound.widgetupdate".equals(action)) {
            return applyNatureSound(base, ex);
        }
        if (action.startsWith("com.android.music.") || action.startsWith("com.spotify.music.")) {
            return applyStandardAndroidMedia(base, action, ex, nowRealtimeMs);
        }

        String nextSourceId = resolveTrackSourceId(action);
        String nextSourceLabel = resolveTrackSourceLabel(action);
        if (nextSourceId == null) {
            return base;
        }

        boolean sourceSwitched = !nextSourceId.equals(base.sourceId) || !nextSourceLabel.equals(base.sourceLabel);
        State s = sourceSwitched ? new State() : base.copy();
        s.sourceId = nextSourceId;
        s.sourceLabel = nextSourceLabel;
        s.isLiveStream = false;

        String pkg = optString(ex, "packagename");
        if (!pkg.isEmpty()) {
            s.activePackage = pkg;
        }

        boolean hasMask = ex.containsKey("update_key");
        int mask = optInt(ex, "update_key", -1);

        String prevTitle = s.title;
        if (hasMaskedField(ex, hasMask, mask, MASK_TITLE, "filename")) {
            s.title = cleanText(optString(ex, "filename"));
        } else if (!hasMask && ex.containsKey("title")) {
            s.title = cleanText(optString(ex, "title"));
        }

        if (hasMaskedField(ex, hasMask, mask, MASK_ARTIST, "artist_name")) {
            s.artist = cleanText(optString(ex, "artist_name"));
        }
        if (ex.containsKey("album_name")) {
            s.album = cleanText(optString(ex, "album_name"));
        } else if ("com.hkmc.pandora.widgetupdate".equals(action) && ex.containsKey("pandora_station_name")) {
            String station = cleanText(optString(ex, "pandora_station_name"));
            if (s.artist.isEmpty()) {
                s.artist = station;
            }
            s.album = station;
        }

        if (hasMaskedField(ex, hasMask, mask, MASK_BT_DEVICE, "bluetooth_device_name")) {
            s.btDeviceName = cleanText(optString(ex, "bluetooth_device_name"));
        }

        boolean titleChanged = !prevTitle.equals(s.title) && !s.title.isEmpty();

        boolean hasExplicitInvisible = hasMaskedField(ex, hasMask, mask, MASK_INVISIBLE, "invisible");
        if (hasExplicitInvisible) {
            s.timeInvisible = optBoolean(ex, "invisible", false);
        } else if (titleChanged) {
            s.timeInvisible = false;
        }

        if (titleChanged) {
            s.durationMs = 0L;
        }

        if (ex.containsKey("audio_total_time")) {
            long tot = optLong(ex, "audio_total_time", -1L);
            boolean maskedTot = hasMaskedField(ex, hasMask, mask, MASK_TOTAL_TIME, "audio_total_time");
            if (tot > 0L && (maskedTot || s.durationMs <= 0L)) {
                s.durationMs = tot;
                if (!hasExplicitInvisible) {
                    s.timeInvisible = false;
                }
            }
        }

        boolean gotCurTime = false;
        if (ex.containsKey("audio_current_time")) {
            long cur = optLong(ex, "audio_current_time", -1L);
            boolean maskedCur = hasMaskedField(ex, hasMask, mask, MASK_CUR_TIME, "audio_current_time");
            if (cur >= 0L && (maskedCur || s.lastTimeSampleAtMs == 0L)) {
                s.elapsedMs = cur;
                if (s.durationMs > 0L && s.elapsedMs > s.durationMs) {
                    s.elapsedMs = s.durationMs;
                }
                s.lastTimeSampleAtMs = nowRealtimeMs;
                gotCurTime = true;
            }
        } else if (titleChanged) {
            s.elapsedMs = 0L;
            s.lastTimeSampleAtMs = nowRealtimeMs;
        }

        if (hasMaskedField(ex, hasMask, mask, MASK_PLAYSTATE, "playstate")) {
            int ps = optInt(ex, "playstate", -1);
            if (ps == 0 || ps == 1) {
                if (!gotCurTime && !sourceSwitched && base.playing && ps == 0) {
                    s.elapsedMs = base.interpolatedElapsedMs(nowRealtimeMs);
                }
                s.playing = (ps == 1);
                s.lastTimeSampleAtMs = nowRealtimeMs;
            }
        } else if ("com.hkmc.pandora.widgetupdate".equals(action) && ex.containsKey("pandora_state")) {
            int ps = optInt(ex, "pandora_state", -1);
            if (ps == 0 || ps == 1) {
                if (!gotCurTime && !sourceSwitched && base.playing && ps == 0) {
                    s.elapsedMs = base.interpolatedElapsedMs(nowRealtimeMs);
                }
                s.playing = (ps == 1);
                s.lastTimeSampleAtMs = nowRealtimeMs;
            }
        }

        // Artwork handling: OEM Music/USB explicitly passes "NULL" in artwork_uri to mean "keep existing or none; do not overwrite"
        if (hasMaskedField(ex, hasMask, mask, MASK_ARTWORK, "artwork_raw_image")) {
            Object rawObj = ex.get("artwork_raw_image");
            if (rawObj instanceof byte[]) {
                byte[] rawBytes = (byte[]) rawObj;
                if (rawBytes.length > 0) {
                    s.artworkRawBytes = rawBytes;
                    s.artworkUri = "";
                    s.hasArtwork = true;
                    s.artworkChanged = true;
                } else {
                    clearArtwork(s);
                }
            } else if (rawObj == null) {
                clearArtwork(s);
            }
        } else if (hasMaskedField(ex, hasMask, mask, MASK_ARTWORK, "artwork_uri")
                || ex.containsKey("pandora_artwork_uri")) {
            String uriKey = ex.containsKey("pandora_artwork_uri") ? "pandora_artwork_uri" : "artwork_uri";
            String uri = optString(ex, uriKey);
            if (!uri.isEmpty() && !"NULL".equalsIgnoreCase(uri) && !"null".equalsIgnoreCase(uri)) {
                s.artworkRawBytes = null;
                s.artworkUri = uri;
                s.hasArtwork = true;
                s.artworkChanged = true;
            } else if (uri.isEmpty()) {
                clearArtwork(s);
            }
        } else if (sourceSwitched) {
            s.artworkChanged = true;
        }

        if (ex.containsKey("valid_media") && !optBoolean(ex, "valid_media", true) && s.title.isEmpty()) {
            s.playing = false;
        }
        return s;
    }

    private static void clearArtwork(State s) {
        if (s.hasArtwork || s.artworkRawBytes != null || !s.artworkUri.isEmpty()) {
            s.artworkChanged = true;
        }
        s.artworkRawBytes = null;
        s.artworkUri = "";
        s.hasArtwork = false;
    }

    private static State applyTimeOnly(State base, Map<String, Object> ex, long nowRealtimeMs) {
        if ("none".equals(base.sourceId)) {
            return base;
        }
        State s = base.copy();
        if (ex.containsKey("audio_total_time")) {
            long tot = optLong(ex, "audio_total_time", -1L);
            if (tot > 0L) {
                s.durationMs = tot;
                s.timeInvisible = false;
            }
        }
        if (ex.containsKey("audio_current_time")) {
            long cur = optLong(ex, "audio_current_time", -1L);
            if (cur >= 0L) {
                s.elapsedMs = cur;
                if (s.durationMs > 0L && s.elapsedMs > s.durationMs) {
                    s.elapsedMs = s.durationMs;
                }
                s.lastTimeSampleAtMs = nowRealtimeMs;
            }
        }
        return s;
    }

    private static State applyRadio(State base, Map<String, Object> ex, boolean isDab) {
        State s = "radio".equals(base.sourceId) ? base.copy() : new State();
        s.sourceId = "radio";
        s.isLiveStream = true;
        s.durationMs = 0L;
        s.elapsedMs = 0L;
        // The controller owns station-specific art and invalidates it on retune.
        String mode = cleanText(optString(ex, "radio_mode")).toUpperCase(Locale.US);
        boolean soundOff = optBoolean(ex, "radio_sound_off", false);
        s.playing = !soundOff;

        if (isDab) {
            clearArtwork(s);
            s.sourceLabel = "DAB Radio";
            String ps = cleanText(optString(ex, "dab_ps_name"));
            s.title = !ps.isEmpty() ? ps : "DAB Digital Radio";
            s.artist = !mode.isEmpty() ? mode : "Digital Broadcast";
            s.album = "DAB";
            return s;
        }

        if (mode.isEmpty() && "radio".equals(base.sourceId)) {
            mode = base.album;
        }
        boolean isAm = mode.contains("AM");
        boolean isDrm = mode.contains("DRM");
        if (isAm || isDrm) {
            clearArtwork(s);
        }
        s.sourceLabel = isAm ? "AM Radio" : (isDrm ? "DRM Radio" : "FM Radio");
        s.album = isAm ? "AM" : (isDrm ? "DRM" : "FM");

        String freqLabel = formatRadioFrequency(ex.get("frq_total"), isAm);
        String broadName = cleanText(optString(ex, "broad_name"));
        String ptyName = cleanText(optString(ex, "pty_name"));
        int presetNum = optInt(ex, "preset_num", 0);
        int hdNum = optInt(ex, "HDradio_num", 0);
        if (hdNum > 0 && !freqLabel.isEmpty()) {
            freqLabel = freqLabel + " HD" + hdNum;
        }

        if (!freqLabel.isEmpty()) {
            s.title = freqLabel;
            if (!broadName.isEmpty() && !ptyName.isEmpty()) {
                s.artist = broadName + " \u2022 " + ptyName;
            } else if (!broadName.isEmpty()) {
                s.artist = broadName;
            } else if (!ptyName.isEmpty()) {
                s.artist = ptyName;
            } else if (presetNum > 0) {
                s.artist = "Preset P" + presetNum;
            } else {
                s.artist = s.sourceLabel;
            }
        } else if (!broadName.isEmpty()) {
            s.title = broadName;
            s.artist = !ptyName.isEmpty() ? ptyName : s.sourceLabel;
        } else {
            s.title = s.sourceLabel;
            s.artist = presetNum > 0 ? ("Preset P" + presetNum) : "Live Broadcast";
        }
        return s;
    }

    private static String formatRadioFrequency(Object rawFreq, boolean isAm) {
        if (rawFreq == null) {
            return "";
        }
        if (rawFreq instanceof Number) {
            double v = ((Number) rawFreq).doubleValue();
            if (v <= 0.0) {
                return "";
            }
            if (!isAm && v >= 87500 && v <= 108000) {
                v /= 1000.0;
            } else if (!isAm && v >= 8750 && v <= 10800) {
                v /= 100.0;
            } else if (!isAm && v >= 875 && v <= 1080) {
                v /= 10.0;
            }
            if (isAm || v >= 500.0) {
                int khz = (int) Math.round(v);
                return khz + " AM";
            }
            if (v > 200.0) {
                v = v / 10.0;
            }
            return String.format(Locale.US, "%.1f FM", Double.valueOf(v));
        }
        String str = cleanText(String.valueOf(rawFreq));
        if (str.isEmpty() || "0".equals(str) || "0.0".equals(str)) {
            return "";
        }
        if (str.toUpperCase(Locale.US).contains("FM") || str.toUpperCase(Locale.US).contains("AM")) {
            return str;
        }
        try {
            double parsed = Double.parseDouble(str);
            return formatRadioFrequency(Double.valueOf(parsed), isAm);
        } catch (NumberFormatException ignored) {
            return str + (isAm ? " AM" : " FM");
        }
    }

    private static State applySxm(State base, Map<String, Object> ex) {
        State s = "sxm".equals(base.sourceId) ? base.copy() : new State();
        s.sourceId = "sxm";
        s.sourceLabel = "SiriusXM";
        s.isLiveStream = true;
        s.durationMs = 0L;
        s.elapsedMs = 0L;
        // Artwork is selected by channel in RadioArtwork, independently of the title.
        boolean soundOff = optBoolean(ex, "radio_sound_off", false);
        s.playing = !soundOff;

        String titleName = cleanText(optString(ex, "title_name"));
        String sxmInfo = cleanText(optString(ex, "sxm_info"));
        String artistName = cleanText(optString(ex, "artist_name"));
        String channelName = cleanText(optString(ex, "channel_name"));
        int channelNo = optInt(ex, "channel_no", -1);
        String category = cleanText(optString(ex, "category_name"));

        String chPrefix = channelNo > 0 ? ("CH " + channelNo) : "";
        String chFull = (!chPrefix.isEmpty() && !channelName.isEmpty())
                ? (chPrefix + " " + channelName)
                : (!channelName.isEmpty() ? channelName : chPrefix);

        if (!titleName.isEmpty()) {
            s.title = titleName;
        } else if (!sxmInfo.isEmpty()) {
            s.title = sxmInfo;
        } else if (!chFull.isEmpty()) {
            s.title = chFull;
        } else {
            s.title = "SiriusXM";
        }

        if (!artistName.isEmpty() && !chFull.isEmpty() && !s.title.equals(chFull)) {
            s.artist = artistName + " \u2022 " + chFull;
        } else if (!artistName.isEmpty()) {
            s.artist = artistName;
        } else if (!chFull.isEmpty() && !s.title.equals(chFull)) {
            s.artist = chFull;
        } else if (!category.isEmpty()) {
            s.artist = category;
        } else {
            s.artist = "Satellite Radio";
        }
        s.album = !category.isEmpty() ? category : "SiriusXM";
        return s;
    }

    private static State applyNatureSound(State base, Map<String, Object> ex) {
        State s = "nature_sound".equals(base.sourceId) ? base.copy() : new State();
        s.sourceId = "nature_sound";
        s.sourceLabel = "Nature Sounds";
        s.isLiveStream = true;
        s.durationMs = 0L;
        s.elapsedMs = 0L;

        if (ex.containsKey("title")) {
            s.title = humanizeNatureTitle(cleanText(optString(ex, "title")));
        } else if (s.title.isEmpty()) {
            s.title = "Sounds of Nature";
        }
        s.artist = "Ambient Soundscape";
        s.album = "Sounds of Nature";
        if (ex.containsKey("playstate")) {
            s.playing = optInt(ex, "playstate", 1) == 1;
        } else {
            s.playing = true;
        }
        if (ex.containsKey("artwork_uri")) {
            String uri = optString(ex, "artwork_uri");
            if (!uri.isEmpty() && !"NULL".equalsIgnoreCase(uri)) {
                s.artworkRawBytes = null;
                s.artworkUri = uri;
                s.hasArtwork = true;
                s.artworkChanged = true;
            }
        }
        return s;
    }

    private static String humanizeNatureTitle(String raw) {
        if (raw.isEmpty()) return "Sounds of Nature";
        String low = raw.toLowerCase(Locale.US);
        if ("forest".equals(low)) return "Lively Forest";
        if ("seawave".equals(low) || "sea_wave".equals(low)) return "Calm Sea Waves";
        if ("rain".equals(low)) return "Rainy Day";
        if ("cafe".equals(low)) return "Open-Air Cafe";
        if ("fireplace".equals(low)) return "Warm Fireplace";
        if ("snow".equals(low)) return "Snowy Village";
        String spaced = raw.replace('_', ' ').trim();
        return Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    private static State applyStandardAndroidMedia(State base, String action, Map<String, Object> ex, long nowRealtimeMs) {
        boolean isSpotify = action.startsWith("com.spotify.music.");
        String nextId = "third_party";
        String nextLabel = isSpotify ? "Spotify" : "Media Player";
        boolean switched = !nextId.equals(base.sourceId) || (isSpotify && !"Spotify".equals(base.sourceLabel));
        State s = switched ? new State() : base.copy();
        s.sourceId = nextId;
        s.sourceLabel = nextLabel;
        s.isLiveStream = false;
        if (isSpotify) {
            s.activePackage = "com.spotify.music";
        }
        if (switched) {
            clearArtwork(s);
        }

        if (ex.containsKey("track")) {
            s.title = cleanText(optString(ex, "track"));
        }
        if (ex.containsKey("artist")) {
            s.artist = cleanText(optString(ex, "artist"));
        }
        if (ex.containsKey("album")) {
            s.album = cleanText(optString(ex, "album"));
        }
        if (ex.containsKey("playing")) {
            s.playing = optBoolean(ex, "playing", s.playing);
            s.lastTimeSampleAtMs = nowRealtimeMs;
        }
        if (ex.containsKey("length")) {
            s.durationMs = Math.max(0L, optLong(ex, "length", s.durationMs));
        } else if (ex.containsKey("duration")) {
            s.durationMs = Math.max(0L, optLong(ex, "duration", s.durationMs));
        }
        if (ex.containsKey("playbackPosition")) {
            s.elapsedMs = Math.max(0L, optLong(ex, "playbackPosition", s.elapsedMs));
            s.lastTimeSampleAtMs = nowRealtimeMs;
        } else if (ex.containsKey("position")) {
            s.elapsedMs = Math.max(0L, optLong(ex, "position", s.elapsedMs));
            s.lastTimeSampleAtMs = nowRealtimeMs;
        }
        return s;
    }

    private static State applyModeChanged(State base, Map<String, Object> ex) {
        String modeStr = cleanText(optString(ex, "com.hkmc.mode.EXTRA_MODE_TYPE")).toLowerCase(Locale.US);
        if (modeStr.contains("av_off") || modeStr.contains("power_off") || "off".equals(modeStr)) {
            State s = base.copy();
            s.playing = false;
            return s;
        }
        return base;
    }

    private static String resolveTrackSourceId(String action) {
        if ("com.hkmc.dipoaudio.widgetupdate".equals(action)) return "carplay";
        if ("com.hkmc.gpmaudio.widgetupdate".equals(action)) return "android_auto";
        if ("com.hkmc.audio.btaudio.widgetupdate".equals(action)) return "bt_audio";
        if ("com.hkmc.audio.usb.widgetupdate".equals(action)
                || "com.hkmc.audio.mymusic.widgetupdate".equals(action)
                || "com.hkmc.audio.ipod.widgetupdate".equals(action)) return "usb_music";
        if ("com.hkmc.audio.mp3cd.widgetupdate".equals(action)
                || "com.hkmc.audio.audiocd.widgetupdate".equals(action)) return "disc";
        if ("com.hkmc.audio.carlife.widgetupdate".equals(action)) return "carlife";
        if ("com.hkmc.pandora.widgetupdate".equals(action)
                || "com.hkmc.genie_music.widgetupdate".equals(action)
                || "com.hkmc.melon_music.widgetupdate".equals(action)
                || "com.hkmc.qqmusic.widgetupdate".equals(action)
                || "com.hkmc.kaolafm.widgetupdate".equals(action)
                || "com.hkmc.jiosaavn.widgetupdate".equals(action)
                || "com.hkmc.audio.mirrorlink.widgetupdate".equals(action)
                || "com.hkmc.audio.mconnect.widgetupdate".equals(action)) return "streaming";
        return null;
    }

    private static String resolveTrackSourceLabel(String action) {
        if ("com.hkmc.dipoaudio.widgetupdate".equals(action)) return "CarPlay";
        if ("com.hkmc.gpmaudio.widgetupdate".equals(action)) return "Android Auto";
        if ("com.hkmc.audio.btaudio.widgetupdate".equals(action)) return "Bluetooth";
        if ("com.hkmc.audio.usb.widgetupdate".equals(action)) return "USB Music";
        if ("com.hkmc.audio.mymusic.widgetupdate".equals(action)) return "My Music";
        if ("com.hkmc.audio.ipod.widgetupdate".equals(action)) return "iPod";
        if ("com.hkmc.audio.mp3cd.widgetupdate".equals(action)
                || "com.hkmc.audio.audiocd.widgetupdate".equals(action)) return "Disc";
        if ("com.hkmc.audio.carlife.widgetupdate".equals(action)) return "CarLife";
        if ("com.hkmc.pandora.widgetupdate".equals(action)) return "Pandora";
        if ("com.hkmc.genie_music.widgetupdate".equals(action)) return "Genie Music";
        if ("com.hkmc.melon_music.widgetupdate".equals(action)) return "Melon";
        if ("com.hkmc.qqmusic.widgetupdate".equals(action)) return "QQ Music";
        if ("com.hkmc.kaolafm.widgetupdate".equals(action)) return "Kaola FM";
        if ("com.hkmc.jiosaavn.widgetupdate".equals(action)) return "JioSaavn";
        return "Media";
    }

    private static String cleanText(String s) {
        if (s == null) return "";
        String t = s.trim();
        if ("null".equalsIgnoreCase(t) || "unknown".equalsIgnoreCase(t) || "<unknown>".equalsIgnoreCase(t)) {
            return "";
        }
        return t;
    }

    private static String optString(Map<String, Object> ex, String key) {
        Object v = ex.get(key);
        return v == null ? "" : String.valueOf(v);
    }

    private static int optInt(Map<String, Object> ex, String key, int fallback) {
        Object v = ex.get(key);
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        if (v instanceof Boolean) {
            return ((Boolean) v).booleanValue() ? 1 : 0;
        }
        if (v != null) {
            try {
                return Integer.decode(String.valueOf(v).trim()).intValue();
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private static long optLong(Map<String, Object> ex, String key, long fallback) {
        Object v = ex.get(key);
        if (v instanceof Number) {
            return ((Number) v).longValue();
        }
        if (v != null) {
            try {
                return Long.parseLong(String.valueOf(v).trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private static boolean optBoolean(Map<String, Object> ex, String key, boolean fallback) {
        Object v = ex.get(key);
        if (v instanceof Boolean) {
            return ((Boolean) v).booleanValue();
        }
        if (v instanceof Number) {
            return ((Number) v).intValue() != 0;
        }
        if (v != null) {
            String s = String.valueOf(v).trim();
            if ("true".equalsIgnoreCase(s) || "1".equals(s)) return true;
            if ("false".equalsIgnoreCase(s) || "0".equals(s)) return false;
        }
        return fallback;
    }
}
