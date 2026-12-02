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

/** Numeric trim for one saved recording: type start and end (or a short command), hear a read-back,
 *  confirm, and a NEW copy is saved. No timeline, no drag; everything is text and buttons.
 *  The original recording is never changed. */
public final class TrimActivity extends Activity {
    public static final String EXTRA_URI = "uri", EXTRA_DURATION_MS = "dur", EXTRA_LABEL = "label";
    static final String TAG = "trim";

    private TextView status;
    private EditText input;
    private Button modeBtn, previewBtn, confirmBtn;
    private int mode = TrimPlan.REMOVE;   // used when the typed text names neither احذف nor احتفظ
    private TrimPlan pending;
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
        root.addView(Ui.label(this, "قص جزء من تسجيل", 24));
        String dur = totalUs > 0 ? "مدة التسجيل " + TrimPlan.fmt(totalUs) + "." : "مدة التسجيل غير معروفة.";
        root.addView(Ui.label(this, (label == null ? "" : label + ". ") + dur
                + " اكتب البداية والنهاية، مثال: احذف من 10 إلى 25، أو احتفظ من 1:05 إلى 2:10. يبقى الأصل دون تغيير.", 16));
        input = new EditText(this);
        input.setHint("اكتب الأمر أو الوقت");
        input.setContentDescription("اكتب الأمر أو الوقت، مثال: احذف من 10 إلى 25");
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setTextSize(20);
        root.addView(input);
        modeBtn = Ui.button(this, "");
        refreshMode();
        modeBtn.setOnClickListener(v -> {
            mode = mode == TrimPlan.REMOVE ? TrimPlan.KEEP : TrimPlan.REMOVE;
            pending = null;
            refreshMode();
            Ui.announce(root, modeText());
        });
        root.addView(modeBtn);
        previewBtn = Ui.button(this, "اسمع المعاينة");
        previewBtn.setOnClickListener(v -> preview());
        root.addView(previewBtn);
        confirmBtn = Ui.button(this, "تأكيد وحفظ نسخة جديدة");
        confirmBtn.setOnClickListener(v -> confirm());
        root.addView(confirmBtn);
        status = Ui.label(this, OpState.lastFor(TAG), 18);
        root.addView(status);
        Button back = Ui.button(this, "رجوع");
        back.setOnClickListener(v -> finish());
        root.addView(back);
    }

    private String modeText() {
        return mode == TrimPlan.REMOVE ? "الوضع: حذف المدى المكتوب" : "الوضع: الاحتفاظ بالمدى المكتوب بس";
    }

    private void refreshMode() {
        String t = modeText() + ". اضغط للتبديل";
        modeBtn.setText(modeText());
        modeBtn.setContentDescription(t);
    }

    @Override protected void onResume() { super.onResume(); OpState.listen(listener); }
    @Override protected void onPause() { OpState.unlisten(listener); super.onPause(); }

    /** Parses and validates the typed text; null (with the reason spoken) when it is not usable. */
    private TrimPlan plan() {
        try {
            TrimCommandParser.Result r = TrimCommandParser.parse(input.getText().toString());
            int m = r.mode != 0 ? r.mode : mode;
            if (totalUs <= 0) { say("مدة التسجيل غير معروفة، ما أقدرش أقص بأمان"); return null; }
            return TrimPlan.of(m, r.startUs, r.endUs, totalUs);
        } catch (IllegalArgumentException e) {
            say(e.getMessage());
            return null;
        }
    }

    private void preview() {
        TrimPlan p = plan();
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
        final TrimPlan p = pending;
        pending = null;
        final android.content.Context app = getApplicationContext();
        final String src = uri;
        OpState.post("بدأ القص");
        new Thread(() -> {
            String result = "فشل القص";
            try {
                String stamp = String.valueOf(System.currentTimeMillis() % 100000);
                Uri out = PostProcessor.trim(app, Uri.parse(src), "Screen Recorder-trim-" + stamp, OpState::post,
                        p.mode, p.startUs, p.endUs);
                PostProcessor.publish(app, out, "تسجيل بعد القص");
                result = "تم إنشاء نسخة جديدة بعد القص، مدتها " + TrimPlan.fmt(p.resultUs()) + ". الأصل لم يتغير";
                OpLog.add(app, OpLog.TRIM_COPY, true, "");
            } catch (Throwable e) {
                result = spokenReason(e);
                OpLog.add(app, OpLog.TRIM_COPY, false, OpLog.why(e));
            } finally {
                OpState.end(result);
            }
        }, "trim").start();
    }

    /** Only our own Arabic reasons reach the screen; a raw system message becomes a plain failure line. */
    static String spokenReason(Throwable e) {
        String m = e.getMessage();
        if (m != null) for (int i = 0; i < m.length(); i++) if (m.charAt(i) >= 0x0600 && m.charAt(i) <= 0x06FF) return m;
        return "فشل القص. الأصل لم يتغير";
    }

    private void say(String msg) {
        status.setText(msg);
        Ui.announce(status, msg);
    }
}
