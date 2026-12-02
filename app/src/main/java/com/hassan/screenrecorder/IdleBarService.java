package com.hassan.screenrecorder;

import android.app.ActivityManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;

/**
 * After a recording ends, keeps a small floating bar with two buttons: "بدء التسجيل" (opens the
 * app and goes straight to the system screen-capture consent, using the last chosen audio source)
 * and "خروج" (closes the app screens and this bar). Plain started service with one overlay window;
 * it never records and holds no audio or projection resources. Needs the overlay permission.
 */
public final class IdleBarService extends Service {
    public static final String ACTION_SHOW = "com.hassan.screenrecorder.IDLE_SHOW";
    public static final String ACTION_HIDE = "com.hassan.screenrecorder.IDLE_HIDE";

    /** Live instance, so hide() never needs startService (which a background app may be refused). */
    static volatile IdleBarService live;
    /** Set by hide() (new session starting) and cleared by showIfAllowed(): a SHOW command still
     *  queued when a new recording starts must not put the bar back over it. */
    static volatile boolean suppressed;
    static final long LAUNCH_ACK_MS = 3000;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable launchTimeout;
    private WindowManager wm;
    private LinearLayout view;

    /** Starts the bar only when floating controls are on and the overlay permission is granted. */
    static void showIfAllowed(Context ctx) {
        try {
            if (!Prefs.floatingControls(ctx) || !Settings.canDrawOverlays(ctx)) return;
            suppressed = false;
            ctx.startService(new Intent(ctx, IdleBarService.class).setAction(ACTION_SHOW));
        } catch (Throwable ignored) { }   // the bar is a convenience, never a reason to fail a save
    }

    static void hide(Context ctx) {
        suppressed = true;
        IdleBarService s = live;
        if (s == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> { s.removeBar(); s.stopSelf(); });
    }

    /** Called by MainActivity once it is really running after "بدء التسجيل". Only then does the bar go. */
    static void ackLaunch() {
        IdleBarService s = live;
        if (s == null) return;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(s::onLaunchAcked);
    }

    /** Opens the app; the bar is removed only if the launch call succeeded, otherwise it stays
     *  so the user is never left with nothing on screen. Returns whether the launch succeeded. */
    static boolean launchOrKeep(Runnable launch, Runnable onSuccess, Runnable onFail) {
        try { launch.run(); } catch (Throwable t) { onFail.run(); return false; }
        onSuccess.run();
        return true;
    }

    /** Separated so tests can render it. */
    static LinearLayout buildView(Context ctx, Runnable onStart, Runnable onExit) {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE620262E);
        bg.setCornerRadius(48);
        bar.setBackground(bg);
        int pad = (int) (10 * ctx.getResources().getDisplayMetrics().density);
        bar.setPadding(pad, pad, pad, pad);
        bar.setLayoutDirection(android.view.View.LAYOUT_DIRECTION_RTL);
        bar.addView(barButton(ctx, "بدء التسجيل", "بدء تسجيل جديد", onStart));
        bar.addView(barButton(ctx, "خروج", "خروج: إغلاق التطبيق والأزرار العائمة", onExit));
        return bar;
    }

    private static Button barButton(Context ctx, String text, String spoken, Runnable action) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setContentDescription(spoken);
        b.setTextColor(0xFFFFFFFF);
        b.setBackgroundColor(0x00000000);
        b.setAllCaps(false);
        b.setTextSize(16);
        int min = (int) (56 * ctx.getResources().getDisplayMetrics().density);
        b.setMinHeight(min);
        b.setMinimumHeight(min);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    @Override public void onCreate() { super.onCreate(); live = this; }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? null : intent.getAction();
        if (ACTION_SHOW.equals(a)) show();
        else { removeBar(); stopSelf(); }          // HIDE, null, or anything else: never leave a stray bar
        return START_NOT_STICKY;
    }

    private void show() {
        if (view != null) return;
        if (suppressed || RecorderService.sessionActive || !Settings.canDrawOverlays(this)) { stopSelf(); return; }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        view = buildView(this, this::startNew, this::exitAll);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                FloatingControls.OVERLAY_FLAGS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.x = 24;
        lp.y = 48;
        try {
            wm.addView(view, lp);
            view.announceForAccessibility("تم حفظ التسجيل. زر بدء التسجيل وزر خروج ظاهرين");
        } catch (RuntimeException e) {
            view = null;
            stopSelf();
        }
    }

    void startNew() {
        Intent i = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_AUTOSTART, true);
        // The bar stays until MainActivity confirms it started (ackLaunch). If it does not arrive,
        // a silently blocked background launch still leaves the user their controls.
        cancelTimeout();
        launchTimeout = this::onLaunchFailed;
        launchOrKeep(() -> startActivity(i), () -> main.postDelayed(launchTimeout, LAUNCH_ACK_MS), this::onLaunchFailed);
    }

    void onLaunchAcked() {
        cancelTimeout();
        removeBar();
        stopSelf();
    }

    void onLaunchFailed() {
        launchTimeout = null;
        if (view != null) view.announceForAccessibility("تعذر فتح التطبيق. افتحه من إشعار التسجيل أو اضغط خروج");
    }

    private void cancelTimeout() {
        if (launchTimeout != null) { main.removeCallbacks(launchTimeout); launchTimeout = null; }
    }

    void exitAll() {
        RecorderApp.close(this);
        cancelTimeout();
        removeBar();
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            for (ActivityManager.AppTask t : am.getAppTasks()) t.finishAndRemoveTask();
        } catch (Throwable ignored) { }
        stopSelf();
    }

    void removeBar() {
        if (view != null && wm != null) { try { wm.removeView(view); } catch (Exception ignored) { } }
        view = null;
    }

    @Override public void onTaskRemoved(Intent intent) { RecorderApp.close(this); super.onTaskRemoved(intent); }

    @Override public void onDestroy() { cancelTimeout(); removeBar(); if (live == this) live = null; super.onDestroy(); }
}
