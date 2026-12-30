package com.gen5w.launcher;

import com.android.launcher3.view.Launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.SystemClock;
import android.util.Log;

/**
 * Restores top-bar Home button functionality when Apple CarPlay (HKMC_DiPO) or Android Auto
 * (HKMC_GPM) is connected.
 *
 * When a projection session connects, both HKMC_DiPO and HKMC_GPM call
 * IModeManager.startHomeKeyControl(200), which causes ModeKeyDispatcher to block KEYCODE_HOME
 * and broadcast com.hkmc.mobis.action.HOME_BLOCK with PRIORITY=200. Both projection apps then
 * check whether CATEGORY_HOME resolves to hardcoded "com.android.launcher3.view.Launcher" and
 * silently ignore the press when a third-party launcher is the default Home app.
 *
 * This receiver strictly honors safety priorities (only acting on PRIORITY == 200) and only
 * launches MainActivity when com.gen5w.launcher is the user's selected default Home app.
 */
public final class HomeBlockReceiver extends BroadcastReceiver {
    private static final String TAG = "Gen5WHomeBlock";
    static final String ACTION_MOBIS_HOME_BLOCK = "com.hkmc.mobis.action.HOME_BLOCK";
    static final String EXTRA_PRIORITY = "PRIORITY";
    static final int CONNECTIVITY_HOME_PRIORITY = 200;
    private static final long DEBOUNCE_MS = 250L;

    private static volatile long lastHandledElapsedMs = 0L;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        if (!ACTION_MOBIS_HOME_BLOCK.equals(intent.getAction())) {
            return;
        }
        int priority = intent.getIntExtra(EXTRA_PRIORITY, -1);
        if (priority != CONNECTIVITY_HOME_PRIORITY) {
            // Never override higher-priority system locks (rear camera, valet, consent, eCall, etc.).
            return;
        }
        if (!isThisPackageDefaultHome(context)) {
            return;
        }

        long now = SystemClock.elapsedRealtime();
        if (now - lastHandledElapsedMs < DEBOUNCE_MS) {
            return;
        }
        if (!HomeRequests.begin(now)) return;
        lastHandledElapsedMs = now;

        try {
            Intent launch = new Intent(context, Launcher.class);
            launch.setAction(Intent.ACTION_MAIN);
            launch.addCategory(Intent.CATEGORY_HOME);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            context.startActivity(launch);
        } catch (Throwable t) {
            HomeRequests.clear();
            lastHandledElapsedMs = 0L;
            Log.w(TAG, "Failed to bring MainActivity to front on HOME_BLOCK: " + t);
        }
    }

    private static boolean isThisPackageDefaultHome(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            if (pm == null) {
                return false;
            }
            Intent homeIntent = new Intent(Intent.ACTION_MAIN);
            homeIntent.addCategory(Intent.CATEGORY_HOME);
            homeIntent.addCategory(Intent.CATEGORY_DEFAULT);
            ResolveInfo ri = pm.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY);
            return ri != null
                    && ri.activityInfo != null
                    && context.getPackageName().equals(ri.activityInfo.packageName);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
