package com.hassan.screenrecorder;

import android.app.*;
import android.os.Bundle;
import android.content.*;

/** A process-lifetime notification, not a boot receiver or always-on service. */
public final class RecorderApp extends Application implements Application.ActivityLifecycleCallbacks {
    static final int NOTICE_ID = 4404;
    private int started;
    private boolean closed;
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable refresh = new Runnable() { public void run() {
        if (!closed && started == 0 && !RecorderService.sessionActive) {
            post(); handler.postDelayed(this, 30_000);
        } else cancel();
    }};
    @Override public void onCreate() { super.onCreate(); registerActivityLifecycleCallbacks(this); }
    static void close(Context c) { if (c.getApplicationContext() instanceof RecorderApp) {
        RecorderApp a = (RecorderApp)c.getApplicationContext(); a.closed = true; a.cancel();
    }}
    private void cancel() {
        handler.removeCallbacks(refresh);
        ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).cancel(NOTICE_ID);
    }
    static boolean showStartNotification(Context c) {
        NotificationManager nm = (NotificationManager)c.getSystemService(NOTIFICATION_SERVICE);
        if (nm == null || !nm.areNotificationsEnabled()) return false;
        if (RecorderService.sessionActive) return true; // active recording already has its controls
        if (!(c.getApplicationContext() instanceof RecorderApp)) return false;
        RecorderApp a = (RecorderApp)c.getApplicationContext();
        a.closed = false;
        a.post();
        return true;
    }

    private void post() {
        NotificationManager nm = (NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel("background_start", "بدء التسجيل من الإشعارات", NotificationManager.IMPORTANCE_LOW));
        Intent launch = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_AUTOSTART, true);
        PendingIntent pi = PendingIntent.getActivity(this, 4404, launch, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "background_start")
            .setSmallIcon(android.R.drawable.presence_video_online).setContentTitle("Screen Recorder")
            .setContentText("بدء التسجيل").setContentIntent(pi)
            .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_play, "بدء التسجيل", pi).build())
            .setOnlyAlertOnce(true).setOngoing(true).setTimeoutAfter(60_000).setVisibility(Notification.VISIBILITY_PRIVATE).build();
        try { nm.notify(NOTICE_ID, n); } catch (SecurityException ignored) { }
    }
    static void sessionChanged(Context c) {
        if (c.getApplicationContext() instanceof RecorderApp) {
            RecorderApp a=(RecorderApp)c.getApplicationContext();
            a.handler.removeCallbacks(a.refresh); a.handler.post(a.refresh);
        }
    }
    @Override public void onActivityStarted(Activity a) { started++; closed=false; cancel(); }
    @Override public void onActivityStopped(Activity a) {
        started=Math.max(0, started-1);
        if(a.isFinishing() && started==0) { closed=true; cancel(); }
        else if(started==0) handler.postDelayed(refresh, 500);
    }
    @Override public void onActivityCreated(Activity a, Bundle b) { }
    @Override public void onActivityResumed(Activity a) { }
    @Override public void onActivityPaused(Activity a) { }
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
    @Override public void onActivityDestroyed(Activity a) { }
}
