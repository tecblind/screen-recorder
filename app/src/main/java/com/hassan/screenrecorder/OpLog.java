package com.hassan.screenrecorder;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Smallest local record of operations the app itself ran and how they ended.
 * Bounded (MAX entries, oldest dropped), app-private, never uploaded. Each entry is only:
 * time, operation code, result code, a short fixed reason code, and the saved source/denoise
 * settings at that moment. No media, no file names or URIs, no exception message text (only a
 * class name), no device or account identifier. Not a full trace: a process killed by the system
 * leaves a "begin" with no "end"; that is shown as observed, never as a cause.
 */
public final class OpLog {
    private OpLog() {}
    static final int MAX = 40;
    static final String PREF = "oplog", KEY = "entries";

    public static final String REC_BEGIN = "record_begin", REC_END = "record_end", REC_START_FAIL = "record_start_failed",
            DENOISE_COPY = "saved_denoise", SILENCE_COPY = "saved_silence", TRIM_COPY = "saved_trim", EXPORT_COPY = "saved_export", SPEED_COPY = "saved_speed", COMPRESS_COPY = "saved_compress", PICTURE_COPY = "saved_picture";

    public static final class Entry {
        public long t; public String op, result, reason; public int src; public boolean dn; public int v;   // v = versionCode that wrote it (0 = unknown/older log)
    }

    static int versionOf(Context ctx) {
        try { return (int) ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).getLongVersionCode(); }
        catch (Throwable t) { return 0; }
    }

    /** Read-modify-write under one lock: the recorder service thread, the post-process threads and the UI
     *  all log, and an unsynchronized round trip would drop concurrent entries. All components run in one process. */
    public static synchronized void add(Context ctx, String op, boolean ok, String reason) {
        try {
            SharedPreferences p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            JSONArray a = new JSONArray(p.getString(KEY, "[]"));
            JSONObject o = new JSONObject();
            o.put("t", System.currentTimeMillis()).put("op", op).put("r", ok ? "ok" : "fail")
                    .put("why", reason == null ? "" : reason)
                    .put("v", versionOf(ctx)).put("src", Prefs.audioSource(ctx)).put("dn", Prefs.denoise(ctx));
            a.put(o);
            JSONArray out = new JSONArray();
            for (int i = Math.max(0, a.length() - MAX); i < a.length(); i++) out.put(a.get(i));
            p.edit().putString(KEY, out.toString()).apply();
        } catch (Throwable ignored) { /* logging must never affect recording */ }
    }

    /** Exception class name only: messages can carry paths or names. */
    public static String why(Throwable t) { return t == null ? "" : t.getClass().getSimpleName(); }

    /** Class plus a short copy of the exception message and its cause: the app's own or the system's text, no paths
     *  or names. Used for processing failures so the report shows what actually failed. */
    public static String detail(Throwable t) {
        if (t == null) return "";
        StringBuilder b = new StringBuilder(why(t));
        String m = t.getMessage();
        if (m != null) b.append(':').append(m.length() > 80 ? m.substring(0, 80) : m);
        Throwable c = t.getCause();
        if (c != null) {
            b.append("<-").append(why(c));
            String cm = c.getMessage();
            if (cm != null) b.append(':').append(cm.length() > 80 ? cm.substring(0, 80) : cm);
        }
        return b.toString();
    }

    public static synchronized java.util.List<Entry> read(Context ctx) {
        java.util.List<Entry> r = new java.util.ArrayList<>();
        try {
            JSONArray a = new JSONArray(ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Entry e = new Entry();
                e.t = o.optLong("t"); e.op = o.optString("op"); e.result = o.optString("r");
                e.reason = o.optString("why"); e.v = o.optInt("v", 0); e.src = o.optInt("src", -1); e.dn = o.optBoolean("dn");
                r.add(e);
            }
        } catch (Throwable ignored) { }
        return r;
    }

    static String readRawForTest(Context ctx) { return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, "[]"); }
}
