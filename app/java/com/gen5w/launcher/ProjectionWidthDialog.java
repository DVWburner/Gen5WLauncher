package com.gen5w.launcher;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.LinearLayout.LayoutParams;
import android.widget.TextView;

final class ProjectionWidthDialog extends Dialog {
    private static final int ACCENT = 0xff7dd3fc, WHITE = 0xfff2f5f7, MUTED = 0xffb6c4ce;
    private final TextView driver, status, refresh;
    private final TextView toggle;
    private final ProjectionSwitch projection = new ProjectionSwitch(this::update);

    ProjectionWidthDialog(Context context) {
        super(context, android.R.style.Theme_Holo_Dialog_NoActionBar);
        getWindow().setBackgroundDrawable(new ColorDrawable(0));
        getWindow().setDimAmount(0.68f);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(36, 22, 36, 24);
        body.setBackground(box(0xff141c24, 0xff58626a, 24));

        LinearLayout top = row(body, 74);
        top.addView(label("Phone Projection", 39, WHITE, true), fill());
        driver = label("", 27, ACCENT, true);
        top.addView(driver);
        TextView close = button(top, "Close", 148);
        close.setOnClickListener(v -> dismiss());
        body.addView(label("ON uses the full width. OFF allows the vehicle side panel.", 26, MUTED, false),
                new LayoutParams(-1, 55));

        LinearLayout line = row(body, 110);
        line.setPadding(22, 0, 18, 0);
        line.setBackground(box(0xff202b35, 0xff303e4a, 16));
        line.addView(label("Full Screen · Android Auto + Apple CarPlay", 31, WHITE, true), fill());
        toggle = button(line, "…", 168);
        toggle.setOnClickListener(v -> projection.toggle());
        body.addView(label("Park and disconnect the phone or adapter before making changes.", 25, MUTED, false),
                new LayoutParams(-1, 59));
        LinearLayout bottom = row(body, 78);
        status = label("", 25, ACCENT, false);
        status.setMaxLines(2);
        bottom.addView(status, fill());
        refresh = button(bottom, "Refresh", 166);
        refresh.setOnClickListener(v -> projection.refresh());
        setContentView(body);
        getWindow().setLayout(1060, LayoutParams.WRAP_CONTENT);
    }

    @Override protected void onStart() {
        super.onStart();
        projection.refresh();
    }

    @Override protected void onStop() {
        projection.reset();
        super.onStop();
    }

    private void update(String notice) {
        String key = projection.driver();
        driver.setText("driver1".equals(key) ? "Driver 1" : "driver2".equals(key) ? "Driver 2"
                : "guest".equals(key) ? "Guest" : "");
        toggle.setText(projection.label());
        toggle.setEnabled(projection.ready());
        boolean on = "ON".equals(projection.label());
        toggle.setTextColor(on ? 0xff0c1c30 : WHITE);
        toggle.setBackground(box(on ? ACCENT : 0xff17212b, on ? ACCENT : 0xff566775, 13));
        refresh.setEnabled(!projection.busy());
        refresh.setAlpha(projection.busy() ? 0.45f : 1f);
        status.setTextColor(projection.ready() || projection.busy() ? ACCENT : 0xffffb397);
        status.setText(projection.busy() ? "Checking vehicle settings…" : notice.isEmpty()
                ? "Tap the switch to change both systems for this profile." : notice);
    }

    private static LayoutParams fill() { return new LayoutParams(0, -1, 1f); }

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
