package com.hassan.screenrecorder;

import android.content.Context;
import org.json.JSONArray;
import java.util.HashSet;
import java.util.Set;

/** App-level recycle bin. No automatic expiry and no MediaStore deletion on move. */
public final class TrashStore {
    private static Set<String> read(Context c) {
        Set<String> out = new HashSet<>();
        try { JSONArray a = new JSONArray(c.getSharedPreferences("trash", 0).getString("uris", "[]"));
            for (int i=0;i<a.length();i++) out.add(a.getString(i));
        } catch (Exception ignored) { }
        return out;
    }
    public static boolean contains(Context c, String uri) { return read(c).contains(uri); }
    public static synchronized boolean move(Context c, String uri) {
        boolean ours = false;
        for (RecordingStore.Entry e : RecordingStore.all(c)) if (uri.equals(e.uri)) ours = true;
        if (!ours) return false;
        Set<String> set = read(c); set.add(uri);
        return c.getSharedPreferences("trash", 0).edit().putString("uris", new JSONArray(set).toString()).commit();
    }
    public static synchronized boolean restore(Context c, String uri) {
        Set<String> set = read(c); set.remove(uri);
        return c.getSharedPreferences("trash", 0).edit().putString("uris", new JSONArray(set).toString()).commit();
    }
}
