package com.hassan.screenrecorder;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.function.Consumer;

/** Playback speed for one saved recording: type a number (0.5 to 3), hear a read-back, confirm, and a
 *  NEW copy is saved. The original recording is never changed. */
public final class SpeedActivity extends Activity {
    public static final String EXTRA_URI = "uri", EXTRA_DURATION_MS = "dur", EXTRA_LABEL = "label";
    static final String TAG = "speed";

    private TextView status;
    private EditText input;
    private SpeedPlan pending;
    private String pendingText;
    private String uri;
    private long totalUs;
    private final Consumer<String> listener = m -> runOnUiThread(() -> { if (status != null && OpState.isTag(TAG)) say(m); });

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        uri = getIntent().getStringExtra(EXTRA_URI);
        totalUs = getIntent().getLongExtra(EXTRA_DURATION_MS, 0) * 1000L;
        String label = getIntent().getStringExtra(EXTRA_LABEL);
        getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        getWindow().getDecorView().setTextDirection(View.TEXT_DIRECTION_RTL);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);
        setContentView(scroll);
        root.addView(Ui.label(this, "تغيير سرعة تسجيل", 24));
        String dur = totalUs > 0 ? "مدة التسجيل " + TrimPlan.fmt(totalUs) + "." : "مدة التسجيل غير معروفة.";
        root.addView(Ui.label(this, (label == null ? "" : label + ". ") + dur
                + " اكتب السرعة من 0.5 إلى 3، مثال: 1.5 أسرع، أو 0.75 أبطأ. يبقى الأصل دون تغيير.", 16));
        input = new EditText(this);
        input.setHint("اكتب السرعة");
        input.setContentDescription("اكتب السرعة من 0.5 إلى 3، مثال: 1.5");
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setTextSize(20);
        root.addView(input);
        Button previewBtn = Ui.button(this, "اسمع المعاينة");
        previewBtn.setOnClickListener(v -> preview());
        root.addView(previewBtn);
        Button confirmBtn = Ui.button(this, "تأكيد وحفظ نسخة جديدة");
        confirmBtn.setOnClickListener(v -> confirm());
        root.addView(confirmBtn);
        status = Ui.label(this, OpState.lastFor(TAG), 18);
        root.addView(status);
        Button back = Ui.button(this, "رجوع");
        back.setOnClickListener(v -> finish());
        root.addView(back);
    }

    @Override protected void onResume() { super.onResume(); OpState.listen(listener); }
    @Override protected void onPause() { OpState.unlisten(listener); super.onPause(); }

    private SpeedPlan plan() {
        try {
            if (totalUs <= 0) { say("مدة التسجيل غير معروفة، ما أقدرش أغيّر السرعة بأمان"); return null; }
            return SpeedPlan.of(SpeedPlan.parse(input.getText().toString()), totalUs);
        } catch (IllegalArgumentException e) {
            say(e.getMessage());
            return null;
        }
    }

    private void preview() {
        SpeedPlan p = plan();
        if (p == null) { pending = null; return; }
        pending = p;
        pendingText = input.getText().toString();
        say(p.readBack());
    }

    private void confirm() {
        if (pending == null || !input.getText().toString().equals(pendingText)) {
            pending = null;
            say("اسمع المعاينة أولًا، ثم اضغط تأكيد");
            return;
        }
        if (RecorderService.sessionActive) { say("يوجد تسجيل قيد التشغيل. أوقفه أولًا."); return; }
        if (!OpState.begin("process", uri, TAG)) { say("توجد عملية قيد التنفيذ. انتظر حتى تنتهي."); return; }
        final SpeedPlan p = pending;
        pending = null;
        final android.content.Context app = getApplicationContext();
        final String src = uri;
        OpState.post("بدأ تغيير السرعة");
        new Thread(() -> {
            String result = "فشل تغيير السرعة";
            try {
                String stamp = String.valueOf(System.currentTimeMillis() % 100000);
                Uri out = PostProcessor.speed(app, Uri.parse(src), "Screen Recorder-speed-" + stamp, OpState::post, p.speed);
                PostProcessor.publish(app, out, "تسجيل بسرعة ×" + p.label());
                result = "تم إنشاء نسخة جديدة بسرعة ×" + p.label() + ". الأصل لم يتغير";
                OpLog.add(app, OpLog.SPEED_COPY, true, "");
            } catch (Throwable e) {
                result = TrimActivity.spokenReason(e);
                OpLog.add(app, OpLog.SPEED_COPY, false, OpLog.why(e));
            } finally {
                OpState.end(result);
            }
        }, "speed").start();
    }

    private void say(String msg) {
        status.setText(msg);
        Ui.announce(status, msg);
    }
}
