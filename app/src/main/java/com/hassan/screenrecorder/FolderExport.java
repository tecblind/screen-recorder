package com.hassan.screenrecorder;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.database.Cursor;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Set;

/** Copies a saved recording into a folder the user picked with the system folder chooser (an SD card
 *  or any other storage). The chooser gives persisted access, so no storage path is ever guessed.
 *  The original recording and its list entry are never touched; a copy never overwrites a file. */
public final class FolderExport {
    private FolderExport() {}

    public static final int NONE = 0, OK = 1, UNAVAILABLE = 2;

    /** First free name: base.mp4, then base (2).mp4, base (3).mp4 ... Pure and unit-tested. */
    public static String uniqueName(String base, Set<String> existing) {
        String n = base + ".mp4";
        for (int i = 2; existing.contains(n); i++) n = base + " (" + i + ").mp4";
        return n;
    }

    static Uri parentDoc(Uri tree) {
        return DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
    }

    /** NONE: nothing chosen. UNAVAILABLE: chosen, but access was revoked or the storage is missing now. */
    public static int state(Context ctx) {
        String s = Prefs.exportTree(ctx);
        if (s == null) return NONE;
        Uri tree = Uri.parse(s);
        boolean granted = false;
        try {
            for (android.content.UriPermission p : ctx.getContentResolver().getPersistedUriPermissions()) {
                if (p.getUri().equals(tree) && p.isWritePermission()) granted = true;
            }
        } catch (Throwable ignored) { }
        if (!granted) return UNAVAILABLE;
        try {
            Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            try (Cursor c = ctx.getContentResolver().query(kids, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                return c == null ? UNAVAILABLE : OK;
            }
        } catch (Throwable e) {
            return UNAVAILABLE;
        }
    }

    public static String stateText(Context ctx) {
        switch (state(ctx)) {
            case OK: return "المجلد المحدد للنسخ: " + folderName(ctx) + "، جاهز";
            case UNAVAILABLE: return "المجلد المحدد للنسخ غير متاح حاليًا. تحقق من اتصال البطاقة أو اختر مجلدًا آخر";
            default: return "لم يتم اختيار مجلد للنسخ";
        }
    }

    static String folderName(Context ctx) {
        try {
            Uri tree = Uri.parse(Prefs.exportTree(ctx));
            try (Cursor c = ctx.getContentResolver().query(parentDoc(tree), new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
            }
        } catch (Throwable ignored) { }
        return "مجلد محدد";
    }

    private static Set<String> childNames(ContentResolver cr, Uri tree) {
        java.util.HashSet<String> out = new java.util.HashSet<>();
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        try (Cursor c = cr.query(kids, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            while (c != null && c.moveToNext()) if (c.getString(0) != null) out.add(c.getString(0));
        }
        return out;
    }

    /** Copies src into the chosen folder. Returns the Arabic result line; throws IOException with an
     *  Arabic reason when it fails. A partly written copy is deleted; the original is only read. */
    public static String copy(Context ctx, Uri src, String baseName) throws IOException {
        if (state(ctx) != OK) throw new IOException(stateText(ctx));
        ContentResolver cr = ctx.getContentResolver();
        Uri tree = Uri.parse(Prefs.exportTree(ctx));
        long srcLen = -1;
        try (android.content.res.AssetFileDescriptor a = cr.openAssetFileDescriptor(src, "r")) {
            if (a != null) srcLen = a.getLength();
        } catch (Exception ignored) { }
        String name = uniqueName(baseName, childNames(cr, tree));
        Uri dst = DocumentsContract.createDocument(cr, parentDoc(tree), "video/mp4", name);
        if (dst == null) throw new IOException("تعذر إنشاء ملف في المجلد المحدد");
        boolean ok = false;
        try {
            long n = 0;
            try (InputStream in = cr.openInputStream(src); OutputStream out = cr.openOutputStream(dst, "w")) {
                if (in == null || out == null) throw new IOException("تعذر فتح الملف للنسخ");
                byte[] buf = new byte[256 * 1024];
                int r;
                while ((r = in.read(buf)) > 0) { out.write(buf, 0, r); n += r; }
                out.flush();
            }
            long written = -1;
            try (ParcelFileDescriptor p = cr.openFileDescriptor(dst, "r")) { if (p != null) written = p.getStatSize(); } catch (Exception ignored) { }
            if (n == 0 || (srcLen >= 0 && n != srcLen) || (written >= 0 && written != n)) {
                throw new IOException("النسخة غير مطابقة للأصل وحُذفت. الأصل لم يتغير");
            }
            ok = true;
            return "تم نسخ التسجيل إلى " + folderName(ctx) + " باسم " + name + ". الأصل لم يتغير";
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("فشل النسخ. الأصل لم يتغير");
        } finally {
            if (!ok) { try { DocumentsContract.deleteDocument(cr, dst); } catch (Throwable ignored) { } }
        }
    }
}
