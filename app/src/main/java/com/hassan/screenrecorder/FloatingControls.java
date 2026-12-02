package com.hassan.screenrecorder;

import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.LinearLayout;

/**
 * Floating icon controls, compact bar anchored bottom-right like the Xiaomi recorder.
 * Icons carry TalkBack labels; the window is focusable so both buttons are reachable.
 */
public final class FloatingControls {
    private final Context ctx;
    private final WindowManager wm;
    private LinearLayout view;
    private ImageButton pauseBtn;
    private volatile boolean pausedNow;

    public FloatingControls(Context ctx) {
        this.ctx = ctx;
        this.wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
    }

    /** Not focusable: an overlay that takes input focus swallows the Back key (and TalkBack's Back
     *  gesture) meant for the app underneath. Accessibility focus on its buttons is unaffected. */
    static final int OVERLAY_FLAGS = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;

    public void show() {
        view = buildView();
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                OVERLAY_FLAGS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.x = 24;
        lp.y = 48;
        try {
            wm.addView(view, lp);
        } catch (RuntimeException e) {
            // Overlay permission revoked between check and show, or the window was
            // rejected: recording must continue. Stop stays available in-app and
            // via the service notification.
            view = null;
        }
    }

    /** Builds the control bar view (separated so tests can render it). */
    LinearLayout buildView() {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE620262E); // near-black, high contrast behind white icons
        bg.setCornerRadius(48);
        bar.setBackground(bg);
        int pad = (int) (10 * ctx.getResources().getDisplayMetrics().density);
        bar.setPadding(pad, pad, pad, pad);
        // names the window for TalkBack: "مسجل الشاشة" first, then pause, then stop
        bar.setAccessibilityPaneTitle("مسجل الشاشة");
        bar.setContentDescription("مسجل الشاشة");
        bar.setScreenReaderFocusable(false);

        pauseBtn = iconButton(com.hassan.screenrecorder.R.drawable.ic_pause, "إيقاف مؤقت للتسجيل");
        pauseBtn.setOnClickListener(v -> {
            Intent i = new Intent(ctx, RecorderService.class);
            i.setAction(pausedNow ? RecorderService.ACTION_RESUME : RecorderService.ACTION_PAUSE);
            ctx.startService(i);
        });
        bar.addView(pauseBtn);

        ImageButton stopBtn = iconButton(com.hassan.screenrecorder.R.drawable.ic_stop, "إيقاف التسجيل وحفظه");
        stopBtn.setOnClickListener(v -> {
            Intent i = new Intent(ctx, RecorderService.class);
            i.setAction(RecorderService.ACTION_STOP);
            ctx.startService(i);
        });
        bar.addView(stopBtn);
        return bar;
    }

    private ImageButton iconButton(int icon, String spoken) {
        ImageButton b = new ImageButton(ctx);
        b.setImageResource(icon);
        b.setContentDescription(spoken);
        b.setBackgroundColor(0x00000000);
        int size = (int) (56 * ctx.getResources().getDisplayMetrics().density);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.setMargins(6, 0, 6, 0);
        b.setLayoutParams(lp);
        return b;
    }

    public void setPaused(boolean paused) {
        pausedNow = paused;
        if (view == null) return; // show() failed or not called; nothing on screen
        if (pauseBtn != null) {
            pauseBtn.setImageResource(paused ? com.hassan.screenrecorder.R.drawable.ic_play
                    : com.hassan.screenrecorder.R.drawable.ic_pause);
            pauseBtn.setContentDescription(paused ? "استئناف التسجيل" : "إيقاف مؤقت للتسجيل");
        }
    }

    public void hide() {
        if (view != null) {
            try { wm.removeView(view); } catch (Exception ignored) { }
            view = null;
        }
    }
}
