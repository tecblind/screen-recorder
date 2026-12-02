package com.hassan.screenrecorder;

/**
 * Manual-share text about the app itself: version, saved settings, permission state, and counts
 * the app can observe. No audio, video, file names, URIs, paths or account identifiers.
 * It never rates quality or efficiency: a permission being granted, a setting being on, or no
 * recorded error is NOT evidence that a feature works well. What the app has no evidence for
 * is printed as "غير مختبر".
 */
public final class AppStatusReport {
    private AppStatusReport() {}

    public static final class Info {
        public int versionCode;
        public String versionName = "";
        public int sdk;
        public String model = "";
        public int audioSource = -1;          // -1 = not chosen
        public boolean denoise, floating;
        public boolean micPermission, notificationPermission, overlayPermission;
        public int savedRecordings;           // entries in the app's list
        public int recordingsWithReport;      // of those, how many have a saved counters report
        public int recordingsMarkedIncomplete;// entries whose status says possibly missing/damaged
        public boolean recordingNow;
        public String reportId = "";          // random per report, never stored, not tied to the device
        public long createdMs;
        public int otherVersionEntries;       // logged by another build: kept out of the counts below
        public java.util.List<OpLog.Entry> ops = new java.util.ArrayList<>();
    }

    static String yn(boolean b) { return b ? "نعم" : "لا"; }

    static String source(int m) {
        if (m == (RecorderService.MODE_INTERNAL | RecorderService.MODE_MIC)) return "النظام والميكروفون معًا";
        if (m == RecorderService.MODE_INTERNAL) return "صوت النظام فقط";
        if (m == RecorderService.MODE_MIC) return "الميكروفون فقط";
        return "غير محدد";
    }

    static String when(long ms) {
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date(ms));
    }

    /** One line per operation: counts of logged ok/fail and fail reasons, or "no record" (which is NOT success). */
    static String opLine(String label, java.util.List<OpLog.Entry> ops, String op) {
        int ok = 0, fail = 0;
        java.util.LinkedHashSet<String> why = new java.util.LinkedHashSet<>();
        for (OpLog.Entry e : ops) {
            if (!op.equals(e.op)) continue;
            if ("ok".equals(e.result)) ok++; else { fail++; if (!e.reason.isEmpty()) why.add(e.reason); }
        }
        if (ok + fail == 0) return label + ": لا يوجد سجل (هذا لا يعني النجاح)\n";
        return label + ": انتهى بنجاح " + ok + "، انتهى بخطأ " + fail
                + (why.isEmpty() ? "" : "، رموز الأخطاء: " + why) + "\n";
    }

    public static String build(Info i) {
        StringBuilder s = new StringBuilder();
        s.append("تقرير حالة التطبيق\n");
        s.append("رقم التقرير: ").append(i.reportId).append("\n");
        s.append("وقت الإنشاء: ").append(when(i.createdMs)).append("\n");
        s.append("الإصدار: ").append(i.versionName).append(" (").append(i.versionCode).append(")\n");
        s.append("الجهاز: ").append(i.model).append("، أندرويد API ").append(i.sdk).append("\n\n");
        s.append("أولًا: الحالة الآن (ما هو مضبوط، لا ما جُرّب)\n");
        s.append("مصدر الصوت: ").append(source(i.audioSource)).append("\n");
        s.append("تقليل الضوضاء أثناء التسجيل: ").append(i.denoise ? "مفعّل" : "غير مفعّل").append("\n");
        s.append("الأزرار العائمة: ").append(i.floating ? "مفعّلة" : "مغلقة").append("\n");
        s.append("إذن الميكروفون: ").append(yn(i.micPermission)).append("\n");
        s.append("إذن الإشعارات: ").append(yn(i.notificationPermission)).append("\n");
        s.append("إذن الظهور فوق التطبيقات: ").append(yn(i.overlayPermission)).append("\n");
        s.append("تسجيل جارٍ الآن: ").append(yn(i.recordingNow)).append("\n");
        s.append("تسجيلات في القائمة: ").append(i.savedRecordings)
                .append("، منها بتقرير عدّادات محفوظ ").append(i.recordingsWithReport)
                .append("، وعليها علامة ناقص أو تالف ").append(i.recordingsMarkedIncomplete).append("\n\n");
        s.append("ثانيًا: نتائج عمليات سجّلها هذا الإصدار فقط (آخر ").append(OpLog.MAX).append(" عملية مسجّلة كحد أقصى)\n");
        if (i.otherVersionEntries > 0)
            s.append("إدخالات من إصدار آخر لم تُحسب هنا: ").append(i.otherVersionEntries).append("\n");
        int begins = 0, ends = 0;
        for (OpLog.Entry e : i.ops) { if (OpLog.REC_BEGIN.equals(e.op)) begins++; if (OpLog.REC_END.equals(e.op)) ends++; }
        s.append(opLine("بدء تسجيل فشل قبل الالتقاط", i.ops, OpLog.REC_START_FAIL));
        s.append(opLine("انتهاء تسجيل", i.ops, OpLog.REC_END));
        int open = Math.max(0, begins - ends - (i.recordingNow ? 1 : 0));
        s.append("تسجيلات بدأت ولا يوجد لها سجل انتهاء: ").append(open)
                .append(" (ملاحظة فقط: قد يكون التطبيق أُغلق، ولا يُعرف السبب من هذا السجل)\n");
        s.append(opLine("إزالة الصمت من تسجيل محفوظ", i.ops, OpLog.SILENCE_COPY));
        s.append(opLine("تقليل الضوضاء من تسجيل محفوظ", i.ops, OpLog.DENOISE_COPY));
        s.append(opLine("قص جزء من تسجيل محفوظ", i.ops, OpLog.TRIM_COPY));
        s.append(opLine("ضغط تسجيل محفوظ", i.ops, OpLog.COMPRESS_COPY));
        s.append(opLine("تغيير صورة تسجيل محفوظ", i.ops, OpLog.PICTURE_COPY));
        s.append(opLine("تغيير سرعة تسجيل محفوظ", i.ops, OpLog.SPEED_COPY));
        s.append(opLine("نسخ تسجيل محفوظ إلى مجلد محدد", i.ops, OpLog.EXPORT_COPY));
        s.append("\nثالثًا: غير مختبر هنا\n");
        s.append("وضوح الصوت وجودته: غير مختبر، يحتاج سماعك\n");
        s.append("تزامن الصوت والصورة: غير مختبر\n");
        s.append("الأزرار العائمة وزر الرجوع مع قارئ الشاشة: غير مختبر\n");
        s.append("أي ميزة بلا سجل في القسم الثاني: غير مختبرة\n\n");
        s.append("ملاحظات: نجاح العملية هنا يعني أنها انتهت دون خطأ مسجّل، لا أنها سليمة أو مسموعة جيدًا. ");
        s.append("السجل لا يلتقط ما لم يمرّ بنقاط التسجيل، ولا يحتوي على صوت أو فيديو أو أسماء ملفات أو معرّف جهاز دائم. ");
        s.append("كل تقرير له رقم جديد.");
        return s.toString();
    }

    /** Gathers what the app can observe. Read-only: starts nothing, records nothing. */
    static Info collect(android.content.Context ctx) {
        Info i = new Info();
        try {
            android.content.pm.PackageInfo p = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            i.versionCode = (int) p.getLongVersionCode();
            i.versionName = p.versionName == null ? "" : p.versionName;
        } catch (Exception ignored) {}
        i.sdk = android.os.Build.VERSION.SDK_INT;
        i.model = android.os.Build.MODEL == null ? "" : android.os.Build.MODEL;
        i.audioSource = Prefs.audioSource(ctx);
        i.denoise = Prefs.denoise(ctx);
        i.floating = Prefs.floatingControls(ctx);
        i.micPermission = ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        i.notificationPermission = android.os.Build.VERSION.SDK_INT < 33
                || ctx.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        i.overlayPermission = android.provider.Settings.canDrawOverlays(ctx);
        i.recordingNow = RecorderService.sessionActive;
        i.reportId = java.util.UUID.randomUUID().toString().substring(0, 8);
        i.createdMs = System.currentTimeMillis();
        for (OpLog.Entry e : OpLog.read(ctx)) {
            if (e.v == i.versionCode) i.ops.add(e); else i.otherVersionEntries++;
        }
        for (RecordingStore.Entry e : RecordingStore.list(ctx)) {
            i.savedRecordings++;
            if (e.status != null) i.recordingsMarkedIncomplete++;
            if (RecordingReport.load(ctx.getFilesDir(), e.uri) != null) i.recordingsWithReport++;
        }
        return i;
    }
}
