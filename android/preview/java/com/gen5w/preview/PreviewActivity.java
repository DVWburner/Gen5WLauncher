package com.gen5w.preview;

import android.app.Activity;
import android.os.Bundle;
import android.os.FileObserver;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.gen5w.launcher.ipc.SampleTelemetry;
import com.gen5w.launcher.ipc.TelemetryModel;
import com.gen5w.launcher.model.ActionSpec;
import com.gen5w.launcher.model.LayoutNode;
import com.gen5w.launcher.model.ThemePack;
import com.gen5w.launcher.render.AssetResolver;
import com.gen5w.launcher.render.BackgroundHostView;
import com.gen5w.launcher.render.HorizontalPagerView;
import com.gen5w.launcher.render.LayoutEngine;
import com.gen5w.launcher.render.SafeThemeZipExtractor;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class PreviewActivity extends Activity implements LayoutEngine.ActionHandler {
    private static final int WIDTH = 1920, HEIGHT = 720;
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private FileObserver observer;
    private String extractedAssets;
    private FrameLayout display;
    private TextView message;
    private BackgroundHostView background;
    private LayoutEngine.Bindings bindings;
    private String renderedAssets;
    private String renderedLayout;
    private boolean active;
    private final Runnable clock = new Runnable() {
        @Override public void run() {
            if (bindings != null) bindings.updateClock();
            display.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout window = new FrameLayout(this);
        window.setKeepScreenOn(true);
        window.setBackgroundColor(0xff000000);
        display = new FrameLayout(this);
        display.setBackgroundColor(0xff05070b);
        window.addView(display, new FrameLayout.LayoutParams(WIDTH, HEIGHT, Gravity.CENTER));
        window.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            float scale = Math.min((r - l) / (float) WIDTH, (b - t) / (float) HEIGHT);
            display.setScaleX(scale);
            display.setScaleY(scale);
        });
        message = label("Open a project in Gen5W Studio to start previewing.");
        window.addView(message, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        setContentView(window);

        observer = new FileObserver(getFilesDir().getPath(), FileObserver.MOVED_TO) {
            @Override public void onEvent(int event, String path) {
                if ("state.json".equals(path)) runOnUiThread(() -> {
                    if (active) loader.execute(PreviewActivity.this::readState);
                });
            }
        };
    }

    private TextView label(String text) {
        TextView view = new TextView(this);
        view.setGravity(Gravity.CENTER);
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, 30);
        view.setTextColor(0xffdce4f0);
        view.setBackgroundColor(0xff05070b);
        view.setText(text);
        return view;
    }

    // adb publishes assets first, then atomically replaces state.json. Read it again on resume
    // so missed notifications and activity recreation never require another edit in Studio.
    private void readState() {
        File state = new File(getFilesDir(), "state.json");
        if (!state.isFile()) return;
        try {
            JSONObject data = new JSONObject(new String(Files.readAllBytes(state.toPath()), StandardCharsets.UTF_8));
            File packDir = new File(getFilesDir(), "pack");
            String assets = data.getString("assets");
            if (!assets.equals(extractedAssets)) {
                SafeThemeZipExtractor.extractSafely(new File(getFilesDir(), "pack.zip"), packDir);
                extractedAssets = assets;
            }
            String layout = data.getJSONObject("layout").toString();
            ThemePack pack = ThemePack.fromJson(layout, "Studio", packDir.getAbsolutePath());
            TelemetryModel.Snapshot telemetry = SampleTelemetry.from(data.getJSONObject("telemetry"));
            JSONObject pages = data.getJSONObject("pages");
            runOnUiThread(() -> {
                if (!active) return;
                try {
                    if (!assets.equals(renderedAssets) || !layout.equals(renderedLayout)) {
                        rebuild(pack);
                        renderedAssets = assets;
                        renderedLayout = layout;
                    }
                    bindings.updateTelemetry(telemetry);
                    bindings.updateClock();
                    for (HorizontalPagerView pager : bindings.pagers) {
                        for (int i = 0; i < pager.getPageCount(); i++) {
                            Object id = pager.getChildAt(i).getTag();
                            if (id instanceof String && pages.has((String) id)) pager.setCurrentPage(i, false);
                        }
                    }
                    message.setVisibility(View.GONE);
                } catch (RuntimeException e) {
                    report(e);
                }
            });
        } catch (Exception e) {
            report(e);
        }
    }

    private void report(Exception e) {
        Log.e("Gen5WPreview", "Preview failed", e);
        runOnUiThread(() -> {
            message.setText("Preview failed: " + e.getMessage());
            message.setVisibility(View.VISIBLE);
        });
    }

    private void rebuild(ThemePack pack) {
        int bar = pack.tokens.showSystemBar ? 90 : 0;
        int height = HEIGHT - bar;
        AssetResolver resolver = new AssetResolver(this, pack.baseDir);
        LayoutEngine.Bindings[] result = new LayoutEngine.Bindings[1];
        View root = LayoutEngine.build(this, pack, resolver, WIDTH, height, this, result);
        if (bindings != null) bindings.release();
        if (background != null) background.setPaused(true);
        display.removeAllViews();
        bindings = result[0];
        background = new BackgroundHostView(this);
        background.setSpec(pack.background, resolver);
        if (bar > 0) display.addView(label("Gen5W   ·   System bar preview"), WIDTH, bar);
        display.addView(background, new FrameLayout.LayoutParams(WIDTH, height, Gravity.BOTTOM));
        display.addView(root, new FrameLayout.LayoutParams(WIDTH, height, Gravity.BOTTOM));
    }

    @Override public void onAction(View view, LayoutNode node, ActionSpec action) {
        if (action != null && "goto_page".equals(action.type)) bindings.navigateToPage(action.cmd);
    }

    @Override public boolean onLongAction(View view, LayoutNode node, ActionSpec action) {
        return false;
    }

    @Override protected void onResume() {
        super.onResume();
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        active = true;
        if (bindings != null) bindings.setAnimationsActive(true);
        if (background != null) background.setPaused(false);
        display.post(clock);
        observer.startWatching();
        loader.execute(this::readState);
    }

    @Override protected void onPause() {
        active = false;
        observer.stopWatching();
        display.removeCallbacks(clock);
        if (bindings != null) bindings.setAnimationsActive(false);
        if (background != null) background.setPaused(true);
        super.onPause();
    }

    @Override protected void onDestroy() {
        loader.shutdownNow();
        if (bindings != null) bindings.release();
        super.onDestroy();
    }
}
