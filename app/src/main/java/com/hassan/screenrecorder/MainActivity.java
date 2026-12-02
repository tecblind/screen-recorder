package com.hassan.screenrecorder;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends Activity implements RecorderService.Listener {
    private static final int MODE_INTERNAL = RecorderService.MODE_INTERNAL;
    private static final int MODE_MIC = RecorderService.MODE_MIC;

    private LinearLayout root;
    private LinearLayout listBox;
    private TextView status;
    private static final String KEY_MODE = "mode";
    private static final String KEY_DENOISE = "denoise";
    public static final String EXTRA_AUTOSTART = "autostart";
    private int mode = -1;   // -1 = source not chosen yet (first run); then the saved choice
    private boolean denoise;   // mirror of Prefs.denoise; Prefs is the single source for every start path
    private Button recordToggle;
    private Button shareLast;
    private boolean soundCheck;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) soundCheck=savedInstanceState.getBoolean("sound_check",false);
        denoise = Prefs.denoise(this);
        getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        getWindow().getDecorView().setTextDirection(View.TEXT_DIRECTION_RTL);

        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad * 5);   // room to scroll the last item above the floating bar
        scroll.addView(root);
        setContentView(scroll);

        status = Ui.label(this, RecorderService.sessionActive ? "التسجيل قيد التشغيل" : "جاهز", 18);
        recordToggle = Ui.button(this, "بدء التسجيل");
        recordToggle.setOnClickListener(v -> {
            if (RecorderService.sessionActive) requestStop(); else requestStart();
        });
        root.addView(recordToggle);
        root.addView(status);
        shareLast=Ui.button(this,"مشاركة آخر تسجيل محفوظ");
        shareLast.setOnClickListener(v->{String uri=getSharedPreferences("settings",0).getString("last_saved_uri",null);
            if(uri!=null)ShareHelper.share(this,Uri.parse(uri),this::setStatus);
        });
        root.addView(shareLast); refreshShareLast();
        refreshRecordToggle();
        mode = Prefs.audioSource(this);
        android.content.SharedPreferences pref = getSharedPreferences("settings", MODE_PRIVATE);
        if (!pref.getBoolean("source_notice_044", false)) {
            pref.edit().putBoolean("source_notice_044", true).apply();
            android.widget.Toast.makeText(this, sourceChosenMessage(mode), android.widget.Toast.LENGTH_LONG).show();
        }
        Button settings = Ui.button(this, "الإعدادات");
        settings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        root.addView(settings);

        root.addView(Ui.label(this, "التسجيلات", 20));
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(listBox);
        if (savedInstanceState == null) {
            if(Build.VERSION.SDK_INT>=33 && !RecorderService.sessionActive && !getIntent().getBooleanExtra(EXTRA_AUTOSTART,false)
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED
                && !getSharedPreferences("settings",0).getBoolean("notice_requested",false)) {
                getSharedPreferences("settings",0).edit().putBoolean("notice_requested",true).apply();
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},450);
            }
            handleAutostart(getIntent());
        }
        else if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_AUTOSTART, false)) IdleBarService.ackLaunch();
    }

    static final String CHANNEL_URL = "https://t.me/tecblind";

    static Intent channelIntent() {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(CHANNEL_URL));
    }

    private void openChannel() {
        try {
            startActivity(channelIntent());
        } catch (android.content.ActivityNotFoundException e) {
            setStatus("لا يوجد تطبيق لفتح الرابط");
        }
    }

    /** "بدء التسجيل" from the floating bar: use the source saved once by the user (Settings changes it),
     *  then the normal flow, including the system capture consent. No saved choice = just open and ask. */
    static final String MSG_START_PENDING = "طلب البدء قيد التنفيذ بالفعل، أكمل شاشة الموافقة";
    private static final long INFLIGHT_MS = 60_000;
    /** Set while a start waits for permissions / capture consent. Released on cancel, refusal, an
     *  overlay-permission detour, a successful consent, or after 60 s, so it can never stay stuck. */
    private static volatile long inflightSince;

    static boolean startInflight() {
        long t = inflightSince;
        return t != 0 && android.os.SystemClock.elapsedRealtime() - t < INFLIGHT_MS;
    }

    static void endInflight() { inflightSince = 0; }

    /** "بدء التسجيل" on the main screen: same guarded flow as the floating bar and Settings. */
    private void requestStart() {
        if (RecorderService.sessionActive) { setStatus(RecorderService.MSG_ALREADY_RECORDING); return; }
        if (startInflight()) { setStatus(MSG_START_PENDING); return; }
        if (Prefs.audioSource(this) < 0) { setStatus("اختر مصدر الصوت أولًا"); return; }
        inflightSince = android.os.SystemClock.elapsedRealtime();
        denoise = Prefs.denoise(this);
        refreshModeButtons();
        beginFlow();
    }

    /** "إيقاف التسجيل" on the main screen: stops and saves; says so when nothing is recording. */
    private void requestStop() {
        if (!RecorderService.sessionActive) { setStatus("لا يوجد تسجيل قيد التشغيل"); return; }
        Intent i = new Intent(this, RecorderService.class);
        i.setAction(RecorderService.ACTION_STOP);
        startService(i);
        setStatus("جاري الإيقاف والحفظ");
    }

    private void handleAutostart(Intent intent) {
        if (intent == null || !intent.getBooleanExtra(EXTRA_AUTOSTART, false)) return;
        soundCheck=intent.getBooleanExtra("sound_check",false);
        intent.removeExtra("sound_check");
        IdleBarService.ackLaunch();   // we really are running: the floating bar may now go
        intent.removeExtra(EXTRA_AUTOSTART);
        if (RecorderService.sessionActive) { setStatus(RecorderService.MSG_ALREADY_RECORDING); return; }
        if (startInflight()) { setStatus(MSG_START_PENDING); return; }
        if (Prefs.audioSource(this) < 0) { setStatus("اختر مصدر الصوت أولًا"); return; }
        inflightSince = android.os.SystemClock.elapsedRealtime();
        denoise = Prefs.denoise(this);
        refreshModeButtons();
        refreshDenoise();
        beginFlow();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleAutostart(intent);
        handleShareIntent(intent);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("sound_check",soundCheck);
        out.putInt(KEY_MODE, mode);
        out.putBoolean(KEY_DENOISE, denoise);
    }

    static String sourceName(int m) {
        if (m == MODE_INTERNAL) return "صوت النظام فقط";
        if (m == MODE_MIC) return "الميكروفون فقط";
        if (m == (MODE_INTERNAL | MODE_MIC)) return "النظام والميكروفون معًا";
        return "غير محدد";
    }

    /** Package-private for tests: the source the next recording will use (-1 = not chosen). */
    int currentMode() { return mode; }

    private void refreshModeButtons() { mode = Prefs.audioSource(this); }

    private void handleShareIntent(Intent i) {
        if(i==null)return;
        String uri=i.getStringExtra("share_saved_uri");i.removeExtra("share_saved_uri");
        if(uri==null)return;
        for(RecordingStore.Entry e:RecordingStore.list(this)) if(uri.equals(e.uri)) {
            ShareHelper.share(this,Uri.parse(uri),this::setStatus);return;
        }
        setStatus("هذا التسجيل غير موجود في القائمة");
    }

    private void refreshShareLast() {
        if(shareLast==null)return;
        String uri=getSharedPreferences("settings",0).getString("last_saved_uri",null);
        shareLast.setVisibility(uri!=null&&!TrashStore.contains(this,uri)?View.VISIBLE:View.GONE);
    }

    private void refreshRecordToggle() {
        if (recordToggle == null) return;
        String text = RecorderService.sessionActive ? "إيقاف التسجيل" : "بدء التسجيل";
        recordToggle.setText(text);
        recordToggle.setContentDescription(text);
    }

    /** Spoken after the user picks a source on the main screen. Names the actual source; points to Settings for changing it. */
    static String sourceChosenMessage(int mode) {
        return "تم اختيار " + sourceName(mode) + ". يمكنك تغييره من الإعدادات";
    }

    private static String denoiseName(boolean on) { return on ? "تقليل الضوضاء مفعّل" : "تقليل الضوضاء غير مفعّل"; }

    private void refreshDenoise() { }   // the saved source and denoise values are shown only in Settings

    private void beginFlow() {
        if (Prefs.audioSource(this) < 0) {
            endInflight();
            setStatus("اختر مصدر الصوت أولًا");
            return;
        }
        mode = Prefs.audioSource(this);
        if (Prefs.floatingControls(this) && !Settings.canDrawOverlays(this)) {
            endInflight();   // the user leaves for system settings; the start must be asked again
            setStatus("فعّل إذن الظهور فوق التطبيقات");
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
            return;
        }
        launchProjection();
    }

    private void launchProjection() {
        MediaProjectionManager mgr = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mgr.createScreenCaptureIntent(), 42);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == 42) {
            endInflight();   // consent answered either way; RecorderService's own guard covers the rest
            if (resultCode == RESULT_OK && data != null) {
                // the activity may have been recreated during the consent dialog: re-read the
                // saved choices, and never start with an unset source (-1 would mean both sources)
                int src = Prefs.audioSource(this);
                if (src != MODE_INTERNAL && src != MODE_MIC && src != (MODE_INTERNAL | MODE_MIC)) {
                    setStatus("اختر مصدر الصوت أولًا");
                    return;
                }
                mode = src;
                denoise = Prefs.denoise(this);
                Intent i = new Intent(this, RecorderService.class);
                i.setAction(RecorderService.ACTION_START);
                i.putExtra("resultCode", resultCode);
                i.putExtra("data", data);
                i.putExtra("mode", mode);
                i.putExtra("denoise", denoise);
                i.putExtra("sound_check",soundCheck);
                soundCheck=false;
                setStatus("جاري البدء. " + sourceName(mode) + ". " + denoiseName(denoise));
                startService(i);
            } else {
                setStatus("تم إلغاء موافقة تسجيل الشاشة");
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        if(req==450){
            if(grants.length==0||grants[0]!=PackageManager.PERMISSION_GRANTED)setStatus("إشعار البدء يحتاج السماح بالإشعارات. يمكنك استخدام الزر العائم أو التطبيق.");
            return;
        }
        boolean granted = grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            beginFlow();
        } else if (req == 2) {
            // Notification denial must not block recording: the foreground-service
            // notification still posts (system docs), and the result is announced
            // and kept in-app. Skipping straight to projection avoids a re-request loop.
            setStatus("لن تظهر التنبيهات خارج التطبيق؛ ستصلك النتيجة هنا داخل التطبيق");
            // (the start continues to consent, so the in-flight guard stays set)
            launchProjection();
        } else {
            endInflight();
            setStatus("بدون إذن الميكروفون لا يمكن التسجيل");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        RecorderService.listener = this;
        String pending = RecorderService.takePendingOutcome();
        if (pending != null) onState(RecorderService.STATE_STOPPED, pending);
        denoise = Prefs.denoise(this);   // live denoise is changed in Settings only
        refreshModeButtons();   // picks up source/denoise changes made in Settings
        refreshRecordToggle();
        refreshShareLast();
        refreshList();
        handleShareIntent(getIntent());
    }

    @Override
    protected void onPause() {
        if (RecorderService.listener == this) RecorderService.listener = null;
        super.onPause();
    }

    private void refreshList() {
        // drop registry entries the user deleted outside the app (Gallery); skipped while
        // capturing so an in-progress pending row is never probed as absent
        if (!RecorderService.sessionActive) RecordingStore.reconcile(this);
        adoptMissingRecordings();
        List<RecordingStore.Entry> items = RecordingStore.list(this);
        java.util.Map<String, String> details = new java.util.HashMap<>();
        for (RecordingStore.Entry e : items) details.put(e.uri, RecordingStore.sizeAndKind(this, e));
        renderList(items, details);
    }

    private int listRefreshGeneration;
    volatile Thread listRefreshThread;

    /** Stop callbacks must not do resolver IO on the UI/TalkBack thread. */
    private void refreshListAfterStop() {
        final int generation = ++listRefreshGeneration;
        final android.content.Context app = getApplicationContext();
        listRefreshThread = new Thread(() -> {
            if (!RecorderService.sessionActive) RecordingStore.reconcile(app);
            // Adoption uses this activity only for its resolver; it does not touch views.
            adoptMissingRecordings();
            List<RecordingStore.Entry> items = RecordingStore.list(app);
            java.util.Map<String, String> details = new java.util.HashMap<>();
            for (RecordingStore.Entry e : items) details.put(e.uri, RecordingStore.sizeAndKind(app, e));
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed() && generation == listRefreshGeneration) renderList(items, details);
            });
        }, "recording-list-refresh");
        listRefreshThread.start();
    }

    private void renderList(List<RecordingStore.Entry> items, java.util.Map<String, String> details) {
        listBox.removeAllViews();
        if (items.isEmpty()) {
            listBox.addView(Ui.label(this, "لا توجد تسجيلات بعد", 16));
            return;
        }
        boolean hasProcessed = false;
        for (RecordingStore.Entry e : items) if (ProcessJobs.isProcessed(e)) hasProcessed = true;
        for (int pass = 0; pass < 2; pass++) {
        final boolean wantProcessed = pass == 1;
        if (hasProcessed) {
            boolean any = false;
            for (RecordingStore.Entry e : items) if (ProcessJobs.isProcessed(e) == wantProcessed) any = true;
            if (!any) continue;
            TextView head = Ui.label(this, wantProcessed ? "تسجيلات بعد إزالة الصمت أو تقليل الضوضاء" : "التسجيلات العادية", 20);
            head.setAccessibilityHeading(true);
            listBox.addView(head);
        } else if (wantProcessed) break;
        for (RecordingStore.Entry e : items) {
            if (hasProcessed && ProcessJobs.isProcessed(e) != wantProcessed) continue;
            String dur = e.durationMs > 0
                    ? String.format(Locale.US, "%d:%02d", e.durationMs / 60000, (e.durationMs / 1000) % 60)
                    : "مدة غير معروفة";
            dur = dur + details.get(e.uri);
            String when = formatWhen(e.createdMs);
            String statusSuffix = e.status == null ? "" : "، الحالة: " + e.status;
            Button b = Ui.button(this, when + "، المدة " + dur + statusSuffix);
            b.setContentDescription(when + "، المدة " + dur + statusSuffix + "، اضغط للخيارات");
            b.setOnClickListener(v -> {
                Intent i = new Intent(this, RecordingActivity.class);
                i.putExtra("uri", e.uri);
                startActivity(i);
            });
            listBox.addView(b);
            Button shareBtn = Ui.button(this, "مشاركة التسجيل");
            shareBtn.setContentDescription("مشاركة التسجيل: " + when);
            final String entryUri = e.uri;
            shareBtn.setOnClickListener(v -> ShareHelper.share(this, Uri.parse(entryUri), this::setStatus));
            listBox.addView(shareBtn);
        }
        }
    }

    /** Sweep query for the current lifecycle state, extracted for regression tests:
     *  index 0 is the selection, the rest are its arguments. While a session is capturing
     *  or finalizing, pending rows are excluded entirely; only an idle sweep adopts
     *  pending rows older than 600s. */
    static String[] sweepSelection(boolean active, long nowMs) {
        if (active) {
            return new String[]{"relative_path LIKE ? AND is_pending = 0", "Movies/Screen Recorder%"};
        }
        return new String[]{
                "relative_path LIKE ? AND (is_pending = 0 OR (is_pending = 1 AND date_added < ?))",
                "Movies/Screen Recorder%", String.valueOf(nowMs / 1000 - 600)};
    }

    /** Actual on-disk size via the content descriptor; -1 when it cannot be determined. */
    private long statSize(android.net.Uri u) {
        try {
            android.os.ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(u, "r");
            if (pfd == null) return -1;
            long size = pfd.getStatSize();
            pfd.close();
            return size;
        } catch (Exception e) {
            return -1;
        }
    }

    /** TalkBack-friendly recording START time in the user's confirmed completed phrasing:
     *  "تم تسجيل هذا الفيديو بتاريخ الأربعاء ٢٥ نوفمبر، الساعة ٤:٠٥ مساءً". Weekday and date
     *  are computed from the timestamp, never literal. */
    static String formatWhen(long ms) {
        if (ms <= 0) return "تسجيل";
        java.util.Locale ar = new java.util.Locale("ar");
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(ms);
        String day = new java.text.SimpleDateFormat("EEEE d MMMM", ar).format(c.getTime());
        int h24 = c.get(java.util.Calendar.HOUR_OF_DAY);
        int h12 = h24 % 12 == 0 ? 12 : h24 % 12;
        String period = h24 < 12 ? "صباحًا" : "مساءً";
        String time = String.format(ar, "%d:%02d", h12, c.get(java.util.Calendar.MINUTE));
        return "تم تسجيل هذا الفيديو بتاريخ " + day + "، الساعة " + time + " " + period;
    }

    /**
     * Adopts into the list every finished recording in the app's MediaStore folder that the
     * store lost track of (e.g. a save interrupted before registration). Only rows still
     * present in MediaStore are adopted, so recordings the user deleted never come back.
     */
    private void adoptMissingRecordings() {
        try {
            java.util.Set<String> known = new java.util.HashSet<>();
            for (RecordingStore.Entry e : RecordingStore.all(this)) known.add(e.uri);
            android.net.Uri collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            String[] proj = {"_id", "duration", "date_added", "is_pending"};
            // rows still marked pending long after their session started were abandoned
            // by a crashed/failed save: adopt them too and clear the flag so Gallery shows them.
            // While a session is capturing OR finalizing, only already-published rows are
            // scanned; the pending branch is skipped entirely so a row still being written
            // is never touched. Only when idle are pending rows older than 600s adopted.
            boolean active = RecorderService.sessionActive;
            String[] q = sweepSelection(active, System.currentTimeMillis());
            String sel = q[0];
            String[] selArgs = java.util.Arrays.copyOfRange(q, 1, q.length);
            // documented include-pending variants: QUERY_ARG_MATCH_PENDING (API 30+) or
            // MediaStore.setIncludePending (API 29). Default own-row visibility of pending
            // items is NOT relied on. Actual visibility on the device remains unverified.
            android.database.Cursor cur;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.os.Bundle args = new android.os.Bundle();
                args.putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, sel);
                args.putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selArgs);
                args.putString(android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "date_added DESC");
                args.putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE);
                cur = getContentResolver().query(collection, proj, args, null);
            } else {
                cur = getContentResolver().query(MediaStore.setIncludePending(collection), proj,
                        sel, selArgs, "date_added DESC");
            }
            if (cur == null) return;
            while (cur.moveToNext()) {
                long id = cur.getLong(0);
                boolean wasPending = cur.getInt(3) == 1;
                android.net.Uri u = android.content.ContentUris.withAppendedId(collection, id);
                long actualSize = -1;
                if (wasPending) {
                    // actual descriptor size, not the _size column: MediaStore metadata for
                    // a pending row may lag the bytes on disk. Skip only a CONFIRMED empty
                    // file (no content to recover, never presented as playable, not deleted);
                    // an undeterminable size is adopted with an uncertainty status instead.
                    actualSize = statSize(u);
                    if (actualSize == 0) continue;
                    try {
                        android.content.ContentValues cv = new android.content.ContentValues();
                        cv.put("is_pending", 0);
                        getContentResolver().update(u, cv, null, null);
                    } catch (Exception ignored) { }
                }
                if (known.contains(u.toString())) continue;
                RecordingStore.Entry e = new RecordingStore.Entry();
                e.uri = u.toString();
                e.name = "تسجيل شاشة";
                e.durationMs = cur.isNull(1) ? 0 : cur.getLong(1);
                e.createdMs = cur.isNull(2) ? 0 : cur.getLong(2) * 1000L;
                if (wasPending) e.status = actualSize < 0
                        ? "مُسترجع من حفظ غير مكتمل، حجمه غير مؤكد وقد يكون ناقصًا"
                        : "مُسترجع من حفظ غير مكتمل، قد يكون ناقصًا";
                RecordingStore.add(this, e);
            }
            cur.close();
        } catch (Exception ignored) { }
    }

    private void setStatus(String msg) {
        status.setText(msg);
        Ui.announce(status, msg);
    }

    /** Test hook: which view carried the last routine announcement. It must be a visible one:
     *  a GONE view's announcement is not reliably spoken by TalkBack. */
    View lastRoutineAnnounceView;

    private void announceRoutine(String message) {
        lastRoutineAnnounceView = root;   // the always-visible content root, never the hidden status view
        Ui.announce(root, message);
    }

    @Override
    public void onState(String state, String message) {
        runOnUiThread(() -> {
            refreshRecordToggle();
            refreshShareLast();
            if (RecorderService.MSG_STARTED.equals(message) || RecorderService.MSG_RESUMED.equals(message)) {
                // spoken once, not kept as text; results, errors and warnings still show
                status.setVisibility(View.GONE);
                announceRoutine(message);
            } else {
                status.setVisibility(View.VISIBLE);
                setStatus(message);
            }
            // the result is registered before this state is delivered: show the saved recording
            // now, not only after the next resume (the screen can stay in front while the
            // floating stop button ends the session)
            if (RecorderService.STATE_STOPPED.equals(state) || RecorderService.STATE_ERROR.equals(state)) refreshListAfterStop();
        });
    }
}
