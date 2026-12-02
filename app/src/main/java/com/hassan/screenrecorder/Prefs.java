package com.hassan.screenrecorder;

import android.content.Context;

public final class Prefs {
    public static boolean micBoost(Context c){return c.getSharedPreferences("settings",0).getBoolean("mic_boost",false);}
    public static void setMicBoost(Context c,boolean on){c.getSharedPreferences("settings",0).edit().putBoolean("mic_boost",on).apply();}

    /** Save instantly when the phone is very hot or storage is nearly full. On by default. */
    public static boolean emergencySave(Context c){return c.getSharedPreferences("settings",0).getBoolean("emergency_save",true);}
    public static void setEmergencySave(Context c,boolean on){c.getSharedPreferences("settings",0).edit().putBoolean("emergency_save",on).apply();}

    public static int frameRate(Context c) {
        int f=c.getSharedPreferences("settings",0).getInt("fps",30);
        return f==0||f==15||f==24||f==30||f==60 ? f:30;
    }
    public static void setFrameRate(Context c,int f){c.getSharedPreferences("settings",0).edit().putInt("fps",f).apply();}
    public static boolean tones(Context c){return c.getSharedPreferences("settings",0).getBoolean("tones",true);}
    public static void setTones(Context c,boolean on){c.getSharedPreferences("settings",0).edit().putBoolean("tones",on).apply();}
    public static boolean floatingControls(Context ctx) {
        return ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getBoolean("floating_controls", true);
    }

    public static void setFloatingControls(Context ctx, boolean on) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putBoolean("floating_controls", on).apply();
    }

    /** Short vibration cues (start, pause, resume, saved, problem). On by default; Settings switches it off. */
    public static boolean haptics(Context ctx) {
        return ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("haptics", true);
    }

    public static void setHaptics(Context ctx, boolean on) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("haptics", on).apply();
    }

    /** Audio source chosen once on first use (changed only in Settings); -1 = not chosen yet. */
    public static int audioSource(Context ctx) {
        int source = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("audio_source", RecorderService.MODE_MIC);
        return source == 1 || source == 2 || source == 3 ? source : RecorderService.MODE_MIC;
    }

    public static void setAudioSource(Context ctx, int mode) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt("audio_source", mode).apply();
    }

    /** Microphone source: 0 = MIC (default), 1 = VOICE_RECOGNITION, 2 = CAMCORDER, 3 = UNPROCESSED. */
    public static int micSource(Context ctx) {
        int v = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("mic_source", 0);
        return v < 0 || v > 3 ? 0 : v;
    }

    public static void setMicSource(Context ctx, int v) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt("mic_source", v < 0 || v > 3 ? 0 : v).apply();
    }

    /** Audio bitrate in kbps: 96 or 128 (default 128). */
    public static int audioKbps(Context ctx) {
        return ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("audio_kbps", 128) == 96 ? 96 : 128;
    }

    public static void setAudioKbps(Context ctx, int kbps) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt("audio_kbps", kbps == 96 ? 96 : 128).apply();
    }

    public static final int VOL_MIN = 50, VOL_MAX = 200, VOL_STEP = 25, VOL_DEFAULT = 100;

    /** Level of the system (internal) audio in percent; 100 = unchanged. */
    public static int internalVolume(Context ctx) {
        return clampVolume(ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("vol_internal", VOL_DEFAULT));
    }

    public static int micVolume(Context ctx) {
        return clampVolume(ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("vol_mic", VOL_DEFAULT));
    }

    public static void setInternalVolume(Context ctx, int pct) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt("vol_internal", clampVolume(pct)).apply();
    }

    public static void setMicVolume(Context ctx, int pct) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt("vol_mic", clampVolume(pct)).apply();
    }

    /** Snaps to the step grid inside [VOL_MIN, VOL_MAX]; a bad stored value falls back to 100. */
    public static int clampVolume(int pct) {
        if (pct < VOL_MIN || pct > VOL_MAX) return VOL_DEFAULT;
        return Math.round(pct / (float) VOL_STEP) * VOL_STEP;
    }

    /** Video quality: 0 = normal (480 wide, 3 Mbps), 1 = high (720 wide, 6 Mbps, the previous fixed value), 2 = highest (720 wide, 10 Mbps), 3 = 1080 (12 Mbps, only if the device and screen allow it, else 720 at 10 Mbps). */
    public static int videoQuality(Context ctx) {
        int q = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("video_quality", 1);
        return q < 0 || q > 3 ? 1 : q;
    }

    public static void setVideoQuality(Context ctx, int q) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt("video_quality", q < 0 || q > 3 ? 1 : q).apply();
    }

    public static int videoWidth(int quality) { return quality == 0 ? 480 : quality == 3 ? 1080 : 720; }

    public static int videoBitrate(int quality) {
        return quality == 0 ? 3_000_000 : quality == 2 ? 10_000_000 : quality == 3 ? 12_000_000 : 6_000_000;
    }

    /** Folder the user chose with the system chooser for copies (e.g. an SD card), or null. */
    public static String exportTree(Context ctx) {
        return ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("export_tree", null);
    }

    public static void setExportTree(Context ctx, String uri) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("export_tree", uri).apply();
    }

    /** End and save the recording when the screen turns off. Off by default. */
    public static boolean stopOnScreenOff(Context ctx) {
        return ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("stop_on_screen_off", false);
    }

    public static void setStopOnScreenOff(Context ctx, boolean on) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("stop_on_screen_off", on).apply();
    }

    /** Shake the phone hard three times to stop and save. Off by default. */
    public static boolean shakeStop(Context ctx) {
        return ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("shake_stop", false);
    }

    public static void setShakeStop(Context ctx, boolean on) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("shake_stop", on).apply();
    }

    /** Spoken countdown before capture starts: 0 = off (the previous behavior), else seconds. */
    public static final int[] COUNTDOWN_CHOICES = {0, 3, 5, 10};

    public static int countdownSeconds(Context ctx) {
        int v = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("countdown", 0);
        for (int c : COUNTDOWN_CHOICES) if (c == v) return v;
        return 0;
    }

    public static void setCountdownSeconds(Context ctx, int v) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt("countdown", v).apply();
    }

    /** Next value in the cycle off, 3, 5, 10, off. */
    public static int nextCountdown(int cur) {
        for (int i = 0; i < COUNTDOWN_CHOICES.length; i++) {
            if (COUNTDOWN_CHOICES[i] == cur) return COUNTDOWN_CHOICES[(i + 1) % COUNTDOWN_CHOICES.length];
        }
        return 0;
    }

    /** Allow silence removal and noise removal to run at the same time (default off: they queue). */
    public static boolean parallelProcessing(Context ctx) {
        return ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("parallel_processing", false);
    }

    public static void setParallelProcessing(Context ctx, boolean on) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("parallel_processing", on).apply();
    }

    /** Live-denoise choice (one persisted value for every start path: main screen and floating bar). */
    public static boolean denoise(Context ctx) {
        return ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("denoise", false);
    }

    public static void setDenoise(Context ctx, boolean denoise) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("denoise", denoise).apply();
    }
}
