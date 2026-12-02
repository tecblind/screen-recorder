package com.hassan.screenrecorder;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaMetadataRetriever;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Foreground service holding the MediaProjection session, video encoder,
 * audio pipeline, and muxer. Pause drops captured video frames up to the
 * next keyframe and stops audio capture; the paused time never enters the file.
 */
public final class RecorderService extends Service {
    public static final String ACTION_START = "com.hassan.screenrecorder.START";
    public static final String ACTION_PAUSE = "com.hassan.screenrecorder.PAUSE";
    public static final String ACTION_RESUME = "com.hassan.screenrecorder.RESUME";
    public static final String ACTION_STOP = "com.hassan.screenrecorder.STOP";

    public static final int MODE_INTERNAL = 1;
    public static final int MODE_MIC = 2;

    public interface Listener {
        void onState(String state, String message);
    }
    public static volatile Listener listener;

    public static final String STATE_RECORDING = "recording";
    public static final String STATE_PAUSED = "paused";
    public static final String STATE_STOPPED = "stopped";
    public static final String STATE_SAVING = "saving";
    public static final String STATE_ERROR = "error";

    private MediaProjection projection;
    private MediaProjection.Callback projectionCallback;
    private VirtualDisplay virtualDisplay;
    private VideoEncoder video;
    private AudioPipeline audio;
    private MediaMuxer muxer;
    private ParcelFileDescriptor outputFd;
    private Uri outputUri;
    private int videoTrack = -1, audioTrack = -1;
    private boolean muxerStarted;
    private final Object muxerLock = new Object();
    private PauseShifter shifter = new PauseShifter();
    private long resumeFloorUs = -1;      // drop video frames older than this after a resume
    private boolean awaitingResumeIdr;
    private long lastVideoPtsUs = -1;
    private boolean running;
    private boolean soundCheck;
    private Runnable testStop;
    /** True while a capture session is live; guards the list sweep from touching pending rows. */
    public static volatile boolean sessionActive;
    private long sessionBaseUs = -1;
    private FloatingControls controls;
    private android.os.HandlerThread worker;
    private android.os.Handler workerHandler;
    private android.os.Handler mainHandler;

    @Override public void onCreate() {
        super.onCreate();
        worker = new android.os.HandlerThread("rec-worker");
        worker.start();
        workerHandler = new android.os.Handler(worker.getLooper());
        mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    }

    private android.hardware.SensorEventListener shakeListener;

    private void startShakeWatch() {
        stopShakeWatch();
        if (!Prefs.shakeStop(this)) return;
        try {
            final android.hardware.SensorManager sm = (android.hardware.SensorManager) getSystemService(Context.SENSOR_SERVICE);
            android.hardware.Sensor acc = sm == null ? null : sm.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER);
            if (acc == null) return;
            final ShakeDetector det = new ShakeDetector();
            shakeListener = new android.hardware.SensorEventListener() {
                @Override public void onSensorChanged(android.hardware.SensorEvent e) {
                    float x = e.values[0], y = e.values[1], z = e.values[2];
                    float m = (float) Math.sqrt(x * x + y * y + z * z);
                    if (det.feed(m, android.os.SystemClock.elapsedRealtime())) {
                        stopShakeWatch();
                        workerHandler.post(() -> { if (running) stopRecording(); });
                    }
                }
                @Override public void onAccuracyChanged(android.hardware.Sensor s, int a) { }
            };
            sm.registerListener(shakeListener, acc, android.hardware.SensorManager.SENSOR_DELAY_GAME, mainHandler);
        } catch (Throwable ignored) { shakeListener = null; }   // a missing sensor must never break a recording
    }

    // ---- emergency save (heat / low storage) ----
    private volatile String emergencyReason;
    private Object thermalListener;     // PowerManager.OnThermalStatusChangedListener, kept as Object for API 29 safety
    private volatile int thermalStatus;
    private Runnable storagePoll;

    private void startEmergencyWatch() {
        stopEmergencyWatch();
        emergencyReason = null;
        thermalStatus = 0;
        if (!Prefs.emergencySave(this)) return;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
                android.os.PowerManager.OnThermalStatusChangedListener l = st -> { thermalStatus = st; workerHandler.post(this::checkEmergency); };
                pm.addThermalStatusListener(command -> workerHandler.post(command), l);
                thermalListener = l;
                thermalStatus = pm.getCurrentThermalStatus();
            }
        } catch (Throwable ignored) { thermalListener = null; }
        storagePoll = new Runnable() {
            @Override public void run() {
                if (!running) return;
                checkEmergency();
                if (running) workerHandler.postDelayed(this, 5000);
            }
        };
        workerHandler.postDelayed(storagePoll, 5000);
    }

    private void stopEmergencyWatch() {
        Runnable r = storagePoll; storagePoll = null;
        if (r != null && workerHandler != null) workerHandler.removeCallbacks(r);
        Object l = thermalListener; thermalListener = null;
        if (l != null && Build.VERSION.SDK_INT >= 29) {
            try { ((android.os.PowerManager) getSystemService(Context.POWER_SERVICE))
                    .removeThermalStatusListener((android.os.PowerManager.OnThermalStatusChangedListener) l); } catch (Throwable ignored) { }
        }
    }

    private long freeBytes() {
        try { return new android.os.StatFs(android.os.Environment.getExternalStorageDirectory().getPath()).getAvailableBytes(); }
        catch (Throwable t) { return -1; }
    }

    /** Runs on the worker. The save itself is the ordinary guarded stop, so the file is finalized the usual way. */
    private void checkEmergency() {
        if (!running || emergencyReason != null) return;
        String why = EmergencyPolicy.reason(thermalStatus, freeBytes());
        if (why == null) return;
        emergencyReason = why;
        announceCount(why);
        stopRecording();
    }

    private android.content.BroadcastReceiver screenOffReceiver;

    /** Optional: the same guarded stop as shake/notification when the screen turns off. Serialized on the worker, so it
     *  cannot double-finalize with the OS projection callback. It does not bypass the OS: the OS may stop first. */
    private void startScreenOffWatch() {
        stopScreenOffWatch();
        if (!Prefs.stopOnScreenOff(this)) return;
        try {
            screenOffReceiver = new android.content.BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    stopScreenOffWatch();
                    workerHandler.post(() -> { if (running) stopRecording(); });
                }
            };
            android.content.IntentFilter f = new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF);
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(screenOffReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(screenOffReceiver, f);
        } catch (Throwable ignored) { screenOffReceiver = null; }
    }

    private void stopScreenOffWatch() {
        android.content.BroadcastReceiver r = screenOffReceiver;
        screenOffReceiver = null;
        if (r == null) return;
        try { unregisterReceiver(r); } catch (Throwable ignored) { }
    }

    private void stopShakeWatch() {
        android.hardware.SensorEventListener l = shakeListener;
        shakeListener = null;
        if (l == null) return;
        try { ((android.hardware.SensorManager) getSystemService(Context.SENSOR_SERVICE)).unregisterListener(l); } catch (Throwable ignored) { }
    }

    @Override public void onTaskRemoved(Intent intent) { RecorderApp.close(this); super.onTaskRemoved(intent); }

    @Override public void onDestroy() {
        stopShakeWatch();
        stopScreenOffWatch();
        stopEmergencyWatch();
        if (worker != null) worker.quitSafely();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) return START_NOT_STICKY;
        final String action = intent.getAction();
        if (ACTION_STOP.equals(action) && counting) cancelCountdown = true;   // worker is busy counting: cancel it directly
        workerHandler.post(() -> {
            switch (action) {
                case ACTION_START:
                    soundCheck=intent.getBooleanExtra("sound_check",false);
                    startRecording(intent);
                    break;
                case ACTION_PAUSE:
                    pauseRecording();
                    break;
                case ACTION_RESUME:
                    resumeRecording();
                    break;
                case ACTION_STOP:
                    stopRecording();
                    break;
            }
        });
        return START_NOT_STICKY;
    }

    static final String MSG_ALREADY_RECORDING = "يوجد تسجيل قيد التشغيل بالفعل. أوقفه أولًا ثم ابدأ تسجيلًا جديدًا";
    /** Routine "it began / it resumed" messages: spoken once, never kept as permanent text on the main screen. */
    static final String MSG_STARTED = "بدأ تسجيل الشاشة", MSG_RESUMED = "استؤنف التسجيل";
    static final String MSG_START_FAILED_PREFIX = "لم يبدأ التسجيل: ";

    /** True while the pre-recording countdown runs on the worker thread. */
    static volatile boolean counting;
    private volatile boolean cancelCountdown;

    private boolean unprocessedSupported() {
        try {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
            return am != null && "true".equals(am.getProperty(android.media.AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED));
        } catch (Throwable t) { return false; }
    }

    void announceCount(String text) {
        mainHandler.post(() -> {
            try {
                android.view.accessibility.AccessibilityManager am = (android.view.accessibility.AccessibilityManager)
                        getSystemService(Context.ACCESSIBILITY_SERVICE);
                if (am == null || !am.isEnabled()) return;
                android.view.accessibility.AccessibilityEvent ev =
                        android.view.accessibility.AccessibilityEvent.obtain(android.view.accessibility.AccessibilityEvent.TYPE_ANNOUNCEMENT);
                ev.setPackageName(getPackageName());
                ev.setClassName(RecorderService.class.getName());
                ev.getText().add(text);
                am.sendAccessibilityEvent(ev);
            } catch (Throwable ignored) { }   // a missing announcement must never break a recording
        });
    }

    /** Counts down aloud (when accessibility is on) and visually via the message; returns false when cancelled. */
    boolean runCountdown(int seconds) {
        cancelCountdown = false;
        counting = true;
        sessionActive = true;   // a session is in progress: blocks a second start and keeps list sweeps away
        notify(STATE_RECORDING, "يبدأ التسجيل بعد " + seconds + " ثوانٍ");
        announceCount("يبدأ التسجيل بعد " + seconds + " ثوانٍ");
        try {
            for (int i = seconds; i > 0; i--) {
                announceCount(String.valueOf(i));
                for (int k = 0; k < 10; k++) {
                    if (cancelCountdown) return false;
                    try { Thread.sleep(100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
                }
            }
            return !cancelCountdown;
        } finally {
            counting = false;
        }
    }

    private void abortBeforeStart() {
        unregisterCallbackQuietly();
        try { if (projection != null) projection.stop(); } catch (Exception ignored) { }
        projection = null;
        sessionFinalized = true;
        sessionActive = false;
        notify(STATE_STOPPED, "أُلغي التسجيل قبل البدء");
        IdleBarService.showIfAllowed(this);
        stopForeground(true);
        mainHandler.post(this::stopSelf);
    }

    void startRecording(Intent intent) {
        if (running) {
            // never ignore a start silently: say so on screen/speech and in a notification
            notify(STATE_RECORDING, MSG_ALREADY_RECORDING);
            postResultNotification(MSG_ALREADY_RECORDING);
            return;
        }
        IdleBarService.hide(this);   // a new session replaces the post-recording bar
        sessionSeq++;
        final long mySession = sessionSeq;
        sessionError = null;
        // Reset all per-session state so a second recording in the same process starts clean.
        shifter = new PauseShifter();
        resumeFloorUs = -1;
        awaitingResumeIdr = false;
        lastVideoPtsUs = -1;
        videoTrack = -1;
        audioTrack = -1;
        muxerStarted = false;
        muxer = null;
        muxerFinalizeFailed = false;
        sessionFinalized = false;
        // audio buffered before the muxer started belongs to the previous session;
        // never let it flush into a new recording's file
        pendingAudio.clear();
        pendingAudioDrops = 0;
        outputFd = null;
        outputUri = null;
        int resultCode = intent.getIntExtra("resultCode", 0);
        Intent data = intent.getParcelableExtra("data");
        int mode = intent.getIntExtra("mode", -1);
        if (mode != MODE_INTERNAL && mode != MODE_MIC && mode != (MODE_INTERNAL | MODE_MIC)) {
            fail("مصدر الصوت غير محدد");   // never default silently, and never let -1 mean both
            return;
        }
        boolean denoise = intent.getBooleanExtra("denoise", false);
        if (data == null) {
            fail("لم تصل موافقة تسجيل الشاشة");
            return;
        }
        startForegroundWithNotification();
        MediaProjectionManager mgr = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        projection = mgr.getMediaProjection(resultCode, data);
        projectionCallback = new MediaProjection.Callback() {
            @Override public void onStop() {
                workerHandler.post(() -> stopRecording());
            }
        };
        projection.registerCallback(projectionCallback, null);
        int countdown = Prefs.countdownSeconds(this);
        if (countdown > 0 && !runCountdown(countdown)) {
            abortBeforeStart();
            return;
        }
        try {
            openOutput();
        } catch (IOException e) {
            fail("تعذر إنشاء ملف التسجيل");
            return;
        }
        try {
            muxer = new MediaMuxer(outputFd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        } catch (IOException e) {
            fail("تعذر تجهيز حافظة الفيديو");
            return;
        }
        DisplayMetrics dm = getResources().getDisplayMetrics();
        VideoPlan plan = VideoPlan.resolve(Prefs.videoQuality(this), dm.widthPixels, dm.heightPixels, VideoPlan.deviceCaps());
        int width = plan.width;
        int height = plan.height;
        try {
            video = new VideoEncoder(width, height, plan.bitrate, Prefs.frameRate(this), new VideoEncoder.Callback() {
                @Override public void onFormat(MediaFormat format) {
                    synchronized (muxerLock) {
                        videoTrack = muxer.addTrack(format);
                        maybeStartMuxer();
                    }
                }
                @Override public void onPacket(ByteBuffer data, MediaCodec.BufferInfo info) {
                    writeVideo(data, info);
                }
                @Override public void onError(String message) { workerHandler.post(() -> { if (mySession == sessionSeq) fail(message); }); }
            });
        } catch (IOException e) {
            fail("تعذر تشغيل مشفر الفيديو");
            return;
        }
        sessionBaseUs = nowUs();
        sessionStartMs = System.currentTimeMillis();
        AudioPipeline.SourcePlan srcPlan = AudioPipeline.planSource(Prefs.micSource(this), unprocessedSupported());
        audio = new AudioPipeline((mode & MODE_INTERNAL) != 0, (mode & MODE_MIC) != 0, denoise,
                0, // zero-based origin; video timestamps are shifted by sessionBaseUs to match
                new AudioPipeline.Callback() {
                    @Override public void onFormat(MediaFormat format) {
                        synchronized (muxerLock) {
                            audioTrack = muxer.addTrack(format);
                            maybeStartMuxer();
                        }
                    }
                    @Override public void onPacket(ByteBuffer data, MediaCodec.BufferInfo info) {
                        synchronized (muxerLock) {
                            if (muxerStarted && audioTrack >= 0) {
                                muxer.writeSampleData(audioTrack, data, info);
                            } else if (!muxerStarted) {
                                // audio before the muxer starts (video format not seen yet):
                                // buffer it instead of clipping the start of speech
                                if (pendingAudio.size() < 500) {
                                    byte[] copy = new byte[data.remaining()];
                                    data.get(copy);
                                    pendingAudio.add(new PendingAudio(copy, info.presentationTimeUs, info.flags));
                                } else {
                                    pendingAudioDrops++;   // counted, surfaced in diagnostics
                                }
                            }
                        }
                    }
                    @Override public void onError(String message) { workerHandler.post(() -> { if (mySession == sessionSeq) fail(message); }); }
                });
        audio.setShiftSupplier(() -> shifter.currentShift());
        audio.setGains(Prefs.internalVolume(this), Prefs.micVolume(this));
        audio.setMicBoost(Prefs.micBoost(this));
        audio.configure(srcPlan.choice, Prefs.audioKbps(this), srcPlan.note);
        try {
            audio.start(projection, sessionBaseUs);
        } catch (IOException e) {
            fail(e.getMessage());
            return;
        }
        if (audio.sourceNote != null && (mode & MODE_MIC) != 0) {
            notify(STATE_ERROR, audio.sourceNote);
            announceCount(audio.sourceNote);
        }
        if ((mode & MODE_INTERNAL) != 0 && !audio.hasInternal()) {
            notify(STATE_ERROR, "تعذر التقاط صوت النظام؛ التسجيل يعمل بما هو متاح");
        }
        if ((mode & MODE_MIC) != 0 && !audio.hasMic()) {
            notify(STATE_ERROR, "تعذر فتح الميكروفون؛ التسجيل يعمل بما هو متاح");
        }
        video.start();
        try {
            virtualDisplay = projection.createVirtualDisplay("screenrecorder", width, height, dm.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, video.getInputSurface(), null, null);
        } catch (Exception e) {
            fail("تعذر بدء عرض الشاشة للتسجيل");
            return;
        }
        running = true;
        sessionActive = true;
        startShakeWatch();
        startScreenOffWatch();
        startEmergencyWatch();
        OpLog.add(this, OpLog.REC_BEGIN, true, "");
        if (Prefs.floatingControls(this)) {
            controls = new FloatingControls(this);
            final FloatingControls c0 = controls;
            mainHandler.post(c0::show);
        }
        notify(STATE_RECORDING, MSG_STARTED);
        Haptics.pulse(this, Haptics.START);
        RecordingTones.play(this,true);
        RecorderApp.sessionChanged(this);
        if(soundCheck){
            testStop=()->{if(running)stopRecording();};
            workerHandler.postDelayed(testStop,10_000);
        }
    }

    private void maybeStartMuxer() {
        if (muxerStarted || videoTrack < 0 || audioTrack < 0) return;
        muxer.start();
        muxerStarted = true;
        // flush any audio captured before the muxer was ready
        for (PendingAudio p : pendingAudio) {
            ByteBuffer b = ByteBuffer.wrap(p.data);
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            bi.set(0, p.data.length, p.ptsUs, p.flags);
            try { muxer.writeSampleData(audioTrack, b, bi); } catch (Exception ignored) { }
        }
        pendingAudio.clear();
    }

    private static final class PendingAudio {
        final byte[] data; final long ptsUs; final int flags;
        PendingAudio(byte[] data, long ptsUs, int flags) { this.data = data; this.ptsUs = ptsUs; this.flags = flags; }
    }
    private int pendingAudioDrops;
    private long sessionStartMs;
    private final java.util.List<PendingAudio> pendingAudio = new java.util.ArrayList<>();

    private void writeVideo(ByteBuffer data, MediaCodec.BufferInfo info) {
        long pts = info.presentationTimeUs - sessionBaseUs; // zero-based, shared with audio
        if (pts < 0) return; // a frame timestamped before the session base would corrupt the file
        if (shifter.inPause(pts)) return; // captured during pause: drop
        if (awaitingResumeIdr) {
            boolean idr = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
            if (!idr || pts < resumeFloorUs) return; // wait for the first post-resume keyframe
            awaitingResumeIdr = false;
        }
        long adjusted = shifter.adjust(pts);
        if (lastVideoPtsUs >= 0 && adjusted <= lastVideoPtsUs) adjusted = lastVideoPtsUs + 1;
        lastVideoPtsUs = adjusted;
        MediaCodec.BufferInfo copy = new MediaCodec.BufferInfo();
        copy.set(info.offset, info.size, adjusted, info.flags);
        synchronized (muxerLock) {
            if (muxerStarted && videoTrack >= 0) {
                muxer.writeSampleData(videoTrack, data, copy);
            }
        }
    }

    private void pauseRecording() {
        if (!running || shifter.isPaused()) return;
        shifter.beginPause(nowUs() - sessionBaseUs);
        audio.pause();
        if (controls != null) { final FloatingControls c = controls; mainHandler.post(() -> c.setPaused(true)); }
        refreshNotificationActions(true);
        notify(STATE_PAUSED, "التسجيل متوقف مؤقتًا");
        Haptics.pulse(this, Haptics.PAUSE);
    }

    private void resumeRecording() {
        if (!running || !shifter.isPaused()) return;
        resumeFloorUs = nowUs() - sessionBaseUs;
        awaitingResumeIdr = true;
        shifter.endPause(resumeFloorUs);
        video.requestSyncFrame();
        audio.resume(projection);
        if (controls != null) { final FloatingControls c = controls; mainHandler.post(() -> c.setPaused(false)); }
        refreshNotificationActions(false);
        notify(STATE_RECORDING, MSG_RESUMED);
        Haptics.pulse(this, Haptics.RESUME);
    }

    private static long nowUs() { return System.nanoTime() / 1000L; }
    private boolean muxerFinalizeFailed;
    private boolean sessionFinalized;
    private long sessionSeq;          // identity of the current session; late errors from a previous session are ignored
    private String sessionError;      // set by fail(); the finalize path then never reports success

    private void stopRecording() {
        if(testStop!=null){workerHandler.removeCallbacks(testStop);testStop=null;}
        // Idempotency guard: a finalized session must never be re-entered. Re-entry is
        // reachable from source (late fail() from an encoder/mixer/video error after a
        // successful stop, a duplicate ACTION_STOP, possibly the projection callback) and
        // the pre-live branch below would otherwise DELETE the just-published outputUri.
        if (sessionFinalized) return;
        if (!running) {
            // failure before the session went live: release whatever startRecording opened
            boolean anythingOpen = video != null || audio != null || muxer != null
                    || projection != null || outputFd != null;
            // a start that failed before capture went live must be heard/seen, not just logged
            OpLog.add(this, OpLog.REC_START_FAIL, false, "before_capture");
            postResultNotification(MSG_START_FAILED_PREFIX + (sessionError == null ? "حدث خطأ غير معروف" : sessionError));
            if (!anythingOpen) { IdleBarService.showIfAllowed(this); mainHandler.post(this::stopSelf); return; }
            try { if (virtualDisplay != null) { virtualDisplay.release(); virtualDisplay = null; } } catch (Exception ignored) { }
            try { if (video != null) { video.stop(); video = null; } } catch (Exception ignored) { }
            try { if (audio != null) { audio.stop(); audio = null; } } catch (Exception ignored) { }
            synchronized (muxerLock) {
                try { if (muxer != null) { if (muxerStarted) muxer.stop(); muxer.release(); muxer = null; } } catch (Exception ignored) { }
                muxerStarted = false;
            }
            try { if (projection != null) { unregisterCallbackQuietly(); projection.stop(); projection = null; } } catch (Exception ignored) { }
            try { if (outputFd != null) { outputFd.close(); outputFd = null; } } catch (Exception ignored) { }
            // deletion is only reachable for a session that failed BEFORE capture began
            // (running never became true), so this file holds no captured content
            if (outputUri != null && mayDeleteUnpublishedOutput(false, sessionFinalized)) {
                try { getContentResolver().delete(outputUri, null, null); } catch (Exception ignored) { }
                outputUri = null;
            }
            sessionFinalized = true;
            sessionActive = false;
            IdleBarService.showIfAllowed(this);   // a way to retry after a failed start
            stopForeground(true);
            mainHandler.post(this::stopSelf);
            return;
        }
        running = false;
        stopShakeWatch();
        stopScreenOffWatch();
        stopEmergencyWatch();
        notify(STATE_SAVING, "جارٍ حفظ التسجيل…"); // instant feedback; finalize continues in background
        if (controls != null) {
            final FloatingControls c = controls;
            controls = null;
            mainHandler.post(c::hide);
        }
        try { if (virtualDisplay != null) { virtualDisplay.release(); virtualDisplay = null; } } catch (Exception ignored) { }
        // audio first: the readers stop capturing here, so the file's audio cannot run
        // seconds past the last video frame; the video EOS tail is written after
        try { if (audio != null) audio.stop(); } catch (Exception ignored) { }
        try { if (video != null) { video.stop(); video = null; } } catch (Exception ignored) { }
        synchronized (muxerLock) {
            try { if (muxerStarted) muxer.stop(); } catch (Exception e) { muxerFinalizeFailed = true; }
            try { muxer.release(); } catch (Exception ignored) { }
            muxer = null;
            muxerStarted = false;
        }
        if (projection != null) {
            try { unregisterCallbackQuietly(); projection.stop(); } catch (Exception ignored) { }
            projection = null;
        }
        try { if (outputFd != null) { outputFd.close(); outputFd = null; } } catch (Exception ignored) { }
        String fileProblem = verifyOutput();
        // audio warnings are computed BEFORE publish so they persist into the list
        // entry's status, not only the transient result notification
        String audioProblem = null;
        if (audio != null && audio.hadReaderDeath()) audioProblem = "توقف أحد مصادر الصوت أثناء التسجيل";
        else if (audio != null && audio.teardownIncomplete()) audioProblem = "اكتمل الحفظ قبل تفريغ كل الصوت";
        else if (audio != null && audio.encoderDroppedSamples() > 0) audioProblem = "فُقد جزء من الصوت أثناء الترميز تحت ضغط الجهاز";
        else if (audio != null && audio.samplesCaptured() == 0) audioProblem = "حُفظ بدون أي صوت ملتقط";
        else if (audio != null && audio.capturedSilenceOnly()) audioProblem = "مصدر الصوت الملتقط كان صامتًا تمامًا";
        // NEVER delete the only copy of the user's recording, even when finalization
        // or verification failed: a damaged file may still play, and a recording the
        // user cannot find is a lost recording. Publish whatever exists and warn.
        String publishProblem = publishOutput(fileProblem, audioProblem);
        embedDiagnostics();
        saveCaptureReport();
        String finalMessage;
        String finalState;
        String endWhy = "";
        if (sessionError != null) {
            finalState = STATE_ERROR; endWhy = "session_error";
            finalMessage = sessionError + "، احتُفظ بالملف وقد يكون ناقصًا";
        } else if (publishProblem != null) {
            finalState = STATE_ERROR; endWhy = "publish_problem";
            finalMessage = publishProblem;
        } else if (muxerFinalizeFailed) {
            finalState = STATE_ERROR; endWhy = "muxer_finalize";
            finalMessage = "تحذير: حدث خطأ أثناء إنهاء ملف التسجيل، احتُفظ بالملف وقد يكون ناقصًا أو تالفًا";
        } else if (fileProblem != null) {
            finalState = STATE_ERROR; endWhy = "file_problem";
            finalMessage = fileProblem + "، احتُفظ بالملف في المعرض وقد يكون ناقصًا";
        } else if (audioProblem != null) {
            finalState = STATE_ERROR; endWhy = "audio_problem";
            finalMessage = "تحذير: " + audioProblem + "، الرجاء إعادة التسجيل";
        } else {
            finalState = STATE_STOPPED;
            finalMessage = "تم حفظ التسجيل";
            String facts = SaveSummary.text(reportDurationMs, savedSizeBytes());
            if (!facts.isEmpty()) finalMessage = finalMessage + ". " + facts;
            if (emergencyReason != null) finalMessage = finalMessage + ". " + emergencyReason;
        }
        OpLog.add(this, OpLog.REC_END, STATE_STOPPED.equals(finalState), endWhy);
        // Finalization is complete before any UI callback can observe this outcome.
        if(STATE_STOPPED.equals(finalState) && outputUri!=null){
            getSharedPreferences("settings",0).edit().putString("last_saved_uri",outputUri.toString()).apply();
            if(soundCheck){
                final String testUri=outputUri.toString();
                mainHandler.post(()->{
                    Intent play=new Intent(this,SoundCheckActivity.class).putExtra("uri",testUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try{startActivity(play);}catch(Exception ignored){}
                });
            }
        }
        sessionFinalized = true;
        finishSessionFlags();
        RecordingTones.play(this,false);
        RecorderApp.sessionChanged(this);
        notify(finalState, finalMessage);
        Haptics.pulse(this, STATE_STOPPED.equals(finalState) ? Haptics.SAVED : Haptics.PROBLEM);
        // durable result: stopping from the floating controls while in another app must
        // still deliver the outcome accessibly; the listener alone reaches only a resumed
        // MainActivity and the foreground notification is removed below
        postResultNotification(finalMessage);
        // only now is the session done: the pending row stays protected from the list
        // sweep through the whole finalize, however long it takes
        sessionFinalized = true;
        sessionActive = false;
        // start the bar while this service is still foreground: starting a plain service from a
        // background app can be refused on Android 8+, which would lose the bar silently
        IdleBarService.showIfAllowed(this);
        stopForeground(true);
        stopSelf();
    }

    static void finishSessionFlags() { sessionActive = false; }

    /** Pure decision extracted for regression tests: the pre-live branch may delete the
     *  output row only when the session never ran (nothing captured) AND was never
     *  finalized. Any other combination preserves the file. */
    static boolean mayDeleteUnpublishedOutput(boolean running, boolean sessionFinalized) {
        return !running && !sessionFinalized;
    }

    /** Pure decision extracted for regression tests: truthful list-entry status. */
    static String computeEntryStatus(boolean muxerFinalizeFailed, String sessionError,
                                     String fileProblem, String audioProblem, boolean pendingCleared) {
        if (muxerFinalizeFailed || sessionError != null || fileProblem != null) return "قد يكون ناقصًا أو تالفًا";
        if (audioProblem != null) return "مشكلة في الصوت: " + audioProblem;
        return pendingCleared ? null : "حُفظ لكن قد لا يظهر في المعرض";
    }

    private void unregisterCallbackQuietly() {
        if (projection == null || projectionCallback == null) return;
        try { projection.unregisterCallback(projectionCallback); } catch (Exception ignored) { }
        projectionCallback = null;
    }

    private volatile long reportDurationMs;

    /** Counters-only text for manual sharing; local, bounded, never auto-sent. Failure is silent
     *  on purpose: the report must never affect the saved recording. */
    private void saveCaptureReport() {
        if (outputUri == null || audio == null) return;
        try {
            RecordingReport.Snapshot snap = audio.reportSnapshot();
            snap.durationMs = reportDurationMs;
            snap.createdMs = sessionStartMs;
            snap.pendingDrops = pendingAudioDrops;
            try {
                android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
                snap.versionCode = (int) pi.getLongVersionCode();
                snap.versionName = pi.versionName == null ? "" : pi.versionName;
            } catch (Exception ignored) { }
            RecordingReport.save(getFilesDir(), outputUri.toString(), RecordingReport.build(snap));
        } catch (Throwable ignored) { }
    }

    private void embedDiagnostics() {
        if (outputUri == null || audio == null) return;
        try {
            String diag = audio.diagnosticSummary();
            if (pendingAudioDrops > 0) diag += " قبل-بدء-الحافظة-مسقط=" + pendingAudioDrops;
            ContentValues v = new ContentValues();
            v.put(MediaStore.Video.Media.DESCRIPTION, diag);
            getContentResolver().update(outputUri, v, null, null);
        } catch (Exception ignored) { }
    }

    /**
     * File-level sanity check after muxer close: the recording must have a video track,
     * an audio track, and a plausible duration. A failure here means a broken export,
     * which must surface as an error, not be published as a saved recording.
     */
    /** Size of the saved file in bytes, or -1 when it cannot be read. */
    private long savedSizeBytes() {
        if (outputUri == null) return -1;
        try (ParcelFileDescriptor f = getContentResolver().openFileDescriptor(outputUri, "r")) {
            return f == null ? -1 : f.getStatSize();
        } catch (Exception e) {
            return -1;
        }
    }

    private String verifyOutput() {
        if (outputUri == null) return "فشل التسجيل: لا يوجد ملف ناتج";
        try {
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            r.setDataSource(this, outputUri);
            String hasVideo = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO);
            String hasAudio = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO);
            String dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            r.release();
            if (!"yes".equals(hasVideo)) return "فشل التسجيل: الملف الناتج بلا صورة";
            if (!"yes".equals(hasAudio)) return "فشل التسجيل: الملف الناتج بلا مسار صوتي";
            long d = dur == null ? 0 : Long.parseLong(dur);
            if (d < 400) return "فشل التسجيل: الملف الناتج فارغ أو تالف";
            return null;
        } catch (Exception e) {
            return "فشل التسجيل: تعذر التحقق من الملف الناتج";
        }
    }

    private void openOutput() throws IOException {
        String name = "Screen Recorder-" + new SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.US).format(new Date());
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.DISPLAY_NAME, name + ".mp4");
        v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        v.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Screen Recorder");
        v.put(MediaStore.Video.Media.IS_PENDING, 1);
        outputUri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
        if (outputUri == null) throw new IOException("insert failed");
        outputFd = getContentResolver().openFileDescriptor(outputUri, "w");
        if (outputFd == null) throw new IOException("fd failed");
    }

    /** Publishes the captured file and writes/updates its list entry. Returns null on
     *  full success, else an Arabic problem description for the result notification. */
    private String publishOutput(String fileProblem, String audioProblem) {
        if (outputUri == null) return "فشل التسجيل: لا يوجد ملف ناتج";
        boolean pendingCleared = false;
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Video.Media.IS_PENDING, 0);
            pendingCleared = getContentResolver().update(outputUri, v, null, null) > 0;
        } catch (Exception ignored) { }
        long durationMs = 0;
        try {
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            r.setDataSource(this, outputUri);
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            r.release();
            durationMs = d == null ? 0 : Long.parseLong(d);
        } catch (Exception ignored) { }
        reportDurationMs = durationMs;
        // the list entry must ALWAYS be written, even if metadata extraction failed:
        // a recording the user cannot find is a lost recording. Its status is stored
        // truthfully, so a damaged or half-published file is never shown as fine.
        try {
            RecordingStore.Entry e = new RecordingStore.Entry();
            e.uri = outputUri.toString();
            e.name = "تسجيل شاشة";
            e.durationMs = durationMs;
            e.createdMs = sessionStartMs > 0 ? sessionStartMs : System.currentTimeMillis();
            e.status = computeEntryStatus(muxerFinalizeFailed, sessionError, fileProblem, audioProblem, pendingCleared);
            RecordingStore.add(this, e);
        } catch (Exception ignored) { }
        return pendingCleared ? null : "حُفظ الملف لكن تعذر إظهاره في المعرض، يظهر في قائمة التطبيق";
    }

    /** Notification button that sends the given command to this service (works from the shade, no app screen needed). */
    private Notification.Action actionFor(String title, String command, int requestCode) {
        Intent i = new Intent(this, RecorderService.class).setAction(command);
        PendingIntent pi = PendingIntent.getService(this, requestCode, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        int icon = ACTION_PAUSE.equals(command) ? android.R.drawable.ic_media_pause
                : ACTION_RESUME.equals(command) ? android.R.drawable.ic_media_play
                : android.R.drawable.ic_menu_close_clear_cancel;
        return new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon), title, pi).build();
    }

    /** Re-posts the ongoing notification so its first button matches the state (pause or resume). */
    private void refreshNotificationActions(boolean paused) {
        try {
            PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(this, "rec")
                    .setContentTitle("Screen Recorder")
                    .setContentText(paused ? "التسجيل متوقف مؤقتًا" : "زرا الإيقاف والإيقاف المؤقت على الشاشة")
                    .setSmallIcon(android.R.drawable.presence_video_online)
                    .setContentIntent(open)
                    .setOngoing(true)
                    .addAction(paused ? actionFor("استئناف", ACTION_RESUME, 13) : actionFor("إيقاف مؤقت", ACTION_PAUSE, 11))
                    .addAction(actionFor("إيقاف وحفظ", ACTION_STOP, 12))
                    .build();
            getSystemService(NotificationManager.class).notify(1, n);
        } catch (Throwable ignored) { }
    }

    private void startForegroundWithNotification() {
        String channelId = "rec";
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(channelId, "تسجيل الشاشة",
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, channelId)
                .setContentTitle("Screen Recorder")
                .setContentText("زرا الإيقاف والإيقاف المؤقت على الشاشة")
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(actionFor("إيقاف مؤقت", ACTION_PAUSE, 11))
                .addAction(actionFor("إيقاف وحفظ", ACTION_STOP, 12))
                .build();
        // The microphone FGS type constant exists from API 30 (Android 11); on API 29
        // pass only mediaProjection. Defensive: unknown-bit handling on 29 is unverified,
        // and the mic type serves no purpose before 30. Manifest declarations unchanged
        // (both types still declared; API 34 requirements unaffected).
        int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
        if (Build.VERSION.SDK_INT >= 30) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, type);
        else startForeground(1, n);
    }

    private void fail(String message) {
        // a late error after a finalized session must not overwrite its result
        if (sessionFinalized) return;
        sessionError = message;
        notify(STATE_ERROR, message);
        stopRecording();
    }

    /** Result notification that survives the foreground notification's removal, with an
     *  open action back to the list, so the save/damaged/error outcome is never lost. */
    private void postResultNotification(String message) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("results", "نتائج التسجيل",
                    NotificationManager.IMPORTANCE_DEFAULT));
            Intent destination=soundCheck && outputUri!=null ? new Intent(this,SoundCheckActivity.class).putExtra("uri",outputUri.toString()) : new Intent(this,MainActivity.class);
            PendingIntent open = PendingIntent.getActivity(this, 1, destination,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification.Builder builder = new Notification.Builder(this, "results")
                    .setContentTitle("Screen Recorder")
                    .setContentText(message)
                    .setSmallIcon(android.R.drawable.presence_video_online)
                    .setContentIntent(open)
                    .setAutoCancel(true);
            if(outputUri!=null && !sessionActive && message.startsWith("تم حفظ التسجيل")){
                Intent share=new Intent(this,MainActivity.class).putExtra("share_saved_uri",outputUri.toString());
                PendingIntent sharePi=PendingIntent.getActivity(this,4506,share,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
                builder.addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_share,"مشاركة",sharePi).build());
            }
            nm.notify(2, builder.build());
        } catch (Exception ignored) { }
    }

    private void notify(String state, String message) {
        mainHandler.post(() -> deliver(state, message));
    }

    static void deliver(String state, String message) {
        {
            Listener l = listener;   // read at delivery time, not at post time
            if (l != null) { l.onState(state, message); return; }
            // nobody on screen (e.g. stopped from another screen with notifications denied): keep the
            // final outcome so the next visible screen shows it. Never lose a saved/error result.
            if (STATE_STOPPED.equals(state) || STATE_ERROR.equals(state)) pendingOutcome = message;
        }
    }

    /** Last final outcome that reached no listener; consumed once by the next screen that resumes. */
    private static volatile String pendingOutcome;

    static String takePendingOutcome() {
        String m = pendingOutcome;
        pendingOutcome = null;
        return m;
    }
}
