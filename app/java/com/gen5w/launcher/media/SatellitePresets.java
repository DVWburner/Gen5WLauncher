package com.gen5w.launcher.media;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

// North American RadioNA exposes one ordered pool of AM, FM and satellite presets.
final class SatellitePresets {
    private final TreeMap<Integer, Integer> slots = new TreeMap<Integer, Integer>();

    void add(int number, int band, int channel) {
        if (number >= 1 && number <= 40 && band == 3 && channel > 0 && channel <= 9999) {
            slots.put(Integer.valueOf(number), Integer.valueOf(channel));
        }
    }

    List<Integer> ordered() {
        List<Integer> result = new ArrayList<Integer>();
        for (Integer v : slots.values()) {
            if (!result.contains(v)) {
                result.add(v);
            }
        }
        return result;
    }

    int adjacent(int current, boolean forward) {
        List<Integer> list = ordered();
        if (list.isEmpty()) {
            return 0;
        }
        int pos = list.indexOf(Integer.valueOf(current));
        if (pos < 0) {
            return list.get(forward ? 0 : list.size() - 1).intValue();
        }
        if (list.size() == 1) {
            return 0;
        }
        return list.get((pos + (forward ? 1 : -1) + list.size()) % list.size()).intValue();
    }

    static SatellitePresets load(Context ctx) {
        SatellitePresets data = new SatellitePresets();
        Cursor cursor = ctx.getContentResolver().query(
                Uri.parse("content://com.hkmc.av.app.radiona/presets"),
                null, null, null, "preset_no");
        if (cursor == null) {
            return data;
        }
        try {
            int slot = cursor.getColumnIndexOrThrow("preset_no");
            int band = cursor.getColumnIndexOrThrow("band");
            int channel = cursor.getColumnIndexOrThrow("frequency");
            for (int i = 0; i < 128 && cursor.moveToNext(); i++) {
                data.add(cursor.getInt(slot), cursor.getInt(band), Station.integer(cursor.getString(channel)));
            }
        } finally {
            cursor.close();
        }
        return data;
    }
}
