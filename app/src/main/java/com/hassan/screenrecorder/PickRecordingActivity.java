package com.hassan.screenrecorder;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** Settings flow: the user chooses ONE saved recording, then silence removal, noise reduction
 *  or deletion runs on that recording only. Cut and denoise always make a new copy. Delete asks
 *  a confirmation naming the chosen recording. No batch scope, nothing automatic. */
public final class PickRecordingActivity extends Activity {
    public static final String EXTRA_MODE = "mode";   // "cut", "denoise" or "delete"
    enum DeleteResult { DELETED, ABSENT, FAILED, NOT_OURS }

    private TextView status;
    private LinearLayout listBox;
    private String mode;
    private android.widget.ProgressBar bar;
    private Button previewBtn;
    private final Consumer<String> listener = m -> runOnUiThread(() -> {
        if (status != null && OpState.isTag(mode)) say(m);
        if (bar != null && !OpState.busy()) {
            bar.setVisibility(android.view.View.GONE);
            if (listBox != null && !mode.equals("deleteall")) buildList();
            updatePreviewButton();
        }
    });
    private final java.util.function.IntConsumer percentListener = pc -> runOnUiThread(() -> {
        if (bar != null && OpState.isTag(mode)) { bar.setVisibility(android.view.View.VISIBLE); bar.setProgress(pc); }
    });

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String m = getIntent().getStringExtra(EXTRA_MODE);
        mode = "audio".equals(m) ? "audio" : "picture".equals(m) ? "picture" : "compress".equals(m) ? "compress" : "speed".equals(m) ? "speed" : "export".equals(m) ? "export" : "trim".equals(m) ? "trim" : "denoise".equals(m) ? "denoise" : "full".equals(m) ? "full" : "delete".equals(m) ? "delete" : "deleteall".equals(m) ? "deleteall" : "cut";
        getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        getWindow().getDecorView().setTextDirection(View.TEXT_DIRECTION_RTL);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);
        setContentView(scroll);
        root.addView(Ui.label(this, title(), 24));
        String last = OpState.lastFor(mode);
        status = Ui.label(this, last.isEmpty() ? hint() : last, 18);
        root.addView(status);
        bar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setContentDescription("تقدم المعالجة");
        bar.setVisibility(android.view.View.GONE);
        root.addView(bar);
        previewBtn = Ui.button(this, "استماع إلى نتيجة المعالجة");
        previewBtn.setVisibility(View.GONE);
        previewBtn.setOnClickListener(v -> togglePreview(ProcessJobs.lastOutputUri));
        root.addView(previewBtn);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(listBox);
        Button back = Ui.button(this, "رجوع");
        back.setOnClickListener(v -> finish());
        root.addView(back);
        buildList();
        updatePreviewButton();
    }

    /** Plays or stops the sound of one recording; the button text carries the state. */
    private void togglePreview(String uri) {
        if (uri == null) return;
        if (ResultPreview.isPlaying(uri)) {
            ResultPreview.stop();
            say("تم إيقاف الاستماع");
        } else if (ResultPreview.play(this, uri, () -> runOnUiThread(this::updatePreviewButton))) {
            say("جاري تشغيل الصوت");
        } else {
            say("تعذر تشغيل الصوت");
        }
        updatePreviewButton();
    }

    private void updatePreviewButton() {
        String uri = ProcessJobs.lastOutputUri;
        boolean processing = mode != null && (mode.equals("cut") || mode.equals("denoise") || mode.equals("full"));
        if (previewBtn == null) return;
        previewBtn.setVisibility(processing && uri != null ? View.VISIBLE : View.GONE);
        previewBtn.setText(ResultPreview.isPlaying(uri) ? "إيقاف الاستماع" : "استماع إلى نتيجة المعالجة");
    }

    @Override protected void onStop() { ResultPreview.stop(); super.onStop(); }

    private String title() {
        return mode.equals("audio") ? "حفظ الصوت فقط" : mode.equals("picture") ? "تغيير صورة تسجيل"
                : mode.equals("compress") ? "ضغط تسجيل"
                : mode.equals("speed") ? "تغيير سرعة تسجيل"
                : mode.equals("export") ? "نسخ تسجيل إلى المجلد المحدد"
                : mode.equals("trim") ? "قص جزء من تسجيل"
                : mode.equals("denoise") ? "تقليل الضوضاء بعد التسجيل"
                : mode.equals("full") ? "تنظيف كامل: إزالة الصمت وتقليل الضوضاء"
                : mode.equals("delete") ? "حذف تسجيل"
                : mode.equals("deleteall") ? "نقل جميع التسجيلات إلى السلة" : "إزالة الصمت بعد التسجيل";
    }

    private String hint() {
        if(mode.equals("audio"))return "اختر تسجيلًا لإنشاء ملف M4A من صوته. يبقى الفيديو الأصلي دون تغيير.";
        return mode.equals("deleteall") ? "نقل تسجيلات التطبيق إلى السلة بعد تأكيد واحد. تبقى قابلة للاستعادة ولا تُحرر المساحة."
                : mode.equals("delete") ? "اختر التسجيل الذي تريد حذفه. سيُطلب التأكيد قبل الحذف."
                : mode.equals("picture") ? "اختر التسجيل لاستبدال صورة الشاشة بصورة تختارها. يمكنك سماع المعاينة قبل الحفظ."
                : mode.equals("compress") ? "اختر التسجيل الذي تريد ضغطه. أدخل الجودة ثم اسمع المعاينة قبل الحفظ."
                : mode.equals("speed") ? "اختر التسجيل الذي تريد تغيير سرعته. أدخل السرعة ثم اسمع المعاينة قبل الحفظ."
                : mode.equals("export") ? "اختر التسجيل الذي تريد نسخه. يبقى الأصل دون تغيير، وتُحفظ النسخة في المجلد المحدد."
                : mode.equals("trim") ? "اختر التسجيل الذي تريد قص جزء منه. أدخل البداية والنهاية ثم اسمع المعاينة قبل الحفظ."
                : "اختر التسجيل. ستُنشأ منه نسخة جديدة ويبقى الأصل دون تغيير.";
    }

    private void buildList() {
        listBox.removeAllViews();
        List<RecordingStore.Entry> items = RecordingStore.list(this);
        if (items.isEmpty()) listBox.addView(Ui.label(this, "لا توجد تسجيلات بعد", 16));
        if (mode.equals("deleteall")) {
            if (items.isEmpty()) return;
            final int n = items.size();
            Button all = Ui.button(this, "حذف " + n + " تسجيل إلى السلة");
            all.setContentDescription("حذف جميع التسجيلات، عددها " + n + "، تأكيد واحد قبل الحذف");
            all.setOnClickListener(v -> confirmDeleteAll(n));
            listBox.addView(all);
            return;
        }
        // two sections: normal recordings, then copies made by silence or noise removal; numbers keep the overall order
        int[] nums = new int[items.size()];
        for (int k = 0; k < nums.length; k++) nums[k] = k + 1;
        for (int pass = 0; pass < 2; pass++) {
            boolean wantProcessed = pass == 1;
            boolean any = false;
            for (RecordingStore.Entry e : items) if (ProcessJobs.isProcessed(e) == wantProcessed) any = true;
            if (!any) continue;
            TextView head = Ui.label(this, wantProcessed ? "تسجيلات بعد إزالة الصمت أو تقليل الضوضاء" : "التسجيلات العادية", 20);
            head.setAccessibilityHeading(true);
            listBox.addView(head);
            addEntries(items, nums, wantProcessed);
        }
    }

    private void addEntries(List<RecordingStore.Entry> items, int[] nums, boolean processedSection) {
        int idx = -1;
        for (RecordingStore.Entry e : items) {
            idx++;
            if (ProcessJobs.isProcessed(e) != processedSection) continue;
            final int ordinal = nums[idx];
            String dur = e.durationMs > 0
                    ? String.format(Locale.US, "%d:%02d", e.durationMs / 60000, (e.durationMs / 1000) % 60)
                    : "مدة غير معروفة";
            String when = "رقم " + ordinal + "، " + MainActivity.formatWhen(e.createdMs);
            dur = dur + RecordingStore.sizeAndKind(this, e);
            Button btn = Ui.button(this, when + "، المدة " + dur);
            String verb = mode.equals("picture") ? "تغيير صورة: " : mode.equals("compress") ? "ضغط: " : mode.equals("speed") ? "تغيير سرعة: " : mode.equals("export") ? "نسخ: " : mode.equals("trim") ? "قص من: " : mode.equals("delete") ? "حذف: " : mode.equals("denoise") ? "تقليل الضوضاء على: " : mode.equals("full") ? "تنظيف كامل لـ: " : "إزالة الصمت من: ";
            btn.setContentDescription(verb + when + "، المدة " + dur);
            final String uri = e.uri;
            final String label = when + "، المدة " + dur;
            final long durMs = e.durationMs;
            btn.setOnClickListener(v -> {
                if (mode.equals("audio")) { exportAudio(uri); return; }
                if (mode.equals("trim")) startActivity(new android.content.Intent(this, TrimActivity.class)
                        .putExtra(TrimActivity.EXTRA_URI, uri).putExtra(TrimActivity.EXTRA_DURATION_MS, durMs)
                        .putExtra(TrimActivity.EXTRA_LABEL, label));
                else if (mode.equals("delete")) confirmDelete(uri, label);
                else if (mode.equals("picture")) startActivity(new android.content.Intent(this, PictureActivity.class)
                        .putExtra(PictureActivity.EXTRA_URI, uri).putExtra(PictureActivity.EXTRA_DURATION_MS, durMs)
                        .putExtra(PictureActivity.EXTRA_LABEL, label));
                else if (mode.equals("compress")) startActivity(new android.content.Intent(this, CompressActivity.class)
                        .putExtra(CompressActivity.EXTRA_URI, uri).putExtra(CompressActivity.EXTRA_DURATION_MS, durMs)
                        .putExtra(CompressActivity.EXTRA_LABEL, label));
                else if (mode.equals("speed")) startActivity(new android.content.Intent(this, SpeedActivity.class)
                        .putExtra(SpeedActivity.EXTRA_URI, uri).putExtra(SpeedActivity.EXTRA_DURATION_MS, durMs)
                        .putExtra(SpeedActivity.EXTRA_LABEL, label));
                else if (mode.equals("export")) runExport(uri);
                else run(uri);
            });
            listBox.addView(btn);
            if (processedSection) {
                final String entryUri = e.uri;
                final Button listen = Ui.button(this, ResultPreview.isPlaying(entryUri) ? "إيقاف الاستماع إلى رقم " + ordinal : "استماع إلى رقم " + ordinal);
                listen.setOnClickListener(v -> { togglePreview(entryUri); buildList(); });
                listBox.addView(listen);
            }
        }
    }

    @Override protected void onResume() {
        super.onResume(); OpState.listen(listener); PostProcessor.percentSink = percentListener;
        if (bar != null && OpState.busy() && OpState.isTag(mode)) bar.setVisibility(android.view.View.VISIBLE);
        String last = OpState.lastFor(mode);
        if (status != null && !last.isEmpty()) status.setText(last);   // a result that arrived while away
    }
    @Override protected void onPause() { OpState.unlisten(listener); if (PostProcessor.percentSink == percentListener) PostProcessor.percentSink = null; super.onPause(); }

    private void exportAudio(String uri) {
        if (RecorderService.sessionActive || !OpState.begin("process", uri, "audio")) {say("انتظر انتهاء التسجيل أو المعالجة");return;}
        say("جارٍ حفظ الصوت فقط. يبقى الفيديو دون تغيير");
        new Thread(() -> {
            String result;
            try {
                android.net.Uri out=AudioExport.export(getApplicationContext(), Uri.parse(uri));
                result="تم حفظ الصوت في الموسيقى، مجلد Screen Recorder";
                final android.net.Uri ready=out;
                runOnUiThread(()->new android.app.AlertDialog.Builder(this).setMessage("تم حفظ الملف الصوتي. مشاركته؟")
                    .setPositiveButton("مشاركة",(d,w)->{
                        android.content.Intent share=new android.content.Intent(android.content.Intent.ACTION_SEND).setType("audio/mp4")
                            .putExtra(android.content.Intent.EXTRA_STREAM,ready).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        try {startActivity(android.content.Intent.createChooser(share,"مشاركة الصوت"));}catch(Exception e){say("تعذرت المشاركة، الملف محفوظ");}
                    }).setNegativeButton("تم",null).show());
            } catch(Exception e){result="تعذر حفظ الصوت: "+(e.getMessage()==null?"خطأ غير معروف":e.getMessage());}
            OpState.end(result);final String text=result;runOnUiThread(()->say(text));
        },"audio-export").start();
    }

    private void runExport(String uriString) {
        if (!OpState.begin("process", uriString, mode)) { say("توجد عملية قيد التنفيذ. انتظر حتى تنتهي."); return; }
        final android.content.Context app = getApplicationContext();
        OpState.post("بدأ النسخ");
        new Thread(() -> {
            String result = "فشل النسخ. الأصل لم يتغير";
            try {
                String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.US).format(new java.util.Date());
                result = FolderExport.copy(app, Uri.parse(uriString), "Screen Recorder-" + stamp);
                OpLog.add(app, OpLog.EXPORT_COPY, true, "");
            } catch (Throwable e) {
                result = TrimActivity.spokenReason(e);
                OpLog.add(app, OpLog.EXPORT_COPY, false, OpLog.why(e));
            } finally {
                OpState.end(result);
            }
        }, "export").start();
    }

    private void run(String uriString) {
        ProcessJobs.Outcome o = ProcessJobs.request(getApplicationContext(), mode, uriString);
        if (o == ProcessJobs.Outcome.RECORDING) say(ProcessJobs.RECORDING_TEXT);
        else if (o == ProcessJobs.Outcome.QUEUED) say(ProcessJobs.QUEUED_TEXT);
    }

    /** One clear failure sentence in Arabic; an English or technical message becomes a fixed plain reason. */
    static String failText(Throwable e) {
        String m = e.getMessage();
        String reason = (m != null && m.matches("(?s).*[\\u0600-\\u06FF].*")) ? m : "تعذر تجهيز الملف الناتج على هذا الجهاز";
        return "فشلت المعالجة. السبب: " + reason + (reason.contains("الأصل") ? "" : ". الأصل لم يتغير");
    }

    private void confirmDelete(String uriString, String label) {
        if (OpState.busy()) { say("توجد عملية قيد التنفيذ. انتظر حتى تنتهي."); return; }
        new android.app.AlertDialog.Builder(this)
                .setMessage("نقل هذا التسجيل إلى السلة؟ " + label + ". يمكنك استعادته من إعدادات التطبيق. يبقى الملف في المعرض.")
                .setPositiveButton("نقل إلى السلة", (d, w) -> doDelete(uriString))
                .setNegativeButton("إلغاء", null)
                .show();
    }

    /** One explicit confirmation naming the count, before any deletion. */
    private void confirmDeleteAll(int n) {
        if (OpState.busy()) { say("توجد عملية قيد التنفيذ. انتظر حتى تنتهي."); return; }
        new android.app.AlertDialog.Builder(this)
                .setMessage("نقل " + n + " تسجيل إلى السلة؟ يمكنك استعادتها. تبقى الملفات في المعرض.")
                .setPositiveButton("نقل الكل إلى السلة", (d, w) -> doDeleteAll())
                .setNegativeButton("إلغاء", null).show();
    }

    /** Tally of a bulk delete. Only DELETED and ABSENT rows leave the list; anything else stays and is reported. */
    static String bulkSummary(int total, int deleted, int absent, int notOurs, int failed, int skipped) {
        StringBuilder s = new StringBuilder();
        s.append("نُقل إلى السلة ").append(deleted).append(" من ").append(total);
        if (absent > 0) s.append("، و").append(absent).append(" كانت محذوفة أصلًا وأُخفيت من القائمة");
        if (notOurs > 0) s.append("، ").append(notOurs).append(" لم تُحذف لأن التطبيق غير متأكد أنها من تسجيله");
        if (failed > 0) s.append("، ").append(failed).append(" تعذر حذفها وبقيت في القائمة");
        if (skipped > 0) s.append("، ").append(skipped).append(" لم تُحاول لأن تسجيلًا بدأ أثناء الحذف وبقيت في القائمة");
        return s.toString();
    }

    private void doDeleteAll() {
        if (RecorderService.sessionActive) { say("يوجد تسجيل قيد التشغيل. أوقفه أولًا."); return; }
        if (!OpState.begin("cleanup", "all", "deleteall")) { say("توجد عملية قيد التنفيذ. انتظر حتى تنتهي."); return; }
        final android.content.Context app = getApplicationContext();
        OpState.post("جاري الحذف");
        new Thread(() -> {
            String result = "تعذر إكمال الحذف، تحقق من القائمة";
            try {
                java.util.List<RecordingStore.Entry> snapshot = new java.util.ArrayList<>(RecordingStore.list(app));
                int del = 0, abs = 0, notOurs = 0, failed = 0, skipped = 0;
                for (RecordingStore.Entry e : snapshot) {
                    if (RecorderService.sessionActive) { skipped++; continue; }   // a recording began meanwhile: leave the rest
                    DeleteResult r;
                    try { r = deleteOne(app, e.uri); } catch (Throwable t) { r = DeleteResult.FAILED; }
                    switch (r) {
                        case DELETED: del++; break;
                        case ABSENT: RecordingStore.remove(app, e.uri); abs++; break;
                        case NOT_OURS: notOurs++; break;
                        default: failed++;
                    }
                }
                result = bulkSummary(snapshot.size(), del, abs, notOurs, failed, skipped);
            } catch (Throwable t) {
                result = "تعذر إكمال الحذف، تحقق من القائمة";
            } finally {
                OpState.end(result);
            }
            try { runOnUiThread(this::buildList); } catch (Throwable ignored) { }
        }, "deleteall").start();
    }

    private void doDelete(String uriString) {
        // re-check at confirm time: a recording or another operation may have started meanwhile
        if (RecorderService.sessionActive) { say("يوجد تسجيل قيد التشغيل. أوقفه أولًا."); return; }
        if (!OpState.begin("cleanup", uriString, "delete")) { say("توجد عملية قيد التنفيذ. انتظر حتى تنتهي."); return; }
        final android.content.Context app = getApplicationContext();
        OpState.post("جاري الحذف");
        new Thread(() -> {
            String result = "تعذر حذف التسجيل";
            try {
                DeleteResult r;
                try { r = deleteOne(app, uriString); } catch (Throwable t) { r = DeleteResult.FAILED; }
                switch (r) {
                    case DELETED: result = "نُقل التسجيل إلى السلة"; break;
                    case ABSENT: RecordingStore.remove(app, uriString); result = "التسجيل كان محذوفًا أصلًا وتم إخفاؤه من القائمة"; break;
                    case NOT_OURS: result = "لم يُحذف التسجيل لأن التطبيق غير متأكد أنه من تسجيلاته"; break;
                    default: result = "تعذر حذف التسجيل وبقي في القائمة";
                }
            } catch (Throwable t) {
                result = "تعذر إكمال الحذف، تحقق من القائمة";
            } finally {
                OpState.end(result);
            }
            try { runOnUiThread(this::buildList); } catch (Throwable ignored) { }
        }, "delete").start();
    }

    static DeleteResult deleteOne(android.content.Context ctx, String uriString) {
        return TrashStore.move(ctx, uriString) ? DeleteResult.DELETED : DeleteResult.FAILED;
    }

    /** Deletes only a row MediaStore attributes to this app (owner_package_name; per the official
     *  reference it may be NULL when ownership cannot be determined, which counts as NOT ours). */
    static DeleteResult permanentlyDeleteOne(android.content.Context ctx, String uriString) {
        Uri uri = Uri.parse(uriString);
        String owner = null;
        boolean rowSeen = false;
        try (android.database.Cursor c = ctx.getContentResolver().query(uri,
                new String[]{"owner_package_name"}, null, null, null)) {
            if (c != null && c.moveToFirst()) { rowSeen = true; owner = c.isNull(0) ? null : c.getString(0); }
        } catch (Exception e) {
            return DeleteResult.FAILED;
        }
        if (!rowSeen) return absentOrFailed(ctx, uri);
        if (!ctx.getPackageName().equals(owner)) return DeleteResult.NOT_OURS;
        try {
            return ctx.getContentResolver().delete(uri, null, null) > 0 ? DeleteResult.DELETED : absentOrFailed(ctx, uri);
        } catch (Exception e) {   // includes RecoverableSecurityException: never prompt, just report
            return DeleteResult.FAILED;
        }
    }

    private static DeleteResult absentOrFailed(android.content.Context ctx, Uri uri) {
        try (android.os.ParcelFileDescriptor p = ctx.getContentResolver().openFileDescriptor(uri, "r")) {
            return DeleteResult.FAILED;   // still readable: not gone
        } catch (java.io.FileNotFoundException gone) {
            return DeleteResult.ABSENT;
        } catch (Exception e) {
            return DeleteResult.FAILED;
        }
    }

    private void say(String msg) {
        status.setText(msg);
        Ui.announce(status, msg);
    }
}
