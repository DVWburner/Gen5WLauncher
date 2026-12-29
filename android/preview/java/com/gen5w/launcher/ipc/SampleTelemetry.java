package com.gen5w.launcher.ipc;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** Construct the same snapshot the renderer consumes without starting the vehicle poller. */
public final class SampleTelemetry {
    public static TelemetryModel.Snapshot from(JSONObject values) {
        Map<String, String> samples = new HashMap<>();
        for (Iterator<String> keys = values.keys(); keys.hasNext();) {
            String key = keys.next();
            samples.put(key, values.optString(key));
        }
        return new TelemetryModel.Snapshot(true, samples, "");
    }
}
