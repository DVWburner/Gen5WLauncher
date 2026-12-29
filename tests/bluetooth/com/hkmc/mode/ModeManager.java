package com.hkmc.mode;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;

public class ModeManager {
    public static int mode = -1;
    public static boolean failDown;
    public static final List<String> calls = new ArrayList<>();

    public ModeManager(Context context) {}

    public int getCurrentMode() {
        return mode;
    }

    public void handleKeyForService(int action, int key, int flags, int device, int repeat, boolean handled) {
        if (flags != 0 || device != 1 || repeat != 0 || handled) {
            throw new AssertionError("panel arguments");
        }
        calls.add(key + "/" + action);
        if (failDown && action == 0) {
            throw new IllegalStateException();
        }
    }
}
