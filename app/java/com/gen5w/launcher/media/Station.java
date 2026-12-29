package com.gen5w.launcher.media;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Stable station identity, separate from the changing song/title fields. */
final class Station {
    static final int CACHE = 1, ALBUM = 2, LOGO = 3;
    private static final Pattern SXM_CH_PATTERN =
            Pattern.compile("(?i)^(?:CH(?:ANNEL)?|SXM)\\s*#?\\s*(\\d{1,4})(?:\\s|$)");

    final boolean satellite;
    final int number; // FM in 10 kHz units. SiriusXM in channel numbers.
    final int hd;
    final String key;
    final String song;

    Station(boolean satellite, int number, int hd, String song) {
        this.satellite = satellite;
        this.number = number;
        this.hd = hd;
        this.key = satellite ? "sxm-" + number : "fm-" + number + "-hd" + hd;
        this.song = song;
    }

    private static String text(Object v) {
        return v == null ? "" : v.toString().trim();
    }

    static int integer(Object v) {
        try {
            return Integer.parseInt(text(v));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static int fm(Object v) {
        try {
            double n = Double.parseDouble(text(v).toUpperCase(Locale.US).replace("FM", "").trim());
            if (n >= 87500 && n <= 108000) {
                n /= 10;
            } else if (n >= 875 && n <= 1080) {
                n *= 10;
            } else if (n >= 87.5 && n <= 108) {
                n *= 100;
            }
            return n >= 8750 && n <= 10800 ? (int) Math.round(n) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static Station parse(boolean sxm, Map<String, Object> ex, Station old) {
        if (ex == null) {
            return null;
        }
        boolean sameBand = old != null && old.satellite == sxm;
        String field = sxm ? "channel_no" : "frq_total";
        int n = sxm ? integer(ex.get(field)) : fm(ex.get(field));
        if (sxm && n <= 0) {
            for (String k : new String[] { "channel_no", "channel_name", "sxm_info", "title_name" }) {
                Matcher m = SXM_CH_PATTERN.matcher(text(ex.get(k)));
                if (m.find()) {
                    n = integer(m.group(1));
                    break;
                }
            }
        }
        if (n <= 0 && sameBand && !ex.containsKey(field)) {
            n = old.number;
        }
        if (n <= 0 || (sxm && n > 9999)) {
            return null;
        }
        boolean sameNumber = sameBand && old.number == n;
        int sub = 0;
        if (!sxm) {
            sub = integer(ex.get("HDradio_num"));
            if (sameNumber && !ex.containsKey("HDradio_num")) {
                sub = old.hd;
            }
            if (sub < 0 || sub > 8) {
                return null;
            }
        }
        String song = text(ex.get("title_name"));
        if (song.isEmpty()) {
            song = text(ex.get("sxm_info"));
        }
        if (song.isEmpty() && sameNumber && sub == old.hd) {
            song = old.song;
        }
        return new Station(sxm, n, sub, song);
    }

    // No subchannel in the common logo_<frequency>.png format.
    boolean matchesFile(String path) {
        if (satellite || hd > 1 || path == null) {
            return false;
        }
        int i = path.lastIndexOf('_');
        int end = path.lastIndexOf('.');
        if (i < 0 || end <= i + 1) {
            return false;
        }
        int raw = integer(path.substring(i + 1, end));
        return raw >= 875 && fm(raw) == number;
    }

    boolean accepts(int channel) {
        return satellite && channel == number;
    }
}
