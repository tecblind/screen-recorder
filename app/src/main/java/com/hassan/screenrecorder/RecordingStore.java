package com.hassan.screenrecorder;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/** Recordings registry: MediaStore content URIs plus display metadata. */
public final class RecordingStore {
    public static final class Entry {
        public String uri, name;
        public long durationMs, createdMs;
        /** Truthful condition, e.g. "قد يكون ناقصًا أو تالفًا"; null means fully verified. */
        public String status;
    }

    /** "، الحجم 12.3 ميغابايت" plus the processed copy's name; empty parts are left out. Size is read from the file. */
    static String sizeAndKind(Context ctx, Entry e) {
        StringBuilder sb = new StringBuilder();
        long bytes = sizeOf(ctx, e.uri);
        if (bytes > 0) sb.append("، الحجم ").append(formatSize(bytes));
        if (ProcessJobs.isProcessed(e)) sb.append("، ").append(e.name);
        return sb.toString();
    }

    static long sizeOf(Context ctx, String uri) {
        try (android.database.Cursor c = ctx.getContentResolver().query(android.net.Uri.parse(uri),
                new String[]{android.provider.OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getLong(0);
        } catch (Throwable ignored) { }
        return -1;
    }

    static String formatSize(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) return java.lang.String.format(java.util.Locale.US, "%.1f غيغابايت", bytes / (1024.0 * 1024 * 1024));
        if (bytes >= 1024L * 1024) return java.lang.String.format(java.util.Locale.US, "%.1f ميغابايت", bytes / (1024.0 * 1024));
        return java.lang.String.format(java.util.Locale.US, "%d كيلوبايت", Math.max(1, bytes / 1024));
    }

    private static final String PREF = "recordings";
    private static final String KEY = "items";

    public static synchronized List<Entry> list(Context ctx) {
        List<Entry> visible = new ArrayList<>();
        for (Entry e : all(ctx)) if (!TrashStore.contains(ctx, e.uri)) visible.add(e);
        return visible;
    }

    public static synchronized List<Entry> all(Context ctx) {
        List<Entry> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(ctx).getString(KEY, "[]"));
            for (int i = arr.length() - 1; i >= 0; i--) { // newest first
                JSONObject o = arr.getJSONObject(i);
                Entry e = new Entry();
                e.uri = o.getString("uri");
                e.name = o.optString("name", "تسجيل");
                e.durationMs = o.optLong("dur", 0);
                e.createdMs = o.optLong("created", 0);
                String st = o.optString("status", null);
                e.status = (st == null || st.isEmpty()) ? null : st;
                out.add(e);
            }
        } catch (Exception ignored) { }
        return out;
    }

    public static synchronized void add(Context ctx, Entry e) {
        try {
            JSONArray arr = new JSONArray(prefs(ctx).getString(KEY, "[]"));
            // one entry per URI: a double-publish or a sweep/publish overlap must not
            // create duplicate list items; a later publish UPDATES a placeholder the
            // recovery sweep may have inserted (real duration/status replace zeros)
            for (int i = 0; i < arr.length(); i++) {
                JSONObject ex = arr.getJSONObject(i);
                if (e.uri.equals(ex.optString("uri"))) {
                    ex.put("name", e.name);
                    if (e.durationMs > 0) ex.put("dur", e.durationMs);
                    if (e.createdMs > 0) ex.put("created", e.createdMs);
                    ex.put("status", e.status == null ? "" : e.status);
                    prefs(ctx).edit().putString(KEY, arr.toString()).apply();
                    return;
                }
            }
            JSONObject o = new JSONObject();
            o.put("uri", e.uri);
            o.put("name", e.name);
            o.put("dur", e.durationMs);
            o.put("created", e.createdMs);
            o.put("status", e.status == null ? "" : e.status);
            arr.put(o);
            prefs(ctx).edit().putString(KEY, arr.toString()).apply();
        } catch (Exception ignored) { }
    }

    public static synchronized void remove(Context ctx, String uri) {
        try {
            JSONArray arr = new JSONArray(prefs(ctx).getString(KEY, "[]"));
            JSONArray keep = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (!uri.equals(o.optString("uri"))) keep.put(o);
            }
            prefs(ctx).edit().putString(KEY, keep.toString()).apply();
        } catch (Exception ignored) { }
        try { RecordingReport.delete(ctx.getFilesDir(), uri); } catch (Throwable ignored) { } // report lives and dies with its entry
    }

    /** Tri-state existence: only ABSENT is evidence; anything ambiguous keeps the entry. */
    enum Existence { PRESENT, ABSENT, UNKNOWN }

    private static final int MAX_PROBE_PER_PASS = 20; // bound UI-thread resolver traffic per refresh
    private static final String KEY_OFF = "recon_off";

    /**
     * Drops registry entries whose recording is CONFIRMED gone (e.g. the user deleted the
     * video from Gallery). Conservative on every axis:
     *  - entries carrying a status (publish failure, incomplete-save recovery) are NEVER removed;
     *  - the row query uses explicit pending visibility, so a pending/unpublished row is not
     *    mistaken for absence;
     *  - absence requires BOTH an empty pending-inclusive cursor AND a FileNotFoundException
     *    from opening the content descriptor; any error, null cursor or SecurityException is
     *    UNKNOWN and keeps the entry;
     *  - metadata only: no file and no MediaStore row is ever touched, nothing is re-created.
     *  Probing is bounded to MAX_PROBE_PER_PASS entries per call, rotating over the registry,
     *  so refresh stays cheap on large lists. Call only while no recording session is active.
     */
    public static synchronized int reconcile(Context ctx) {
        try {
            JSONArray arr = new JSONArray(prefs(ctx).getString(KEY, "[]"));
            int n = arr.length();
            if (n == 0) return 0;
            int off = (int) (prefs(ctx).getLong(KEY_OFF, 0) % n);
            List<String> uris = new ArrayList<>();
            List<String> statuses = new ArrayList<>();
            List<Existence> probes = new ArrayList<>();
            int probed = 0;
            for (int k = 0; k < n; k++) {
                JSONObject o = arr.getJSONObject((off + k) % n);
                String st = o.optString("status", "");
                uris.add(o.optString("uri"));
                statuses.add(st.isEmpty() ? null : st);
                if (st.isEmpty() && probed < MAX_PROBE_PER_PASS) {
                    probes.add(probe(ctx, o.optString("uri")));
                    probed++;
                } else {
                    probes.add(Existence.UNKNOWN); // status-bearing or beyond this pass's budget: keep
                }
            }
            prefs(ctx).edit().putLong(KEY_OFF, (off + MAX_PROBE_PER_PASS) % n).apply();
            List<String> removals = selectRemovals(uris, statuses, probes);
            if (removals.isEmpty()) return 0;
            java.util.Set<String> drop = new java.util.HashSet<>(removals);
            JSONArray keep = new JSONArray();
            for (int i = 0; i < n; i++) {
                JSONObject o = arr.getJSONObject(i);
                if (!drop.contains(o.optString("uri"))) keep.put(o);
            }
            prefs(ctx).edit().putString(KEY, keep.toString()).apply();
            try { for (String u : removals) RecordingReport.delete(ctx.getFilesDir(), u); } catch (Throwable ignored) { }
            return removals.size();
        } catch (Exception ignored) { }
        return 0;
    }

    /** Pure decision: an entry is dropped ONLY when it carries no status AND the probe
     *  confirmed ABSENT. PRESENT, UNKNOWN and every status-bearing entry are kept. */
    static List<String> selectRemovals(List<String> uris, List<String> statuses, List<Existence> probeResults) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < uris.size(); i++) {
            if (statuses.get(i) == null && probeResults.get(i) == Existence.ABSENT) out.add(uris.get(i));
        }
        return out;
    }

    /** PRESENT = row or content confirmed; ABSENT = both evidences agree it is gone;
     *  UNKNOWN = anything else (errors, null cursor, security, transient). */
    private static Existence probe(Context ctx, String uriString) {
        android.net.Uri uri = android.net.Uri.parse(uriString);
        android.database.Cursor c = null;
        try {
            // explicit pending visibility: a still-pending row must not read as absent
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.os.Bundle args = new android.os.Bundle();
                args.putInt(android.provider.MediaStore.QUERY_ARG_MATCH_PENDING,
                        android.provider.MediaStore.MATCH_INCLUDE);
                c = ctx.getContentResolver().query(uri, new String[]{"_id"}, args, null);
            } else {
                c = ctx.getContentResolver().query(android.provider.MediaStore.setIncludePending(uri),
                        new String[]{"_id"}, null, null, null);
            }
            if (c == null) return Existence.UNKNOWN;
            if (c.moveToFirst()) return Existence.PRESENT;
        } catch (Exception e) {
            return Existence.UNKNOWN; // SecurityException or any transient failure: not deletion evidence
        } finally {
            if (c != null) try { c.close(); } catch (Exception ignored) { }
        }
        // empty pending-inclusive cursor: corroborate with descriptor evidence before
        // calling it absent (filtered/ unpublished rows must never read as deleted)
        android.os.ParcelFileDescriptor pfd = null;
        try {
            pfd = ctx.getContentResolver().openFileDescriptor(uri, "r");
            return pfd != null ? Existence.PRESENT : Existence.UNKNOWN;
        } catch (java.io.FileNotFoundException gone) {
            return Existence.ABSENT;
        } catch (Exception e) {
            return Existence.UNKNOWN;
        } finally {
            if (pfd != null) try { pfd.close(); } catch (Exception ignored) { }
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }
}
