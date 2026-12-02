package com.hassan.screenrecorder;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

/** Result of a finished processing job as a notification that stays until dismissed, so a result is
 *  never lost when the screen was not in front. Needs notification permission; silent otherwise. */
final class ResultNotice {
    private ResultNotice() { }

    static void post(Context c, String text) {
        try {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("results", "نتائج التسجيل", NotificationManager.IMPORTANCE_DEFAULT));
            PendingIntent open = PendingIntent.getActivity(c, 3100, new Intent(c, MainActivity.class),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(c, "results")
                    .setContentTitle("Screen Recorder")
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setSmallIcon(android.R.drawable.presence_video_online)
                    .setContentIntent(open)
                    .setAutoCancel(true).build();
            nm.notify(3100, n);
        } catch (Exception ignored) { }
    }
}
