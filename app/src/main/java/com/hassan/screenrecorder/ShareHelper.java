package com.hassan.screenrecorder;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Shares a recording via a content URI with a read grant and the system chooser. */
public final class ShareHelper {
    public interface Feedback { void onMessage(String msg); }

    public static void share(Activity activity, Uri uri, Feedback feedback) {
        new Thread(() -> {
            try {
                File dir = new File(activity.getCacheDir(), "shared");
                dir.mkdirs();
                // Bounded cache: unique names (so an open chooser never reads an
                // overwritten file) plus a sweep of copies older than an hour.
                sweepShareCache(dir, System.currentTimeMillis());
                File f = new File(dir, cacheFileName(System.currentTimeMillis()));
                try (InputStream in = activity.getContentResolver().openInputStream(uri);
                     OutputStream os = new FileOutputStream(f)) {
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                }
                Uri shareUri = FileProvider.getUriForFile(activity, "com.hassan.screenrecorder.fileprovider", f);
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("video/mp4");
                i.putExtra(Intent.EXTRA_STREAM, shareUri);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                activity.runOnUiThread(() -> {
                    try {activity.startActivity(Intent.createChooser(i, "مشاركة التسجيل"));}
                    catch(Exception e){feedback.onMessage("تعذرت مشاركة التسجيل");}
                });
            } catch (Exception e) {
                // Feedback touches UI; hop to the main thread.
                activity.runOnUiThread(() -> feedback.onMessage("تعذرت مشاركة التسجيل"));
            }
        }, "share").start();
    }

    /** Cache file name for one share attempt; unique per millisecond. */
    static String cacheFileName(long whenMs) {
        return "screenrecorder-share-" + whenMs + ".mp4";
    }

    /** Deletes share copies older than one hour so the cache cannot grow unbounded. */
    static void sweepShareCache(File dir, long nowMs) {
        File[] stale = dir.listFiles((d, n) -> n.startsWith("screenrecorder-share-"));
        if (stale == null) return;
        for (File old : stale) {
            if (nowMs - old.lastModified() > 3_600_000L) old.delete();
        }
    }
}
