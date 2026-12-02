package com.hassan.screenrecorder;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class SettingsActivity extends Activity implements RecorderService.Listener {
    static final int REQ_FOLDER = 4711;
    private TextView folderStateView;

    static final String[] MIC_EXPLANATIONS = {
        "للصوت العام والتعليق المعتاد. ابدأ به وقارن صوته بالخيارات الأخرى.",
        "مهيأ للتعرف على الكلام. جربه عند تسجيل شرح بصوتك، ثم قارن الوضوح على هاتفك.",
        "مهيأ لصوت الفيديو. جربه عند تسجيل صوت أمام الهاتف؛ قد يختلف اتجاه الالتقاط حسب الجهاز. لا يشغل الكاميرا.",
        "يلتقط صوتًا خامًا إن دعمه الهاتف. جربه للمقارنة مع معالجة الهاتف المعتادة. قد تظهر ضوضاء أكثر. تقليل الضوضاء داخل التطبيق يبقى خيارًا منفصلًا."
    };

    static String[] micOptionLabels() {
        String[] labels = new String[AudioPipeline.MIC_SOURCE_NAMES.length];
        for (int i = 0; i < labels.length; i++) labels[i] = AudioPipeline.MIC_SOURCE_NAMES[i] + "\n" + MIC_EXPLANATIONS[i];
        return labels;
    }

    private void openAudioSection() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setTextDirection(View.TEXT_DIRECTION_RTL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        TextView audioHeading = Ui.label(this, "إعدادات الصوت: المصدر ونوع الميكروفون", 22);
        audioHeading.setAccessibilityHeading(true);
        root.addView(audioHeading);
        Button source = Ui.button(this, "");
        Runnable refreshSource = () -> {
            String text = "مصدر الصوت: " + MainActivity.sourceName(Prefs.audioSource(this));
            source.setText(text); source.setContentDescription(text + ". اضغط للاختيار");
        };
        refreshSource.run();
        source.setOnClickListener(v -> {
            final int[] modes = {RecorderService.MODE_MIC, RecorderService.MODE_INTERNAL | RecorderService.MODE_MIC, RecorderService.MODE_INTERNAL};
            final String[] names = {MainActivity.sourceName(modes[0]), MainActivity.sourceName(modes[1]), MainActivity.sourceName(modes[2])};
            int checked = 0;
            for (int i = 0; i < modes.length; i++) if (Prefs.audioSource(this) == modes[i]) checked = i;
            android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this).setTitle("مصدر الصوت")
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    Prefs.setAudioSource(this, modes[which]); refreshSource.run(); d.dismiss();
                    Ui.announce(root, MainActivity.sourceChosenMessage(modes[which]));
                }).setNegativeButton("إلغاء", null).create();
            dialog.getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            dialog.getWindow().getDecorView().setTextDirection(View.TEXT_DIRECTION_RTL);
            dialog.show();
        });
        root.addView(source);
        Button mic = Ui.button(this, "");
        Runnable refreshMic = () -> {
            String t = "نوع الميكروفون: " + AudioPipeline.MIC_SOURCE_NAMES[Prefs.micSource(this)];
            mic.setText(t); mic.setContentDescription(t + ". اضغط للاختيار");
        };
        refreshMic.run();
        mic.setOnClickListener(v -> {
            android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this).setTitle("نوع الميكروفون")
                .setSingleChoiceItems(micOptionLabels(), Prefs.micSource(this), (d, which) -> {
                    Prefs.setMicSource(this, which); refreshMic.run(); d.dismiss();
                    Ui.announce(root, "تم اختيار " + AudioPipeline.MIC_SOURCE_NAMES[which] + " للتسجيل القادم. لا يتغير الميكروفون داخل التسجيل الجاري. إن لم يدعمه الهاتف يُستخدم الميكروفون العادي ويُقال لك السبب عند بدء التسجيل");
                }).setNegativeButton("إلغاء", null).create();
            dialog.getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            dialog.getWindow().getDecorView().setTextDirection(View.TEXT_DIRECTION_RTL);
            dialog.show();
            // Native single-choice rows keep native checked-state speech. Allow the
            // explanation below each name to wrap instead of clipping to one line.
            dialog.getListView().post(() -> {
                for (int i = 0; i < dialog.getListView().getChildCount(); i++) {
                    View row = dialog.getListView().getChildAt(i);
                    if (row instanceof TextView) { ((TextView) row).setSingleLine(false); ((TextView) row).setMaxLines(12); }
                }
            });
        });
        root.addView(mic);
        root.addView(Ui.label(this, "تغيير نوع الميكروفون يطبق عند بدء التسجيل القادم، ولا يبدل الميكروفون داخل التسجيل الجاري.", 16));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        new android.app.AlertDialog.Builder(this).setTitle("المصدر ونوع الميكروفون")
                .setView(scroll).setPositiveButton("رجوع", null).show();
    }

    @Override protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_FOLDER || folderStateView == null) return;
        String m;
        if (res != RESULT_OK || data == null || data.getData() == null) {
            m = "لم يتغير المجلد المحدد";
        } else {
            android.net.Uri tree = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(tree,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION | android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                Prefs.setExportTree(this, tree.toString());
                m = FolderExport.stateText(this);
            } catch (Exception e) {
                m = "تعذر حفظ صلاحية هذا المجلد. اختر مجلدًا آخر";
            }
        }
        folderStateView.setText(m);
        Ui.announce(folderStateView, m);
    }

    private android.widget.TextView outcomeView;
    private View outcomeRoot;

    /** Stop pressed here: the saved / error result must reach this screen too, not only the notification. */
    @Override
    public void onState(String state, String message) {
        runOnUiThread(() -> {
            if (RecorderService.MSG_STARTED.equals(message) || RecorderService.MSG_RESUMED.equals(message)) return;
            outcomeView.setText(message);
            outcomeView.setVisibility(View.VISIBLE);
            Ui.announce(outcomeRoot, message);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        RecorderService.listener = this;
        String pending = RecorderService.takePendingOutcome();
        if (pending != null) onState(RecorderService.STATE_STOPPED, pending);
    }

    @Override
    protected void onPause() {
        if (RecorderService.listener == this) RecorderService.listener = null;
        super.onPause();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        getWindow().getDecorView().setTextDirection(View.TEXT_DIRECTION_RTL);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);
        setContentView(scroll);

        root.addView(Ui.label(this, "الإعدادات", 26));
        outcomeView = Ui.label(this, "", 18);
        outcomeView.setVisibility(View.GONE);
        outcomeRoot = root;
        root.addView(outcomeView);
        Button audioSection = Ui.button(this, "المصدر ونوع الميكروفون");
        audioSection.setOnClickListener(v -> openAudioSection());
        root.addView(audioSection);
        Button volume = Ui.button(this, "مستوى الصوت");
        volume.setOnClickListener(v -> {
            LinearLayout controls = new LinearLayout(this); controls.setOrientation(LinearLayout.VERTICAL);
            controls.setPadding(pad, pad, pad, pad);
            controls.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            addVolumeControls(controls, "صوت النظام", true);
            addVolumeControls(controls, "الميكروفون", false);
            ScrollView holder = new ScrollView(this); holder.addView(controls);
            new android.app.AlertDialog.Builder(this).setTitle("مستوى الصوت").setView(holder)
                .setPositiveButton("تم", null).show();
        });
        root.addView(volume);

        root.addView(Ui.checkbox(this, "تقوية صوت الميكروفون مع حماية القمم", Prefs.micBoost(this),
                (cb,on) -> Prefs.setMicBoost(this,on)));
        root.addView(Ui.label(this, "اختياري ومغلق افتراضيًا. يضاعف صوت الميكروفون قبل المزج ويحد القمم العالية، ولا يرفع مسار صوت النظام. قد يرفع ضوضاء الغرفة ويغير صوت القمم. يطبق من التسجيل القادم. 100 بالمئة في مستوى الصوت تعني المستوى الأصلي، وليست الحد الأقصى.", 16));
        root.addView(Ui.checkbox(this, "حفظ فوري عند ارتفاع الحرارة أو قلة المساحة", Prefs.emergencySave(this),
                (cb,on) -> Prefs.setEmergencySave(this,on)));
        root.addView(Ui.label(this, "مفعّل افتراضيًا. إذا أبلغ الهاتف عن حرارة مرتفعة جدًا، أو بقي أقل من 100 ميغابايت، يتوقف التسجيل ويُحفظ فورًا مع إعلان السبب.", 16));
        root.addView(Ui.checkbox(this, "جودة صوت أعلى (128 كيلوبت بدل 96)", Prefs.audioKbps(this) == 128,
                (cb, on) -> Prefs.setAudioKbps(this, on ? 128 : 96)));
        root.addView(Ui.label(this, "خيارات التسجيل", 20));
        Button cd = Ui.button(this, "");
        Runnable refreshCd = () -> {
            int c = Prefs.countdownSeconds(this);
            String t = c == 0 ? "العد التنازلي قبل التسجيل: بدون" : "العد التنازلي قبل التسجيل: " + c + " ثوانٍ";
            cd.setText(t);
            cd.setContentDescription(t + ". اضغط لتغييره");
        };
        refreshCd.run();
        cd.setOnClickListener(v -> {
            Prefs.setCountdownSeconds(this, Prefs.nextCountdown(Prefs.countdownSeconds(this)));
            refreshCd.run();
            Ui.announce(root, cd.getText().toString());
        });
        root.addView(cd);
        Button shake = Ui.button(this, "");
        Runnable refreshShake = () -> {
            String t = Prefs.shakeStop(this) ? "الإيقاف بهز الهاتف: مفعّل" : "الإيقاف بهز الهاتف: مغلق";
            shake.setText(t);
            shake.setContentDescription(t + ". هز الهاتف بقوة ثلاث مرات لإيقاف التسجيل وحفظه. اضغط لتغييره");
        };
        refreshShake.run();
        shake.setOnClickListener(v -> {
            Prefs.setShakeStop(this, !Prefs.shakeStop(this));
            refreshShake.run();
            Ui.announce(root, shake.getText().toString());
        });
        root.addView(shake);
        root.addView(Ui.checkbox(this, "إيقاف التسجيل وحفظه عند إطفاء الشاشة", Prefs.stopOnScreenOff(this),
                (cb, on) -> {
                    Prefs.setStopOnScreenOff(this, on);
                }));
        root.addView(Ui.label(this, "عند الاختيار يتوقف التسجيل ويُحفظ عند إطفاء الشاشة. النظام نفسه قد يوقف التسجيل عند القفل في بعض النسخ.", 16));
        final String[] qNames = {"جودة عادية، حجم أصغر", "جودة عالية", "جودة أعلى، حجم أكبر", "جودة ١٠٨٠ إذا دعمها الجهاز"};
        Button quality = Ui.button(this, "");
        Runnable refreshQuality = () -> {
            String text = "جودة الفيديو: " + qNames[Prefs.videoQuality(this)];
            quality.setText(text); quality.setContentDescription(text + ". اضغط للاختيار");
        };
        refreshQuality.run();
        quality.setOnClickListener(v -> {
            android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this).setTitle("جودة الفيديو")
            .setSingleChoiceItems(qNames, Prefs.videoQuality(this), (d, which) -> {
                Prefs.setVideoQuality(this, which); refreshQuality.run(); d.dismiss();
            }).setNegativeButton("إلغاء", null).create();
            dialog.getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            dialog.getWindow().getDecorView().setTextDirection(View.TEXT_DIRECTION_RTL);
            dialog.show();
        });
        root.addView(quality);
        root.addView(Ui.checkbox(this, "تقليل الضوضاء أثناء التسجيل", Prefs.denoise(this),
                (cb, on) -> Prefs.setDenoise(this, on)));
        root.addView(Ui.label(this, "تقليل الضوضاء أثناء التسجيل يخفض الأصوات الهادئة إلى النصف تقريبًا، وقد يخفف نهايات الكلمات الخافتة. إن سمعت قطعًا في الكلام فجرب إيقافه ثم قارن.", 16));
        root.addView(Ui.checkbox(this, "الأزرار العائمة أثناء التسجيل", Prefs.floatingControls(this),
                (cb, on) -> Prefs.setFloatingControls(this, on)));
        root.addView(Ui.checkbox(this, "الاهتزاز عند البدء والإيقاف المؤقت والحفظ", Prefs.haptics(this),
                (cb, on) -> {
                    Prefs.setHaptics(this, on);
                }));
        root.addView(Ui.checkbox(this, "نغمة قصيرة عند بدء التسجيل وانتهائه", Prefs.tones(this),
            (cb,on)->Prefs.setTones(this,on)));
        Button fps=Ui.button(this, "عدد الإطارات: " + (Prefs.frameRate(this)==0?"تلقائي":Prefs.frameRate(this)));
        fps.setOnClickListener(v->{
            int[] values={0,15,24,30,60}; String[] names={"تلقائي، حتى 30 حسب تغير الشاشة","15","24","30","60، حسب دعم الجهاز"};
            int checked=3;for(int i=0;i<values.length;i++)if(Prefs.frameRate(this)==values[i])checked=i;
            new android.app.AlertDialog.Builder(this).setTitle("عدد الإطارات في الثانية")
                .setSingleChoiceItems(names,checked,(d,w)->{Prefs.setFrameRate(this,values[w]);fps.setText("عدد الإطارات: "+names[w]);fps.setContentDescription(fps.getText());d.dismiss();})
                .setNegativeButton("إلغاء",null).show();
        });root.addView(fps);
        Button sound=Ui.button(this,"اختبار الصوت مع التشغيل");sound.setOnClickListener(v->startActivity(new android.content.Intent(this,SoundCheckActivity.class)));root.addView(sound);
        Button notificationStart = Ui.button(this, "إظهار زر بدء التسجيل في الإشعارات");
        notificationStart.setOnClickListener(v -> {
            boolean shown = RecorderApp.showStartNotification(this);
            Ui.announce(root, shown ? "زر بدء التسجيل متاح في إشعار التطبيق. يفتح موافقة تسجيل الشاشة قبل البدء" : "تعذر إظهار الإشعار. تحقق من إذن الإشعارات للتطبيق");
        });
        root.addView(notificationStart);
        root.addView(Ui.label(this, "زر بدء التسجيل داخل إشعار التطبيق، وليس بلاطة في لوحة الإعدادات السريعة. أثناء التسجيل يظهر إيقاف مؤقت وإيقاف وحفظ. ترتيب الإشعار وإظهاره يحددهما أندرويد وإذن الإشعارات.", 16));
        root.addView(Ui.label(this, "إدارة التسجيلات المحفوظة", 20));
        root.addView(Ui.checkbox(this, "السماح بتشغيل إزالة الصمت وتقليل الضوضاء في وقت واحد", Prefs.parallelProcessing(this),
                (cb, on) -> Prefs.setParallelProcessing(this, on)));
        root.addView(Ui.label(this, "إن لم تحدد هذا الخيار، تنتظر العمليات الجديدة دورها في قائمة الانتظار. عند تحديده قد يصبح الجهاز أبطأ ويستهلك البطارية أكثر، خاصة في الأجهزة المتوسطة، وقد تفشل عملية إذا لم يتسع الجهاز لها.", 16));
        Button full = Ui.button(this, "تنظيف كامل لتسجيل محفوظ");
        full.setContentDescription("تنظيف كامل لتسجيل محفوظ: يزيل الصمت ثم يقلل الضوضاء في نسخة جديدة، والأصل لا يتغير");
        full.setOnClickListener(v -> startActivity(new android.content.Intent(this, PickRecordingActivity.class)
                .putExtra(PickRecordingActivity.EXTRA_MODE, "full")));
        root.addView(full);
        Button cut = Ui.button(this, "إزالة الصمت من تسجيل محفوظ");
        cut.setOnClickListener(v -> startActivity(new android.content.Intent(this, PickRecordingActivity.class)
                .putExtra(PickRecordingActivity.EXTRA_MODE, "cut")));
        root.addView(cut);
        Button trim = Ui.button(this, "قص جزء من تسجيل محفوظ");
        trim.setContentDescription("قص جزء من تسجيل محفوظ: أدخل البداية والنهاية واسمع المعاينة قبل الحفظ");
        trim.setOnClickListener(v -> startActivity(new android.content.Intent(this, PickRecordingActivity.class)
                .putExtra(PickRecordingActivity.EXTRA_MODE, "trim")));
        root.addView(trim);
        final TextView folderState = Ui.label(this, FolderExport.stateText(this), 16);
        root.addView(folderState);
        Button pickFolder = Ui.button(this, "اختيار مجلد أو بطاقة لنسخ التسجيلات");
        pickFolder.setContentDescription("اختيار مجلد أو بطاقة لنسخ التسجيلات: تفتح شاشة النظام لاختيار المكان");
        pickFolder.setOnClickListener(v -> {
            try {
                startActivityForResult(new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_FOLDER);
            } catch (Exception e) {
                String m = "لا يدعم جهازك شاشة اختيار المجلدات";
                folderState.setText(m);
                Ui.announce(folderState, m);
            }
        });
        root.addView(pickFolder);
        Button exportBtn = Ui.button(this, "نسخ تسجيل محفوظ إلى المجلد المحدد");
        exportBtn.setOnClickListener(v -> {
            if (FolderExport.state(this) != FolderExport.OK) {
                String m = FolderExport.stateText(this);
                folderState.setText(m);
                Ui.announce(folderState, m);
                return;
            }
            startActivity(new android.content.Intent(this, PickRecordingActivity.class)
                    .putExtra(PickRecordingActivity.EXTRA_MODE, "export"));
        });
        root.addView(exportBtn);
        this.folderStateView = folderState;
        Button speedBtn = Ui.button(this, "تغيير سرعة تسجيل محفوظ");
        speedBtn.setContentDescription("تغيير سرعة تسجيل محفوظ: أدخل السرعة واسمع المعاينة قبل الحفظ، مع الحفاظ على طبقة الصوت");
        speedBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, PickRecordingActivity.class)
                .putExtra(PickRecordingActivity.EXTRA_MODE, "speed")));
        root.addView(speedBtn);
        Button pictureBtn = Ui.button(this, "تغيير صورة تسجيل محفوظ لصورتك");
        pictureBtn.setContentDescription("تغيير صورة تسجيل محفوظ لصورتك: اختر صورة من الهاتف وتسمع المعاينة قبل الحفظ، ويُنسخ الصوت دون تغيير");
        pictureBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, PickRecordingActivity.class)
                .putExtra(PickRecordingActivity.EXTRA_MODE, "picture")));
        root.addView(pictureBtn);
        Button compressBtn = Ui.button(this, "ضغط تسجيل محفوظ لحجم أصغر");
        compressBtn.setContentDescription("ضغط تسجيل محفوظ لحجم أصغر: أدخل جودة الفيديو وراجع الحجم المتوقع قبل الحفظ، ويُنسخ الصوت دون تغيير");
        compressBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, PickRecordingActivity.class)
                .putExtra(PickRecordingActivity.EXTRA_MODE, "compress")));
        root.addView(compressBtn);
        Button dn = Ui.button(this, "تقليل الضوضاء من تسجيل محفوظ");
        dn.setOnClickListener(v -> startActivity(new android.content.Intent(this, PickRecordingActivity.class)
                .putExtra(PickRecordingActivity.EXTRA_MODE, "denoise")));
        root.addView(dn);
        Button del = Ui.button(this, "نقل تسجيل محفوظ إلى السلة");
        del.setContentDescription("نقل تسجيل محفوظ إلى السلة: اختر التسجيل ثم أكد النقل");
        del.setOnClickListener(v -> startActivity(new android.content.Intent(this, PickRecordingActivity.class)
                .putExtra(PickRecordingActivity.EXTRA_MODE, "delete")));
        root.addView(del);
        Button delAll = Ui.button(this, "نقل جميع التسجيلات إلى السلة");
        delAll.setContentDescription("نقل جميع التسجيلات إلى السلة: تأكيد واحد قبل الحذف");
        delAll.setOnClickListener(v -> startActivity(new android.content.Intent(this, PickRecordingActivity.class)
                .putExtra(PickRecordingActivity.EXTRA_MODE, "deleteall")));
        root.addView(delAll);
        Button trash = Ui.button(this, "سلة المحذوفات");
        trash.setOnClickListener(v -> startActivity(new android.content.Intent(this, TrashActivity.class)));
        root.addView(trash);
        Button audioOnly = Ui.button(this, "حفظ الصوت فقط من تسجيل");
        audioOnly.setOnClickListener(v -> startActivity(new android.content.Intent(this, PickRecordingActivity.class)
            .putExtra(PickRecordingActivity.EXTRA_MODE, "audio")));
        root.addView(audioOnly);
        Button status = Ui.button(this, "مشاركة حالة التطبيق");
        status.setContentDescription("مشاركة حالة التطبيق: تقرير نصي لمشاركته مع المطوّر فقط");
        status.setOnClickListener(v -> {   // manual only: nothing is sent unless he picks a target
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(android.content.Intent.EXTRA_TEXT, AppStatusReport.build(AppStatusReport.collect(this)));
            try { startActivity(android.content.Intent.createChooser(i, "مشاركة حالة التطبيق")); }
            catch (Exception e) { Ui.announce(root, "تعذرت المشاركة"); }
        });
        root.addView(status);
        Button channel = Ui.button(this, "قناتنا على تليجرام");
        channel.setOnClickListener(v -> {
            try { startActivity(MainActivity.channelIntent()); }
            catch (android.content.ActivityNotFoundException e) { Ui.announce(root, "لا يوجد تطبيق لفتح الرابط"); }
        });
        root.addView(channel);
        Button back = Ui.button(this, "رجوع");
        back.setOnClickListener(v -> finish());
        root.addView(back);
    }

    static String volumeText(String name, int pct) {
        return "مستوى " + name + ": " + pct + " بالمئة";
    }

    /** Level readout plus raise/lower buttons for one source; changes apply from the next recording. */
    private void addVolumeControls(LinearLayout root, String name, boolean internal) {
        Button level = Ui.button(this, "");
        Runnable refreshLevel = () -> {
            String t = volumeText(name, internal ? Prefs.internalVolume(this) : Prefs.micVolume(this));
            level.setText(t);
            level.setContentDescription(t);
        };
        refreshLevel.run();
        level.setOnClickListener(v -> Ui.announce(root, level.getText().toString()));
        Button up = Ui.button(this, "رفع " + name);
        Button down = Ui.button(this, "خفض " + name);
        up.setOnClickListener(v -> stepVolume(root, name, internal, Prefs.VOL_STEP, refreshLevel));
        down.setOnClickListener(v -> stepVolume(root, name, internal, -Prefs.VOL_STEP, refreshLevel));
        root.addView(level); root.addView(up); root.addView(down);
    }

    private void stepVolume(LinearLayout root, String name, boolean internal, int delta, Runnable refreshLevel) {
        int cur = internal ? Prefs.internalVolume(this) : Prefs.micVolume(this);
        int next = Math.max(Prefs.VOL_MIN, Math.min(Prefs.VOL_MAX, cur + delta));
        if (next == cur) {
            Ui.announce(root, delta > 0 ? "بلغت أعلى مستوى، " + cur + " بالمئة" : "بلغت أدنى مستوى، " + cur + " بالمئة");
            return;
        }
        if (internal) Prefs.setInternalVolume(this, next); else Prefs.setMicVolume(this, next);
        refreshLevel.run();
        Ui.announce(root, volumeText(name, next) + ". يسري من التسجيل القادم");
    }

}
