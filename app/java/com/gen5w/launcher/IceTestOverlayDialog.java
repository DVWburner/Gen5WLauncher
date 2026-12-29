package com.gen5w.launcher;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.gen5w.launcher.audio.SafeClickSoundPlayer;
import com.gen5w.launcher.ipc.IceEngineNormalizer;
import com.gen5w.launcher.ipc.TelemetryModel;
import com.gen5w.launcher.ipc.TemperatureNormalizer;
import com.gen5w.launcher.model.DistanceUnitNormalizer;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Strictly foreground-scoped, 100% read-only live ICE / Gas / N-Series engine telemetry test dialog.
 * Displays decoded values plus raw verification hex and a manual 1-shot USB snapshot exporter
 * (contains ONLY the displayed decoded + raw hex lines; zero PII or getprop dumps).
 */
final class IceTestOverlayDialog extends FrameLayout {
    interface Actions {
        void onCloseRequested();
    }

    private static final String SNAPSHOT_FILENAME = "gen5w-ice-test-snapshot.txt";
    private static final String[] USB_MOUNT_CANDIDATES = {
            "/storage/usb0",
            "/storage/usb1",
            "/storage/usb2",
            "/mnt/usb0",
            "/mnt/usb1",
            "/mnt/media_rw/usb0",
            "/mnt/media_rw/usb1"
    };

    private final SafeClickSoundPlayer sound;
    private final Actions actions;
    private final String appVersionName;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final TextView leftColumnView;
    private final TextView rightColumnView;
    private final TextView footerStatusView;
    private final TextView footerHexView;
    private final TextView saveSnapshotBtn;

    private volatile TelemetryModel.Snapshot lastSnapshot = TelemetryModel.Snapshot.EMPTY;
    private volatile boolean saveInFlight = false;

    IceTestOverlayDialog(Context context, SafeClickSoundPlayer sound, String appVersionName, Actions actions) {
        super(context);
        this.sound = sound;
        this.appVersionName = appVersionName == null ? "" : appVersionName;
        this.actions = actions;
        setBackgroundColor(0xEE060B12);
        setClickable(true);

        LinearLayout shell = new LinearLayout(context);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setPadding(36, 22, 36, 20);
        addView(shell, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Header bar
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, 14);

        LinearLayout titleCol = new LinearLayout(context);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(context);
        title.setText("ICE / Engine Telemetry Test (Read-Only)");
        title.setTextColor(0xFFFFFFFF);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26f);
        TextView subtitle = new TextView(context);
        subtitle.setText("Demand-gated INModeListener + HSCAN/BCM getters \u2022 Auto-unregisters on close");
        subtitle.setTextColor(0xFF94A3B8);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f);
        titleCol.addView(title);
        titleCol.addView(subtitle);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        saveSnapshotBtn = makeBtn(context, "Copy / Save 1-Shot Snapshot to USB", 0xFF065F46, 0xFF10B981);
        saveSnapshotBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                IceTestOverlayDialog.this.sound.playClick(v);
                exportOneShotSnapshot();
            }
        });
        LinearLayout.LayoutParams sbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbp.rightMargin = 12;
        header.addView(saveSnapshotBtn, sbp);

        TextView closeBtn = makeBtn(context, "Close", 0xFF1E293B, 0xFF64748B);
        closeBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                IceTestOverlayDialog.this.sound.playClick(v);
                IceTestOverlayDialog.this.actions.onCloseRequested();
            }
        });
        header.addView(closeBtn);
        shell.addView(header);

        // Main 2-column decoded body
        ScrollView scroll = new ScrollView(context);
        LinearLayout bodyWrap = new LinearLayout(context);
        bodyWrap.setOrientation(LinearLayout.VERTICAL);

        LinearLayout cols = new LinearLayout(context);
        cols.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout leftCard = makeCard(context);
        leftCard.setOrientation(LinearLayout.VERTICAL);
        addHeading(context, leftCard, "Engine & Performance (INModeListener + BCM)");
        leftColumnView = addMono(context, leftCard, "Waiting for live engine telemetry...");

        LinearLayout rightCard = makeCard(context);
        rightCard.setOrientation(LinearLayout.VERTICAL);
        addHeading(context, rightCard, "Fuel, Range & Drivetrain (ITM_HSCANService)");
        rightColumnView = addMono(context, rightCard, "Waiting for live fuel/gear telemetry...");

        LinearLayout.LayoutParams lcp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lcp.rightMargin = 16;
        cols.addView(leftCard, lcp);
        cols.addView(rightCard, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bodyWrap.addView(cols);

        // Verification footer card
        LinearLayout footerCard = makeCard(context);
        footerCard.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams fcp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fcp.topMargin = 14;
        addHeading(context, footerCard, "Verification Footer (Raw Callback Hex)");
        footerStatusView = addMono(context, footerCard, "Listener Status : Waiting...");
        footerStatusView.setTextColor(0xFF7DD3FC);
        footerHexView = addMono(context, footerCard, "POWER   : --\nTHERMAL : --\nGFORCE  : --");
        LinearLayout.LayoutParams fhp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fhp.topMargin = 6;
        footerHexView.setLayoutParams(fhp);
        bodyWrap.addView(footerCard, fcp);

        scroll.addView(bodyWrap);
        shell.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    void update(TelemetryModel.Snapshot snap) {
        TelemetryModel.Snapshot s = snap != null ? snap : TelemetryModel.Snapshot.EMPTY;
        lastSnapshot = s;

        boolean carIsC = TemperatureNormalizer.resolveCarCelsius(s.getRaw("climate.temp_unit"), false);
        boolean carMiles = DistanceUnitNormalizer.resolveCarMiles(s.getRaw("distance.unit"), true);

        StringBuilder left = new StringBuilder();
        left.append(fmtRow("RPM", formatNumericUnit(s.getRaw(IceEngineNormalizer.KEY_RPM), " rpm", 0)));
        left.append(fmtRow("Oil Temp", formatTemp(s.getRaw(IceEngineNormalizer.KEY_OIL_TEMP), carIsC)));
        left.append(fmtRow("Coolant Temp", formatTemp(s.getRaw(IceEngineNormalizer.KEY_COOLANT_TEMP), carIsC)));
        left.append(fmtRow("Boost", formatNumericUnit(s.getRaw(IceEngineNormalizer.KEY_BOOST_PSI), " psi", 1)));
        left.append(fmtRow("Power", formatNumericUnit(s.getRaw(IceEngineNormalizer.KEY_POWER_HP), " hp", 0)));
        left.append(fmtRow("Torque", formatNumericUnit(s.getRaw(IceEngineNormalizer.KEY_TORQUE_LBFT), " lb-ft", 0)));
        left.append(fmtRow("G-Force Long", formatNumericUnit(s.getRaw(IceEngineNormalizer.KEY_G_LONG), " G", 2)));
        left.append(fmtRow("G-Force Lat", formatNumericUnit(s.getRaw(IceEngineNormalizer.KEY_G_LAT), " G", 2)));
        left.append(fmtRow("Drive Mode", s.getRaw(IceEngineNormalizer.KEY_DRIVE_MODE)));
        left.append(fmtRow("Engine Running", fmtBinary(s.getRaw(IceEngineNormalizer.KEY_RUNNING), "RUNNING", "OFF")));
        left.append(fmtRow("Check Engine MIL", fmtBinary(s.getRaw(IceEngineNormalizer.KEY_MIL), "CHECK ENG", "OK")));
        left.append(fmtRow("Oil Status (raw)", s.getRaw(IceEngineNormalizer.KEY_OIL_STATUS)));
        leftColumnView.setText(left.toString().trim());

        StringBuilder right = new StringBuilder();
        right.append(fmtRow("Fuel Level", formatSuffixIfPresent(s.getRaw(IceEngineNormalizer.KEY_FUEL_LEVEL), "%")));
        right.append(fmtRow("Display Fuel", s.getRaw(IceEngineNormalizer.KEY_FUEL_DISP_LEVEL)));
        right.append(fmtRow("Fuel Range (DTE)", formatDistanceKm(s.getRaw(IceEngineNormalizer.KEY_FUEL_RANGE), carMiles)));
        right.append(fmtRow("Avg Economy", formatEconomy(
                s.getRaw(IceEngineNormalizer.KEY_FUEL_AVG_ECONOMY),
                s.getRaw(IceEngineNormalizer.KEY_FUEL_AVG_ECONOMY_UNIT))));
        right.append(fmtRow("Low Fuel Warn", fmtBinary(s.getRaw(IceEngineNormalizer.KEY_FUEL_LOW_WARN), "LOW", "OK")));
        right.append(fmtRow("Gear Position", s.getRaw(IceEngineNormalizer.KEY_GEAR_POSITION)));
        right.append(fmtRow("Gear Park", !s.connected ? "--" : (s.isInPark() ? "PARK" : "DRIVE")));
        right.append(fmtRow("Car Temp Unit", carIsC ? "\u00B0C" : "\u00B0F"));
        right.append(fmtRow("Car Dist Unit", carMiles ? "mi / mph" : "km / km/h"));
        right.append(fmtRow("Vehicle Bus", s.connected ? "CONNECTED" : ("DISCONNECTED (" + s.error + ")")));
        rightColumnView.setText(right.toString().trim());

        String status = s.getRaw(IceEngineNormalizer.KEY_NMODE_STATUS);
        footerStatusView.setText("Listener Status : " + ("--".equals(status) ? "WAITING FOR POLL..." : status));
        StringBuilder hex = new StringBuilder();
        hex.append("POWER   (8B) : ").append(s.getRaw(IceEngineNormalizer.KEY_RAW_POWER_HEX)).append('\n');
        hex.append("THERMAL (2B) : ").append(s.getRaw(IceEngineNormalizer.KEY_RAW_THERMAL_HEX)).append('\n');
        hex.append("GFORCE  (8B) : ").append(s.getRaw(IceEngineNormalizer.KEY_RAW_GFORCE_HEX));
        footerHexView.setText(hex.toString());
    }

    private void exportOneShotSnapshot() {
        if (saveInFlight) {
            return;
        }
        saveInFlight = true;
        saveSnapshotBtn.setEnabled(false);
        saveSnapshotBtn.setAlpha(0.55f);
        saveSnapshotBtn.setText("Capturing 3-Sample Burst...");

        final Context appCtx = getContext().getApplicationContext();
        final TelemetryModel.Snapshot firstSnap = lastSnapshot;

        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                // Capture 3 live frames ~600ms apart (> HomeSwitcher 500ms extended poll) for distinct frame deltas
                final String[] burstPower = new String[3];
                final String[] burstGForce = new String[3];
                burstPower[0] = firstSnap.getRaw(IceEngineNormalizer.KEY_RAW_POWER_HEX);
                burstGForce[0] = firstSnap.getRaw(IceEngineNormalizer.KEY_RAW_GFORCE_HEX);
                for (int i = 1; i < 3; i++) {
                    try {
                        Thread.sleep(600L);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    TelemetryModel.Snapshot cur = lastSnapshot;
                    burstPower[i] = cur.getRaw(IceEngineNormalizer.KEY_RAW_POWER_HEX);
                    burstGForce[i] = cur.getRaw(IceEngineNormalizer.KEY_RAW_GFORCE_HEX);
                }

                final TelemetryModel.Snapshot finalSnap = lastSnapshot;
                final String snapshotText = buildSnapshotText(finalSnap, burstPower, burstGForce);

                File savedFile = null;
                String errMsg = null;
                try {
                    File usbRoot = findWritableUsbRoot();
                    if (usbRoot != null) {
                        File outFile = new File(usbRoot, SNAPSHOT_FILENAME);
                        FileOutputStream fos = new FileOutputStream(outFile, false);
                        try {
                            fos.write(snapshotText.getBytes("UTF-8"));
                            fos.getFD().sync();
                        } finally {
                            fos.close();
                        }
                        savedFile = outFile;
                    }
                } catch (Throwable ex) {
                    errMsg = ex.getMessage();
                }

                final File fSaved = savedFile;
                final String fErr = errMsg;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        copyToClipboard(appCtx, snapshotText);
                        saveInFlight = false;
                        saveSnapshotBtn.setEnabled(true);
                        saveSnapshotBtn.setAlpha(1.0f);
                        saveSnapshotBtn.setText("Copy / Save 1-Shot Snapshot to USB");
                        if (fSaved != null) {
                            Toast.makeText(appCtx,
                                    "Saved " + fSaved.getAbsolutePath() + " (3-sample burst, also copied)",
                                    Toast.LENGTH_LONG).show();
                        } else if (fErr != null && !fErr.isEmpty()) {
                            Toast.makeText(appCtx,
                                    "USB write failed (" + fErr + ") — snapshot copied to clipboard",
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(appCtx,
                                    "No writable USB drive detected — snapshot copied to clipboard",
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "gen5w-ice-snapshot");
        t.setDaemon(true);
        t.start();
    }

    private String buildSnapshotText(TelemetryModel.Snapshot s, String[] burstPower, String[] burstGForce) {
        boolean carIsC = TemperatureNormalizer.resolveCarCelsius(s.getRaw("climate.temp_unit"), false);
        boolean carMiles = DistanceUnitNormalizer.resolveCarMiles(s.getRaw("distance.unit"), true);
        String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());

        StringBuilder sb = new StringBuilder();
        sb.append("Gen5WLauncher ICE Test 1-Shot Snapshot\n");
        sb.append("version=").append(appVersionName).append('\n');
        sb.append("time=").append(ts).append('\n');
        sb.append("units_temp=").append(carIsC ? "C" : "F")
                .append(" units_dist=").append(carMiles ? "mi" : "km").append('\n');
        sb.append('\n');
        sb.append("rpm=").append(formatNumericUnit(s.getRaw(IceEngineNormalizer.KEY_RPM), " rpm", 0)).append('\n');
        sb.append("oil_temp=").append(formatTemp(s.getRaw(IceEngineNormalizer.KEY_OIL_TEMP), carIsC))
                .append(" (raw_c=").append(s.getRaw(IceEngineNormalizer.KEY_OIL_TEMP)).append(")\n");
        sb.append("coolant_temp=").append(formatTemp(s.getRaw(IceEngineNormalizer.KEY_COOLANT_TEMP), carIsC))
                .append(" (raw_c=").append(s.getRaw(IceEngineNormalizer.KEY_COOLANT_TEMP)).append(")\n");
        sb.append("boost_psi=").append(formatNumericUnit(s.getRaw(IceEngineNormalizer.KEY_BOOST_PSI), " psi", 1)).append('\n');
        sb.append("power_hp=").append(formatNumericUnit(s.getRaw(IceEngineNormalizer.KEY_POWER_HP), " hp", 0)).append('\n');
        sb.append("torque_lbft=").append(formatNumericUnit(s.getRaw(IceEngineNormalizer.KEY_TORQUE_LBFT), " lb-ft", 0)).append('\n');
        sb.append("g_long=").append(formatNumericUnit(s.getRaw(IceEngineNormalizer.KEY_G_LONG), " G", 2)).append('\n');
        sb.append("g_lat=").append(formatNumericUnit(s.getRaw(IceEngineNormalizer.KEY_G_LAT), " G", 2)).append('\n');
        sb.append("drive_mode=").append(s.getRaw(IceEngineNormalizer.KEY_DRIVE_MODE)).append('\n');
        sb.append("engine_running=").append(fmtBinary(s.getRaw(IceEngineNormalizer.KEY_RUNNING), "RUNNING", "OFF")).append('\n');
        sb.append("engine_mil=").append(fmtBinary(s.getRaw(IceEngineNormalizer.KEY_MIL), "CHECK ENG", "OK")).append('\n');
        sb.append("engine_oil_status=").append(s.getRaw(IceEngineNormalizer.KEY_OIL_STATUS)).append('\n');
        sb.append("fuel_level=").append(s.getRaw(IceEngineNormalizer.KEY_FUEL_LEVEL)).append('\n');
        sb.append("fuel_disp_level=").append(s.getRaw(IceEngineNormalizer.KEY_FUEL_DISP_LEVEL)).append('\n');
        sb.append("fuel_range=").append(formatDistanceKm(s.getRaw(IceEngineNormalizer.KEY_FUEL_RANGE), carMiles))
                .append(" (raw_km=").append(s.getRaw(IceEngineNormalizer.KEY_FUEL_RANGE)).append(")\n");
        sb.append("fuel_avg_economy=").append(formatEconomy(
                s.getRaw(IceEngineNormalizer.KEY_FUEL_AVG_ECONOMY),
                s.getRaw(IceEngineNormalizer.KEY_FUEL_AVG_ECONOMY_UNIT))).append('\n');
        sb.append("fuel_low_warn=").append(fmtBinary(s.getRaw(IceEngineNormalizer.KEY_FUEL_LOW_WARN), "LOW", "OK")).append('\n');
        sb.append("gear_position=").append(s.getRaw(IceEngineNormalizer.KEY_GEAR_POSITION)).append('\n');
        sb.append('\n');
        sb.append("nmode_status=").append(s.getRaw(IceEngineNormalizer.KEY_NMODE_STATUS)).append('\n');
        sb.append("raw_power_hex=").append(s.getRaw(IceEngineNormalizer.KEY_RAW_POWER_HEX)).append('\n');
        sb.append("raw_thermal_hex=").append(s.getRaw(IceEngineNormalizer.KEY_RAW_THERMAL_HEX)).append('\n');
        sb.append("raw_gforce_hex=").append(s.getRaw(IceEngineNormalizer.KEY_RAW_GFORCE_HEX)).append('\n');
        if (burstPower != null && burstGForce != null) {
            sb.append('\n');
            for (int i = 0; i < burstPower.length && i < burstGForce.length; i++) {
                String p = burstPower[i] != null ? burstPower[i] : "--";
                String g = burstGForce[i] != null ? burstGForce[i] : "--";
                sb.append("burst_").append(i + 1).append("_power_hex=").append(p).append('\n');
                sb.append("burst_").append(i + 1).append("_gforce_hex=").append(g).append('\n');
            }
        }
        return sb.toString();
    }

    private static void copyToClipboard(Context ctx, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Gen5W ICE Snapshot", text));
            }
        } catch (Throwable ignored) {
        }
    }

    private static File findWritableUsbRoot() {
        for (String p : USB_MOUNT_CANDIDATES) {
            File d = new File(p);
            if (d.isDirectory() && d.canWrite()) {
                return d;
            }
        }
        return null;
    }

    private static String fmtRow(String label, String val) {
        return String.format(Locale.US, "%-17s : %s\n", label, val == null ? "--" : val);
    }

    private static String formatTemp(String rawC, boolean carIsC) {
        if (rawC == null || "--".equals(rawC)) {
            return "--" + (carIsC ? "\u00B0C" : "\u00B0F");
        }
        try {
            float c = Float.parseFloat(rawC);
            if (carIsC) {
                return TemperatureNormalizer.formatCompact(c) + "\u00B0C";
            }
            float f = c * 9f / 5f + 32f;
            return TemperatureNormalizer.formatCompact(f) + "\u00B0F";
        } catch (NumberFormatException ignored) {
            return rawC;
        }
    }

    private static String formatDistanceKm(String rawKm, boolean useMiles) {
        String suff = useMiles ? " mi" : " km";
        if (rawKm == null || "--".equals(rawKm)) {
            return "--" + suff;
        }
        try {
            double km = Double.parseDouble(rawKm);
            double v = useMiles ? (km * DistanceUnitNormalizer.KM_TO_MI) : km;
            return Math.round(v) + suff;
        } catch (NumberFormatException ignored) {
            return rawKm + suff;
        }
    }

    private static String formatEconomy(String val, String unit) {
        if (val == null || "--".equals(val)) {
            return "--";
        }
        if (unit == null || "--".equals(unit) || unit.isEmpty()) {
            return val;
        }
        return val + " " + unit;
    }

    private static String formatNumericUnit(String raw, String suffix, int decimals) {
        if (raw == null || "--".equals(raw)) {
            return "--" + suffix;
        }
        try {
            double v = Double.parseDouble(raw);
            if (decimals == 0) {
                return Math.round(v) + suffix;
            }
            if (decimals == 1) {
                return String.format(Locale.US, "%.1f", v) + suffix;
            }
            return String.format(Locale.US, "%.2f", v) + suffix;
        } catch (NumberFormatException ignored) {
            return raw + suffix;
        }
    }

    private static String formatSuffixIfPresent(String raw, String suffix) {
        if (raw == null || "--".equals(raw)) {
            return "--" + suffix;
        }
        return raw + suffix;
    }

    private static String fmtBinary(String raw, String oneLabel, String zeroLabel) {
        if (raw == null || "--".equals(raw)) {
            return "--";
        }
        return "1".equals(raw) ? oneLabel : zeroLabel;
    }

    private static LinearLayout makeCard(Context c) {
        LinearLayout ll = new LinearLayout(c);
        ll.setPadding(22, 16, 22, 16);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(0xD80E1726);
        gd.setCornerRadius(18f);
        gd.setStroke(2, 0x44477BA8);
        ll.setBackground(gd);
        return ll;
    }

    private static TextView addHeading(Context c, LinearLayout parent, String text) {
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextColor(0xFFFFFFFF);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, 19f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = 8;
        parent.addView(tv, lp);
        return tv;
    }

    private static TextView addMono(Context c, LinearLayout parent, String text) {
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextColor(0xFFCBD5E1);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f);
        parent.addView(tv);
        return tv;
    }

    private static TextView makeBtn(Context c, String text, int bg, int border) {
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextColor(0xFFFFFFFF);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(18, 12, 18, 12);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bg);
        gd.setCornerRadius(14f);
        gd.setStroke(2, border);
        tv.setBackground(gd);
        return tv;
    }
}
