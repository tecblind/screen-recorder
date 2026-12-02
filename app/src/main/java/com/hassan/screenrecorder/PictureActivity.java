package com.hassan.screenrecorder;

import android.app.Activity;
import android.content.Intent;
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

/** Replace the recorded screen image with the user's own picture, for the WHOLE recording, as a NEW
 *  copy. Pick a picture, choose fill or fit, type zoom and offsets, hear a read-back, confirm. The
 *  original recording is never changed. Replacing only a chosen part is not built yet. */
public final class PictureActivity extends Activity {
    public static final String EXTRA_URI = "uri", EXTRA_DURATION_MS = "dur", EXTRA_LABEL = "label";
    static final String TAG = "picture";
    static final int REQ_PICK = 71;

    private TextView status, imageState;
    private EditText zoomIn, xIn, yIn, rangeIn;
    private Button modeBtn;
    private boolean fill = true;
    private Uri image;
    private int imgW, imgH;
    private String uri;
    private long totalUs;
    private int vw, vh;
    private PicturePlan pending;
    private String pendingKey;
    private PictureRange pendingRange;
    private final Consumer<String> listener = m -> runOnUiThread(() -> { if (status != null && OpState.isTag(TAG)) say(m); });

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        uri = getIntent().getStringExtra(EXTRA_URI);
        totalUs = getIntent().getLongExtra(EXTRA_DURATION_MS, 0) * 1000L;
        try {
            long[] info = PictureReplacer.videoInfo(this, Uri.parse(uri));
            vw = (int) info[0] & ~1; vh = (int) info[1] & ~1;
            if (info[2] > 0) totalUs = info[2];
        } catch (Exception ignored) { }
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
        root.addView(Ui.label(this, "تغيير صورة تسجيل لصورتك", 24));
        root.addView(Ui.label(this, (label == null ? "" : label + ". ")
                + "ستُنشأ نسخة جديدة فيها صورتك بدل صورة الشاشة، في التسجيل كله أو في جزء منه، ويُنسخ الصوت دون تغيير. يبقى الأصل دون تغيير.", 16));
        Button pick = Ui.button(this, "اختيار الصورة");
        pick.setContentDescription("اختيار صورة من الهاتف");
        pick.setOnClickListener(v -> pickImage());
        root.addView(pick);
        imageState = Ui.label(this, "لم يتم اختيار صورة", 16);
        root.addView(imageState);
        modeBtn = Ui.button(this, "");
        modeBtn.setOnClickListener(v -> { fill = !fill; pending = null; updateMode(); say(fill ? "ستملأ الصورة الشاشة مع قص الجزء الزائد" : "ستظهر الصورة كاملة وقد تحيط بها حواف سوداء"); });
        root.addView(modeBtn);
        updateMode();
        root.addView(Ui.label(this, "الجزء الذي ستتغير صورته. اتركه فارغًا للتسجيل كله، أو اكتب مثلًا: من 0:30 إلى 1:10", 16));
        rangeIn = field(root, "فاضي يعني التسجيل كله", "");
        rangeIn.setContentDescription("الجزء المطلوب. فاضي يعني التسجيل كله. مثال: من 0:30 إلى 1:10");
        root.addView(Ui.label(this, "التكبير من 1 إلى 4", 16));
        zoomIn = field(root, "التكبير من 1 إلى 4", "1");
        root.addView(Ui.label(this, "الإزاحة الأفقية من -100 إلى 100، موجب يمين", 16));
        xIn = field(root, "الإزاحة الأفقية من -100 إلى 100، موجب يمين", "0");
        root.addView(Ui.label(this, "الإزاحة الرأسية من -100 إلى 100، موجب لتحت", 16));
        yIn = field(root, "الإزاحة الرأسية من -100 إلى 100، موجب لتحت", "0");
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

    private EditText field(LinearLayout root, String hint, String initial) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(initial);
        e.setContentDescription(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setTextSize(20);
        root.addView(e);
        return e;
    }

    private void updateMode() {
        modeBtn.setText(fill ? "الوضع: ملء الشاشة" : "الوضع: الصورة كاملة");
        modeBtn.setContentDescription(fill ? "الوضع: ملء الشاشة. اضغط للتبديل للصورة كاملة" : "الوضع: الصورة كاملة. اضغط للتبديل لملء الشاشة");
    }

    @Override protected void onResume() { super.onResume(); OpState.listen(listener); }
    @Override protected void onPause() { OpState.unlisten(listener); super.onPause(); }

    private void pickImage() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        try { startActivityForResult(i, REQ_PICK); } catch (Exception e) { say("لا يوجد تطبيق لاختيار الصور على هذا الهاتف"); }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null || data.getData() == null) return;
        setImage(data.getData());
    }

    /** Package-visible so a JVM test can feed a picture without the system chooser. */
    void setImage(Uri u) {
        int[] sz = PictureReplacer.imageSize(this, u);
        pending = null;
        if (sz[0] <= 0) { image = null; imageState.setText("تعذر قراءة الصورة. اختار صورة تانية"); say("تعذر قراءة الصورة. اختار صورة تانية"); return; }
        image = u; imgW = sz[0]; imgH = sz[1];
        String orient = imgW > imgH ? "عرضية" : imgW < imgH ? "طولية" : "مربعة";
        String m = "الصورة المحددة: " + imgW + " في " + imgH + " بكسل، " + orient + ". (هذه بيانات الملف فقط، وليست وصفًا لمحتوى الصورة.) اضغط اختيار الصورة مرة أخرى لتغييرها.";
        imageState.setText(m);
        Ui.announce(imageState, m);
    }

    private String key() {
        return String.valueOf(image) + "|" + fill + "|" + zoomIn.getText() + "|" + xIn.getText() + "|" + yIn.getText() + "|" + rangeIn.getText();
    }

    private PictureRange range;

    private PicturePlan plan() {
        try {
            range = null;
            if (image == null) { say("اختر الصورة أولًا"); return null; }
            if (totalUs <= 0 || vw <= 0 || vh <= 0) { say("مدة أو مقاس التسجيل غير معروف، ما أقدرش أكمل بأمان"); return null; }
            range = PictureRange.of(rangeIn.getText().toString(), totalUs);
            return PicturePlan.of(fill, PicturePlan.parse(zoomIn.getText().toString()),
                    PicturePlan.parse(xIn.getText().toString()), PicturePlan.parse(yIn.getText().toString()), vw, vh, imgW, imgH);
        } catch (IllegalArgumentException e) {
            say(e.getMessage());
            return null;
        }
    }

    private void preview() {
        PicturePlan p = plan();
        if (p == null) { pending = null; return; }
        pending = p;
        pendingKey = key();
        pendingRange = range;
        say(p.readBack(range));
    }

    private void confirm() {
        if (pending == null || !key().equals(pendingKey)) {
            pending = null;
            say("اسمع المعاينة أولًا، ثم اضغط تأكيد");
            return;
        }
        if (RecorderService.sessionActive) { say("يوجد تسجيل قيد التشغيل. أوقفه أولًا."); return; }
        if (!OpState.begin("process", uri, TAG)) { say("توجد عملية قيد التنفيذ. انتظر حتى تنتهي."); return; }
        final PicturePlan p = pending;
        final PictureRange rg = pendingRange;
        pending = null;
        final android.content.Context app = getApplicationContext();
        final String src = uri;
        final Uri img = image;
        OpState.post("بدأ تغيير الصورة");
        new Thread(() -> {
            String result = "فشل تغيير الصورة. الأصل لم يتغير";
            try {
                String stamp = String.valueOf(System.currentTimeMillis() % 100000);
                Uri out = PictureReplacer.replace(app, Uri.parse(src), img, p.fill, p.zoom, p.offX, p.offY, rg, "Screen Recorder-picture-" + stamp, OpState::post);
                PostProcessor.publish(app, out, "تسجيل بصورتي");
                result = (rg.whole() ? "تم إنشاء نسخة جديدة بصورتك طول التسجيل. " : "تم إنشاء نسخة جديدة بصورتك في الجزء المحدد. ") + "الأصل لم يتغير";
                OpLog.add(app, OpLog.PICTURE_COPY, true, "");
            } catch (Throwable e) {
                result = TrimActivity.spokenReason(e);
                OpLog.add(app, OpLog.PICTURE_COPY, false, OpLog.why(e));
            } finally {
                OpState.end(result);
            }
        }, "picture").start();
    }

    private void say(String msg) {
        status.setText(msg);
        Ui.announce(status, msg);
    }
}
