package com.hassan.screenrecorder;
import android.content.Context;
import android.media.AudioManager;
import android.media.ToneGenerator;
/** Small local two-note cues, no network or media permission. */
public final class RecordingTones {
    static void play(Context c,boolean start){
        if(!Prefs.tones(c))return;
        android.os.Handler h=new android.os.Handler(android.os.Looper.getMainLooper());
        h.post(()->{
            try{
                ToneGenerator t=new ToneGenerator(AudioManager.STREAM_MUSIC,35);
                t.startTone(start?ToneGenerator.TONE_DTMF_1:ToneGenerator.TONE_DTMF_3,110);
                h.postDelayed(()->t.startTone(start?ToneGenerator.TONE_DTMF_3:ToneGenerator.TONE_DTMF_1,110),140);
                h.postDelayed(t::release,350);
            }catch(RuntimeException ignored){}
        });
    }
}
