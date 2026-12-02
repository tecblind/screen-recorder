package com.hassan.screenrecorder;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.content.FileProvider;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.File;

/** Per-recording actions, all on-screen for TalkBack: play, cut silence, denoise, share, delete. */
public final class RecordingActivity extends Activity {
    private Uri uri;
    private TextView status;
    private volatile boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        getWindow().getDecorView().setTextDirection(View.TEXT_DIRECTION_RTL);
        uri = Uri.parse(getIntent().getStringExtra("uri"));

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);
        setContentView(scroll);

        root.addView(Ui.label(this, "خيارات التسجيل", 24));
        status = Ui.label(this, "", 18);
        root.addView(status);

        Button play = Ui.button(this, "تشغيل");
        play.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "video/mp4");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try { startActivity(i); } catch (Exception e) { say("لا يوجد مشغل فيديو متاح"); }
        });
        root.addView(play);

        Button cut = Ui.button(this, "إزالة الصمت");
        cut.setContentDescription("إزالة الصمت من الصوت والفيديو وإنشاء نسخة جديدة");
        cut.setOnClickListener(v -> process(false));
        root.addView(cut);

        Button denoise = Ui.button(this, "تقليل الضوضاء");
        denoise.setContentDescription("تقليل الضوضاء من الصوت وإنشاء نسخة جديدة");
        denoise.setOnClickListener(v -> process(true));
        root.addView(denoise);

        Button share = Ui.button(this, "مشاركة");
        share.setOnClickListener(v -> share());
        root.addView(share);

        Button report = Ui.button(this, "مشاركة تقرير التسجيل");
        report.setContentDescription("مشاركة تقرير نصي عن التقاط الصوت لهذا التسجيل، من غير صوت ولا ملفات");
        report.setOnClickListener(v -> shareReport());
        root.addView(report);

        Button delete = Ui.button(this, "حذف");
        delete.setOnClickListener(v -> confirmDelete());
        root.addView(delete);

        Button back = Ui.button(this, "رجوع");
        back.setOnClickListener(v -> finish());
        root.addView(back);
    }

    /** Irreversible delete needs an explicit confirmation step (TalkBack-safe dialog),
     *  and success is only announced when a row was actually deleted. */
    private void confirmDelete() {
        new android.app.AlertDialog.Builder(this)
                .setMessage("نقل هذا التسجيل إلى سلة المحذوفات؟ يمكنك استعادته من إعدادات التطبيق. لا يختفي من المعرض ولا تُحرر مساحته.")
                .setPositiveButton("نقل إلى السلة", (d, w) -> deleteNow())
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void deleteNow() {
        if (OpState.busy() || RecorderService.sessionActive) { say("انتظر انتهاء التسجيل أو المعالجة"); return; }
        if (TrashStore.move(this, uri.toString())) { say("نُقل التسجيل إلى السلة"); finish(); }
        else say("تعذر النقل إلى السلة، لم يُحذف التسجيل");
    }

    private void process(boolean denoiseMode) {
        if (busy) return;
        if (RecorderService.sessionActive) { say("يوجد تسجيل قيد التشغيل. أوقفه أولًا."); return; }
        if (!OpState.begin("process", uri.toString(), denoiseMode ? "denoise" : "cut")) { say("توجد عملية قيد التنفيذ. انتظر حتى تنتهي."); return; }
        busy = true;
        say(denoiseMode ? "بدأ تقليل الضوضاء" : "بدأت إزالة الصمت");
        new Thread(() -> {
            try {
                String stamp = String.valueOf(System.currentTimeMillis() % 100000);
                Uri out;
                if (denoiseMode) {
                    out = PostProcessor.denoise(this, uri, "Screen Recorder-clean-" + stamp, this::postSay);
                    PostProcessor.publish(this, out, "تسجيل بعد تقليل الضوضاء");
                    OpLog.add(this, OpLog.DENOISE_COPY, true, "");
                    postSay("تم إنشاء نسخة بعد تقليل الضوضاء");
                } else {
                    out = PostProcessor.cutSilence(this, uri, "Screen Recorder-no-silence-" + stamp, this::postSay);
                    PostProcessor.publish(this, out, "تسجيل بعد إزالة الصمت");
                    OpLog.add(this, OpLog.SILENCE_COPY, true, "");
                    postSay("تم إنشاء نسخة بدون الصمت");
                }
            } catch (Exception e) {
                OpLog.add(this, denoiseMode ? OpLog.DENOISE_COPY : OpLog.SILENCE_COPY, false, OpLog.why(e));
                postSay(e.getMessage() == null ? "فشلت المعالجة" : e.getMessage());
            } finally {
                busy = false;
                OpState.end(null);
            }
        }, "process").start();
    }

    private void share() {
        ShareHelper.share(this, uri, this::postSay);
    }

    /** Manual only: sends the counters text through the system chooser. Nothing is sent unless
     *  the user picks a target. */
    private void shareReport() {
        String text = RecordingReport.load(getFilesDir(), uri.toString());
        if (text == null) { say("لا يوجد تقرير لهذا التسجيل، التقرير يُحفظ فقط للتسجيلات الجديدة"); return; }
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, text);
        try { startActivity(Intent.createChooser(i, "مشاركة تقرير التسجيل")); }
        catch (Exception e) { say("تعذرت مشاركة التقرير"); }
    }

    private void say(String msg) {
        status.setText(msg);
        Ui.announce(status, msg);
    }

    private void postSay(String msg) {
        runOnUiThread(() -> say(msg));
    }
}
