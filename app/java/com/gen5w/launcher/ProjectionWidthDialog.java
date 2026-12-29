package com.gen5w.launcher;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.LinearLayout.LayoutParams;
import android.widget.TextView;

import com.gen5w.launcher.audio.SafeClickSoundPlayer;

final class ProjectionWidthDialog extends Dialog {
    private static final int ACCENT = 0xff7dd3fc, WHITE = 0xfff2f5f7, MUTED = 0xffb6c4ce;
    private final SafeClickSoundPlayer sound;
    private final TextView driver, status, refresh;
    private final TextView toggle;
    private final ProjectionSwitch projection;

    ProjectionWidthDialog(Context context, SafeClickSoundPlayer sound) {
        super(context, android.R.style.Theme_Holo_Dialog_NoActionBar);
        this.sound = sound;
        this.projection = new ProjectionSwitch(new ProjectionSwitch.Listener() {
            @Override
            public void changed(String notice) {
                update(notice);
            }
        });
        Window win = getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(0));
            win.setDimAmount(0.68f);
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(36, 22, 36, 24);
        body.setBackground(box(0xff141c24, 0xff58626a, 24));

        LinearLayout top = row(body, 74);
        top.addView(label("Phone Projection", 39, WHITE, true), fill());
        driver = label("", 27, ACCENT, true);
        top.addView(driver);
        TextView close = button(top, "Close", 148);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (ProjectionWidthDialog.this.sound != null) {
                    ProjectionWidthDialog.this.sound.playClick(v);
                }
                dismiss();
            }
        });
        body.addView(label("ON uses the full width. OFF allows the vehicle side panel.", 26, MUTED, false),
                new LayoutParams(-1, 55));

        LinearLayout line = row(body, 110);
        line.setPadding(22, 0, 18, 0);
        line.setBackground(box(0xff202b35, 0xff303e4a, 16));
        line.addView(label("Full Screen \u00b7 Android Auto + Apple CarPlay", 31, WHITE, true), fill());
        toggle = button(line, "\u2026", 168);
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (ProjectionWidthDialog.this.sound != null) {
                    ProjectionWidthDialog.this.sound.playClick(v);
                }
                projection.toggle();
            }
        });
        body.addView(label("Park and disconnect the phone or adapter before making changes.", 25, MUTED, false),
                new LayoutParams(-1, 59));
        LinearLayout bottom = row(body, 78);
        status = label("", 25, ACCENT, false);
        status.setMaxLines(2);
        bottom.addView(status, fill());
        refresh = button(bottom, "Refresh", 166);
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (ProjectionWidthDialog.this.sound != null) {
                    ProjectionWidthDialog.this.sound.playClick(v);
                }
                projection.refresh();
            }
        });
        setContentView(body);
        if (win != null) {
            win.setLayout(1060, LayoutParams.WRAP_CONTENT);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        projection.refresh();
    }

    @Override
    protected void onStop() {
        projection.reset();
        super.onStop();
    }

    private void update(String notice) {
        String key = projection.driver();
        driver.setText("driver1".equals(key) ? "Driver 1" : "driver2".equals(key) ? "Driver 2"
                : "guest".equals(key) ? "Guest" : "");
        toggle.setText(projection.label());
        toggle.setEnabled(projection.ready());
        toggle.setAlpha(projection.ready() ? 1f : 0.45f);
        boolean on = "ON".equals(projection.label());
        toggle.setTextColor(on ? 0xff0c1c30 : WHITE);
        toggle.setBackground(box(on ? ACCENT : 0xff17212b, on ? ACCENT : 0xff566775, 13));
        refresh.setEnabled(!projection.busy());
        refresh.setAlpha(projection.busy() ? 0.45f : 1f);
        status.setTextColor(projection.ready() || projection.busy() ? ACCENT : 0xffffb397);
        status.setText(projection.busy() ? "Checking vehicle settings\u2026"
                : (notice == null || notice.isEmpty())
                        ? "Tap the switch to change both systems for this profile." : notice);
    }

    private static LayoutParams fill() {
        return new LayoutParams(0, -1, 1f);
    }

    private LinearLayout row(LinearLayout body, int height) {
        LinearLayout line = new LinearLayout(getContext());
        line.setGravity(Gravity.CENTER_VERTICAL);
        body.addView(line, new LayoutParams(-1, height));
        return line;
    }

    private TextView label(String title, int size, int color, boolean bold) {
        TextView view = new TextView(getContext());
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setText(title);
        view.setTextColor(color);
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private TextView button(LinearLayout parent, String title, int width) {
        TextView view = label(title, 27, WHITE, true);
        view.setGravity(Gravity.CENTER);
        view.setBackground(box(0xff283745, 0xff526270, 13));
        LayoutParams size = new LayoutParams(width, 72);
        size.leftMargin = 14;
        parent.addView(view, size);
        return view;
    }

    private static GradientDrawable box(int fill, int border, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(2, border);
        d.setCornerRadius(radius);
        return d;
    }
}
