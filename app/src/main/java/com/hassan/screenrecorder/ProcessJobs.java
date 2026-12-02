package com.hassan.screenrecorder;

import android.content.Context;
import android.net.Uri;
import java.util.ArrayDeque;

/** Silence removal and noise removal jobs: runs one at a time and queues the rest, or runs them together
 *  when the user turned that on in Settings. The queue lives while the app process lives. */
final class ProcessJobs {
    private ProcessJobs() { }

    static final String QUEUED_TEXT = "تم وضع العمليات المطلوبة في قائمة الانتظار";
    static final String RECORDING_TEXT = "يوجد تسجيل قيد التشغيل. أوقفه أولًا.";

    static final class Job {
        final String mode, uri;
        Job(String mode, String uri) { this.mode = mode; this.uri = uri; }
    }

    private static final ArrayDeque<Job> queue = new ArrayDeque<>();
    /** The newest processed copy, so the screen can offer to listen to it. */
    static volatile String lastOutputUri;

    /** The saved name of a copy made by silence or noise removal (set when it was published). */
    static boolean isProcessed(RecordingStore.Entry e) {
        return e != null && e.name != null && (e.name.contains("بعد إزالة الصمت") || e.name.contains("بعد تقليل الضوضاء"));
    }

    enum Outcome { STARTED, QUEUED, RECORDING }

    static synchronized Outcome request(Context app, String mode, String uri) {
        if (RecorderService.sessionActive) return Outcome.RECORDING;
        if (startNow(app, mode, uri)) return Outcome.STARTED;
        queue.add(new Job(mode, uri));
        return Outcome.QUEUED;
    }

    static synchronized int queued() { return queue.size(); }

    static synchronized void clearQueue() { queue.clear(); }

    private static boolean startNow(Context app, String mode, String uri) {
        if (!OpState.begin("process", uri, mode, Prefs.parallelProcessing(app))) return false;
        launch(app, mode, uri);
        return true;
    }

    /** Starts queued jobs while the gate allows (one when serial, all when parallel). */
    static synchronized void next(Context app) {
        while (!queue.isEmpty()) {
            if (RecorderService.sessionActive) {
                queue.clear();
                ResultNotice.post(app, "أُلغيت العمليات في قائمة الانتظار لأن تسجيلًا بدأ");
                return;
            }
            Job j = queue.peek();
            if (!startNow(app, j.mode, j.uri)) return;
            queue.poll();
        }
    }

    private static void launch(Context app, String mode, String uriString) {
        final boolean full = mode.equals("full");
        final boolean dn = mode.equals("denoise");
        OpState.post(full ? "بدأ التنظيف الكامل" : dn ? "بدأ تقليل الضوضاء" : "بدأت إزالة الصمت");
        new Thread(() -> {
            String result = "فشلت المعالجة";
            try {
                String stamp = String.valueOf(System.currentTimeMillis() % 100000);
                Uri src = Uri.parse(uriString);
                Uri out;
                if (full) {
                    // silence first, then noise on its result; the intermediate file is dropped
                    Uri mid = null;
                    try {
                        OpState.post("الخطوة الأولى: إزالة الصمت");
                        mid = PostProcessor.cutSilence(app, src, "Screen Recorder-no-silence-" + stamp, OpState::post);
                    } catch (PostProcessor.NothingToRemove e) {
                        mid = null;   // no silence to cut: clean the original instead
                    }
                    OpState.post("الخطوة الثانية: تقليل الضوضاء");
                    try {
                        out = PostProcessor.denoise(app, mid != null ? mid : src, "Screen Recorder-clean-" + stamp, OpState::post);
                    } finally {
                        if (mid != null) { try { app.getContentResolver().delete(mid, null, null); } catch (Throwable ignored) { } }
                    }
                    PostProcessor.publish(app, out, "تسجيل بعد إزالة الصمت وتقليل الضوضاء");
                    result = mid != null ? "تم إنشاء نسخة بعد إزالة الصمت وتقليل الضوضاء"
                            : "لا يوجد صمت واضح لإزالته. تم إنشاء نسخة بعد تقليل الضوضاء فقط";
                    OpLog.add(app, OpLog.DENOISE_COPY, true, mid != null ? "full" : "full_no_silence");
                } else if (dn) {
                    out = PostProcessor.denoise(app, src, "Screen Recorder-clean-" + stamp, OpState::post);
                    PostProcessor.publish(app, out, "تسجيل بعد تقليل الضوضاء");
                    result = "تم إنشاء نسخة بعد تقليل الضوضاء";
                    OpLog.add(app, OpLog.DENOISE_COPY, true, "");
                } else {
                    out = PostProcessor.cutSilence(app, src, "Screen Recorder-no-silence-" + stamp, OpState::post);
                    PostProcessor.publish(app, out, "تسجيل بعد إزالة الصمت");
                    result = "تم إنشاء نسخة بدون الصمت";
                    OpLog.add(app, OpLog.SILENCE_COPY, true, "");
                }
                lastOutputUri = out.toString();
            } catch (PostProcessor.NothingToRemove e) {
                result = "لا يوجد صمت واضح لإزالته. لم يتم إنشاء نسخة جديدة، والأصل لم يتغير";
                OpLog.add(app, OpLog.SILENCE_COPY, true, "nothing_to_remove");
            } catch (Throwable e) {
                result = PickRecordingActivity.failText(e);
                OpLog.add(app, (dn || full) ? OpLog.DENOISE_COPY : OpLog.SILENCE_COPY, false, OpLog.detail(e) + "@" + PostProcessor.stage());
            } finally {
                ResultNotice.post(app, result);
                OpState.end(result);   // always release the gate, even on an Error
                try { next(app); } catch (Throwable ignored) { }
            }
        }, "process").start();
    }
}
